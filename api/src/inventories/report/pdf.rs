//! The report as a PDF (spec "PDF"): A4 landscape, one line per item, the stored JPEG thumbnail
//! beside it. Written with `pdf-writer`, as the labels are -- but where a label draws its words as
//! outlines, a report must stay searchable and copyable, so DejaVu Sans is embedded as a real font
//! (Type0 / CIDFontType2, Identity-H, a ToUnicode map).

use std::collections::{BTreeMap, HashMap};
use std::io::Write;
use std::sync::LazyLock;

use pdf_writer::types::{CidFontType, FontFlags, SystemInfo};
use pdf_writer::{Content, Filter, Finish, Name, Pdf, Rect, Ref, Str, TextStr};
use uuid::Uuid;

use super::model::{Line, Report, Totals, age_text, money_text};
use crate::labels::font::{DEJAVU, face};

const W: f32 = 842.0;
const H: f32 = 595.0;
const M: f32 = 36.0;
const ROW: f32 = 36.0;
const THUMB: f32 = 30.0;
const TOP: f32 = H - M - 62.0;
const BOTTOM: f32 = M + 18.0;

/// At most this many thumbnails, and this many bytes of them, go in one PDF (spec "PDF"): the
/// document is built in memory, and this is what bounds it.
pub const MAX_THUMBS: usize = 1500;
pub const MAX_THUMB_BYTES: usize = 10 * 1024 * 1024;

/// The font file, deflated once per process.
static FONT_FILE: LazyLock<Vec<u8>> = LazyLock::new(|| deflate(DEJAVU));

fn deflate(bytes: &[u8]) -> Vec<u8> {
    let mut z = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
    z.write_all(bytes).expect("writing into a Vec cannot fail");
    z.finish().expect("writing into a Vec cannot fail")
}

/// A thumbnail the PDF can embed as it is: a baseline or progressive JPEG with 1 or 3 components.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct JpegInfo {
    pub width: u32,
    pub height: u32,
    pub components: u8,
}

/// Width, height and components from the JPEG's frame header, or `None` when it is not a JPEG
/// this writer can embed. The stored `width`/`height` belong to the original, not the thumbnail.
pub fn jpeg_info(b: &[u8]) -> Option<JpegInfo> {
    if b.get(..2)? != [0xFF, 0xD8] {
        return None;
    }
    let mut i = 2;
    while i + 4 <= b.len() {
        if b[i] != 0xFF {
            return None;
        }
        let marker = b[i + 1];
        if marker == 0xFF {
            i += 1;
            continue;
        }
        let len = usize::from(u16::from_be_bytes([b[i + 2], b[i + 3]]));
        if matches!(marker, 0xC0..=0xC3 | 0xC5..=0xC7 | 0xC9..=0xCB | 0xCD..=0xCF) {
            let f = b.get(i + 4..i + 10)?;
            let info = JpegInfo {
                height: u32::from(u16::from_be_bytes([f[1], f[2]])),
                width: u32::from(u16::from_be_bytes([f[3], f[4]])),
                components: f[5],
            };
            return (info.width > 0 && info.height > 0 && matches!(info.components, 1 | 3))
                .then_some(info);
        }
        i += 2 + len;
    }
    None
}

#[cfg(test)]
thread_local! {
    static MEASURED: std::cell::Cell<usize> = const { std::cell::Cell::new(0) };
}

/// The glyphs a document uses: each one's advance, and the character it stands for.
#[derive(Default)]
struct Glyphs {
    used: BTreeMap<u16, char>,
}

impl Glyphs {
    fn glyph(c: char) -> (u16, char) {
        match face().glyph_index(c) {
            Some(g) => (g.0, c),
            None => (face().glyph_index('?').map_or(0, |g| g.0), '?'),
        }
    }

    fn advance(gid: u16) -> f32 {
        #[cfg(test)]
        MEASURED.with(|n| n.set(n.get() + 1));
        let f = face();
        f32::from(f.glyph_hor_advance(ttf_parser::GlyphId(gid)).unwrap_or(0)) * 1000.0
            / f32::from(f.units_per_em())
    }

    /// Width of `s` at `size`, without recording anything.
    fn width(s: &str, size: f32) -> f32 {
        s.chars()
            .map(|c| Self::advance(Self::glyph(c).0))
            .sum::<f32>()
            * size
            / 1000.0
    }

    /// `s` as Identity-H codes, every glyph recorded for the widths and the ToUnicode map.
    fn encode(&mut self, s: &str) -> Vec<u8> {
        let mut out = Vec::with_capacity(s.len() * 2);
        for c in s.chars() {
            let (g, shown) = Self::glyph(c);
            self.used.entry(g).or_insert(shown);
            out.extend_from_slice(&g.to_be_bytes());
        }
        out
    }
}

/// `s` cut to fit `max` points at `size`, with an ellipsis when it was cut.
///
/// One pass over at most a budget of characters: no glyph that sets text is narrower than
/// [`MIN_ADVANCE_EM`], so more than `max / (size × that)` characters can never fit, and each one is
/// measured once (the cut that leaves room for the ellipsis is remembered on the way).
fn fit(s: &str, size: f32, max: f32) -> String {
    let budget = (max / (size * MIN_ADVANCE_EM)).ceil() as usize + 1;
    let ellipsis = Glyphs::width("…", size);
    let mut width = 0.0;
    let mut cut = 0;
    for (n, (i, c)) in s.char_indices().enumerate() {
        let w = Glyphs::advance(Glyphs::glyph(c).0) * size / 1000.0;
        if n == budget || width + w > max {
            return format!("{}…", &s[..cut]);
        }
        width += w;
        if width + ellipsis <= max {
            cut = i + c.len_utf8();
        }
    }
    s.to_owned()
}

/// The narrowest advance of a printable glyph in DejaVu Sans, in ems, rounded down: a space and the
/// narrow letters are about 0.28.
const MIN_ADVANCE_EM: f32 = 0.2;

enum Op {
    Text {
        x: f32,
        y: f32,
        size: f32,
        gray: f32,
        s: String,
    },
    Rule {
        x1: f32,
        x2: f32,
        y: f32,
        gray: f32,
    },
    Image {
        idx: usize,
        x: f32,
        y: f32,
        w: f32,
        h: f32,
    },
}

struct Layout<'a> {
    report: &'a Report,
    pages: Vec<Vec<Op>>,
    y: f32,
}

impl Layout<'_> {
    fn ops(&mut self) -> &mut Vec<Op> {
        self.pages.last_mut().expect("a page")
    }

    fn text(&mut self, x: f32, y: f32, size: f32, gray: f32, s: impl Into<String>) {
        let s = s.into();
        if !s.is_empty() {
            self.ops().push(Op::Text {
                x,
                y,
                size,
                gray,
                s,
            });
        }
    }

    fn right(&mut self, right: f32, y: f32, size: f32, gray: f32, s: &str) {
        let w = Glyphs::width(s, size);
        self.text(right - w, y, size, gray, s);
    }

    fn rule(&mut self, y: f32, gray: f32) {
        self.ops().push(Op::Rule {
            x1: M,
            x2: W - M,
            y,
            gray,
        });
    }

    fn new_page(&mut self) {
        self.pages.push(Vec::new());
        let r = self.report;
        let title = fit(
            &format!("Insurance report · {}", r.inventory),
            14.0,
            W - 2.0 * M,
        );
        self.text(M, H - M - 14.0, 14.0, 0.0, title);
        let generated = r
            .generated_at
            .to_offset(time::UtcOffset::UTC)
            .format(time::macros::format_description!(
                "[year]-[month]-[day] [hour]:[minute] UTC"
            ))
            .unwrap_or_default();
        let sub = fit(
            &format!("{} · generated {generated}", r.scope),
            8.0,
            W - 2.0 * M,
        );
        self.text(M, H - M - 28.0, 8.0, 0.35, sub);
        let y = H - M - 50.0;
        for (x, label) in [
            (76.0, "Item"),
            (278.0, "Brand / model"),
            (432.0, "Serial"),
            (574.0, "Purchased / age"),
            (636.0, "Warranty"),
            (696.0, "Receipt"),
        ] {
            self.text(x, y, 7.0, 0.35, label);
        }
        self.right(566.0, y, 7.0, 0.35, "Qty");
        self.right(W - M, y, 7.0, 0.35, "Value");
        self.rule(y - 5.0, 0.6);
        self.y = TOP;
    }

    /// Room for `h` more points on this page, or a new page (whose section heading `cont` repeats).
    fn ensure(&mut self, h: f32, cont: Option<&str>) {
        if self.y - h < BOTTOM {
            self.new_page();
            if let Some(title) = cont {
                self.heading(&format!("{title} (continued)"));
            }
        }
    }

    fn heading(&mut self, title: &str) {
        let t = fit(title, 11.0, W - 2.0 * M);
        self.text(M, self.y - 14.0, 11.0, 0.0, t);
        self.y -= 22.0;
    }

    fn line(&mut self, l: &Line, thumb: Option<(usize, JpegInfo)>) {
        let y0 = self.y;
        let b1 = y0 - 13.0;
        let b2 = y0 - 24.0;
        if let Some((idx, info)) = thumb {
            let scale = THUMB / info.width.max(info.height) as f32;
            let (w, h) = (info.width as f32 * scale, info.height as f32 * scale);
            self.ops().push(Op::Image {
                idx,
                x: M + (THUMB - w) / 2.0,
                y: y0 - 3.0 - THUMB + (THUMB - h) / 2.0,
                w,
                h,
            });
        }
        self.text(76.0, b1, 8.5, 0.0, fit(&l.name, 8.5, 196.0));
        let mut second = Vec::new();
        if let Some(n) = &l.number {
            second.push(format!("№ {n}"));
        }
        if !l.location.is_empty() {
            second.push(l.location.join(" › "));
        }
        self.text(76.0, b2, 7.0, 0.4, fit(&second.join(" · "), 7.0, 196.0));
        let make = [l.brand.as_deref(), l.model.as_deref()]
            .into_iter()
            .flatten()
            .collect::<Vec<_>>()
            .join(" ");
        self.text(278.0, b1, 8.0, 0.0, fit(&make, 8.0, 150.0));
        if let Some(s) = &l.serial {
            self.text(432.0, b1, 8.0, 0.0, fit(s, 8.0, 130.0 - 26.0));
        }
        self.right(566.0, b1, 8.0, 0.0, &l.quantity.to_string());
        if let Some(d) = l.purchased_on {
            self.text(574.0, b1, 8.0, 0.0, d.to_string());
        }
        if let Some(m) = l.age_months {
            self.text(574.0, b2, 7.0, 0.4, age_text(m));
        }
        if let Some(d) = l.warranty_until {
            self.text(636.0, b1, 8.0, 0.0, d.to_string());
        }
        self.text(696.0, b1, 8.0, 0.0, l.receipt.text());
        match (&l.value, &l.unit_price) {
            (Some(v), Some(u)) => {
                self.right(W - M, b1, 8.0, 0.0, &money_text(v));
                if l.quantity != 1 {
                    let each = format!("{} × {}", l.quantity, money_text(u));
                    self.right(W - M, b2, 7.0, 0.4, &each);
                }
            }
            _ => self.right(W - M, b1, 8.0, 0.5, "not valued"),
        }
        self.y -= ROW;
        let y = self.y + 2.0;
        self.rule(y, 0.88);
    }

    /// One line per currency, each placed on its own: a section with more currencies than a page
    /// holds lines continues on the next page instead of running off the bottom of this one.
    fn totals(&mut self, label: &str, t: &Totals, cont: Option<&str>) {
        self.ensure(12.0 + 10.0, cont);
        let what = format!("{label} · {} items, {} not valued", t.items, t.not_valued);
        self.text(76.0, self.y - 12.0, 8.5, 0.0, fit(&what, 8.5, 480.0));
        if t.by_currency.is_empty() {
            self.right(W - M, self.y - 12.0, 8.5, 0.5, "no values");
            self.y -= 12.0;
        }
        for (i, (currency, minor)) in t.by_currency.iter().enumerate() {
            if i > 0 {
                self.ensure(12.0, cont);
            }
            let m = super::model::Money {
                minor: *minor,
                currency: currency.clone(),
            };
            self.right(W - M, self.y - 12.0, 8.5, 0.0, &money_text(&m));
            self.y -= 12.0;
        }
        self.y -= 10.0;
    }
}

/// The PDF. `thumbs` holds the JPEG thumbnail of every item whose photo goes in (already capped
/// by the caller); `photos_left_out` is how many photos the cap kept out, said in the summary.
pub fn write(r: &Report, thumbs: &HashMap<Uuid, Vec<u8>>, photos_left_out: usize) -> Vec<u8> {
    let (pages, images) = lay_out(r, thumbs, photos_left_out);
    emit(r, pages, &images)
}

type Images<'a> = Vec<(&'a [u8], JpegInfo)>;

/// Every page's drawing operations, footers included, and the thumbnails they place.
fn lay_out<'a>(
    r: &Report,
    thumbs: &'a HashMap<Uuid, Vec<u8>>,
    photos_left_out: usize,
) -> (Vec<Vec<Op>>, Images<'a>) {
    let mut layout = Layout {
        report: r,
        pages: Vec::new(),
        y: TOP,
    };
    layout.new_page();
    let mut images: Images<'a> = Vec::new();
    for s in &r.sections {
        layout.ensure(22.0 + ROW, None);
        layout.heading(&s.title);
        for l in &s.lines {
            layout.ensure(ROW, Some(&s.title));
            let thumb = thumbs
                .get(&l.id)
                .and_then(|b| jpeg_info(b).map(|i| (b.as_slice(), i)))
                .map(|(b, i)| {
                    images.push((b, i));
                    (images.len() - 1, i)
                });
            layout.line(l, thumb);
        }
        layout.totals(&format!("Total {}", s.title), &s.totals, Some(&s.title));
    }
    layout.ensure(60.0, None);
    layout.rule(layout.y, 0.3);
    layout.y -= 6.0;
    layout.totals("Report total", &r.totals, None);
    let mut notes = vec![
        "Values are purchase prices as recorded, multiplied by the quantity; totals are per currency."
            .to_owned(),
    ];
    if let Some(n) = r.truncated_at {
        notes.push(format!(
            "This scope holds more than {n} items; only the first {n} are in this report. Report one box at a time for the rest."
        ));
    }
    if photos_left_out > 0 {
        notes.push(format!(
            "{photos_left_out} photos were left out of this PDF to keep it small; the CSV and the app still have them."
        ));
    }
    for n in notes {
        layout.ensure(12.0, None);
        let y = layout.y - 10.0;
        layout.text(M, y, 7.0, 0.4, n);
        layout.y -= 12.0;
    }

    // Footers, now that the page count is known.
    let count = layout.pages.len();
    for (i, page) in layout.pages.iter_mut().enumerate() {
        let s = format!("Page {} of {count}", i + 1);
        let w = Glyphs::width(&s, 7.0);
        page.push(Op::Text {
            x: W - M - w,
            y: M,
            size: 7.0,
            gray: 0.4,
            s,
        });
        page.push(Op::Text {
            x: M,
            y: M,
            size: 7.0,
            gray: 0.4,
            s: "taldro".to_owned(),
        });
    }
    (layout.pages, images)
}

fn emit(r: &Report, pages: Vec<Vec<Op>>, images: &[(&[u8], JpegInfo)]) -> Vec<u8> {
    let catalog = Ref::new(1);
    let tree = Ref::new(2);
    let type0 = Ref::new(3);
    let cid = Ref::new(4);
    let descriptor = Ref::new(5);
    let font_file = Ref::new(6);
    let cmap_ref = Ref::new(7);
    let info = Ref::new(8);
    let mut next = 9;
    let mut alloc = || {
        let r = Ref::new(next);
        next += 1;
        r
    };
    let image_refs: Vec<Ref> = images.iter().map(|_| alloc()).collect();
    let page_refs: Vec<(Ref, Ref)> = pages.iter().map(|_| (alloc(), alloc())).collect();

    let mut pdf = Pdf::new();
    pdf.catalog(catalog).pages(tree);
    pdf.pages(tree)
        .kids(page_refs.iter().map(|(p, _)| *p))
        .count(page_refs.len() as i32);
    pdf.document_info(info)
        .title(TextStr(&format!("Insurance report · {}", r.inventory)))
        .producer(TextStr("taldro"));

    let mut glyphs = Glyphs::default();
    for (ops, (page_ref, content_ref)) in pages.iter().zip(&page_refs) {
        let mut c = Content::new();
        let mut used_images = Vec::new();
        for op in ops {
            match op {
                Op::Text {
                    x,
                    y,
                    size,
                    gray,
                    s,
                } => {
                    let bytes = glyphs.encode(s);
                    c.set_fill_gray(*gray);
                    c.begin_text();
                    c.set_font(Name(b"F1"), *size);
                    c.set_text_matrix([1.0, 0.0, 0.0, 1.0, *x, *y]);
                    c.show(Str(&bytes));
                    c.end_text();
                }
                Op::Rule { x1, x2, y, gray } => {
                    c.set_stroke_gray(*gray);
                    c.set_line_width(0.5);
                    c.move_to(*x1, *y);
                    c.line_to(*x2, *y);
                    c.stroke();
                }
                Op::Image { idx, x, y, w, h } => {
                    let name = format!("Im{idx}");
                    c.save_state();
                    c.transform([*w, 0.0, 0.0, *h, *x, *y]);
                    c.x_object(Name(name.as_bytes()));
                    c.restore_state();
                    used_images.push(*idx);
                }
            }
        }
        pdf.stream(*content_ref, &c.finish());
        let mut p = pdf.page(*page_ref);
        p.media_box(Rect::new(0.0, 0.0, W, H));
        p.parent(tree);
        p.contents(*content_ref);
        let mut res = p.resources();
        res.fonts().pair(Name(b"F1"), type0);
        let mut xo = res.x_objects();
        for idx in &used_images {
            let name = format!("Im{idx}");
            xo.pair(Name(name.as_bytes()), image_refs[*idx]);
        }
        xo.finish();
        res.finish();
        p.finish();
    }

    for ((bytes, info), id) in images.iter().zip(&image_refs) {
        let mut img = pdf.image_xobject(*id, bytes);
        img.filter(Filter::DctDecode);
        img.width(info.width as i32);
        img.height(info.height as i32);
        if info.components == 1 {
            img.color_space().device_gray();
        } else {
            img.color_space().device_rgb();
        }
        img.bits_per_component(8);
        img.finish();
    }

    let system = SystemInfo {
        registry: Str(b"Adobe"),
        ordering: Str(b"Identity"),
        supplement: 0,
    };
    pdf.type0_font(type0)
        .base_font(Name(b"DejaVuSans"))
        .encoding_predefined(Name(b"Identity-H"))
        .descendant_font(cid)
        .to_unicode(cmap_ref);
    let mut cf = pdf.cid_font(cid);
    cf.subtype(CidFontType::Type2)
        .base_font(Name(b"DejaVuSans"))
        .system_info(system)
        .font_descriptor(descriptor)
        .cid_to_gid_map_predefined(Name(b"Identity"));
    {
        let mut w = cf.widths();
        for gid in glyphs.used.keys() {
            w.consecutive(*gid, [Glyphs::advance(*gid)]);
        }
    }
    cf.finish();
    let f = face();
    let per = |v: f32| v * 1000.0 / f32::from(f.units_per_em());
    let bb = f.global_bounding_box();
    pdf.font_descriptor(descriptor)
        .name(Name(b"DejaVuSans"))
        .flags(FontFlags::NON_SYMBOLIC)
        .bbox(Rect::new(
            per(f32::from(bb.x_min)),
            per(f32::from(bb.y_min)),
            per(f32::from(bb.x_max)),
            per(f32::from(bb.y_max)),
        ))
        .italic_angle(0.0)
        .ascent(per(f32::from(f.ascender())))
        .descent(per(f32::from(f.descender())))
        .cap_height(per(f32::from(f.capital_height().unwrap_or(1493))))
        .stem_v(80.0)
        .font_file2(font_file);
    pdf.stream(font_file, &FONT_FILE)
        .filter(Filter::FlateDecode)
        .pair(Name(b"Length1"), DEJAVU.len() as i32);
    let mut cmap = pdf_writer::types::UnicodeCmap::new(Name(b"Custom"), system);
    for (gid, ch) in &glyphs.used {
        cmap.pair(*gid, *ch);
    }
    let cmap = cmap.finish();
    pdf.cmap(cmap_ref, cmap.as_slice())
        .name(Name(b"Custom"))
        .system_info(system);
    pdf.finish()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::inventories::report::model::{build, tests::priced, tests::row};
    use time::macros::datetime;

    fn report(rows: Vec<crate::inventories::report::model::ItemRow>) -> Report {
        build(
            "Wohnung Müller".into(),
            "Whole inventory".into(),
            None,
            rows,
            true,
            datetime!(2026-12-25 10:00 UTC),
        )
    }

    fn text_of(pdf: &[u8]) -> String {
        pdf_extract::extract_text_from_mem(pdf).expect("the PDF parses")
    }

    /// The text layer says what the page shows: the name, an umlaut, a total. A report drawn as
    /// outlines (the label writer's way) has no text layer and fails every assertion here.
    #[test]
    fn the_text_layer_reads_back() {
        let room = row("Küche", None);
        let mut drill = priced(row("Bohrmaschine Größe 3", Some(room.id)), 12900, "EUR");
        drill.quantity = 2;
        drill.serial = Some("SN-4711".into());
        let pdf = write(&report(vec![room, drill]), &HashMap::new(), 0);
        assert!(pdf.starts_with(b"%PDF-"));
        let t = text_of(&pdf);
        for want in [
            "Wohnung Müller",
            "Küche",
            "Bohrmaschine Größe 3",
            "SN-4711",
            "258.00 EUR",
        ] {
            assert!(t.contains(want), "{want:?} not in {t:?}");
        }
    }

    #[test]
    fn many_rows_break_into_pages_with_their_count() {
        let room = row("Keller", None);
        let mut rows = vec![room.clone()];
        for i in 0..60 {
            rows.push(row(&format!("Ding {i:02}"), Some(room.id)));
        }
        let pdf = write(&report(rows), &HashMap::new(), 0);
        let t = text_of(&pdf);
        assert!(t.contains("Page 2 of"), "{t}");
        assert!(t.contains("Keller (continued)"));
        assert!(t.contains("Ding 59"));
    }

    #[test]
    fn a_glyphless_name_still_renders() {
        let pdf = write(
            &report(vec![row("電動ドリル 🔧", None)]),
            &HashMap::new(),
            0,
        );
        assert!(text_of(&pdf).contains('?'));
    }

    /// H2: cutting a 200 000-character name measures a bounded number of glyphs, once each.
    /// Mutation (MR14): drop `n == budget ||` -> every character of the run is measured and the
    /// count assertion fails. (The pop-and-remeasure loop this replaced measured ~2·10^10.)
    #[test]
    fn fitting_a_huge_name_measures_a_bounded_number_of_glyphs() {
        // Narrow letters, and combining marks, which advance by nothing: without the budget the
        // second string is measured to its end however narrow the column.
        for long in ["i".repeat(200_000), "\u{301}".repeat(200_000)] {
            let before = MEASURED.with(std::cell::Cell::get);
            let out = fit(&long, 8.5, 196.0);
            let measured = MEASURED.with(std::cell::Cell::get) - before;
            assert!(measured < 300, "{measured} glyphs measured");
            assert!(out.ends_with('…'), "{:?}", out.chars().last());
            assert!(Glyphs::width(&out, 8.5) <= 196.0);
        }
        assert_eq!(fit("Bohrer", 8.5, 196.0), "Bohrer");
        let cut = fit(&"W".repeat(100), 8.5, 50.0);
        assert!(
            cut.ends_with('…') && Glyphs::width(&cut, 8.5) <= 50.0,
            "{cut}"
        );
    }

    /// A section with more currencies than a page holds lines: every line stays on a page.
    /// Mutation (MR15): drop the per-line `self.ensure(12.0, cont)` in `totals` -> the lines run
    /// below the bottom margin and the assertion fails.
    #[test]
    fn a_totals_block_taller_than_a_page_continues_on_the_next() {
        let room = row("Tresor", None);
        let mut rows = vec![room.clone()];
        for i in 0..80u32 {
            let code = format!(
                "{}{}{}",
                char::from(b'A' + (i / 26 % 26) as u8),
                char::from(b'A' + (i % 26) as u8),
                'X'
            );
            rows.push(priced(
                row(&format!("Münze {i}"), Some(room.id)),
                100,
                &code,
            ));
        }
        let r = report(rows);
        assert_eq!(r.totals.by_currency.len(), 80);
        let (pages, _) = lay_out(&r, &HashMap::new(), 0);
        for (p, ops) in pages.iter().enumerate() {
            for op in ops {
                if let Op::Text { y, s, .. } = op {
                    assert!(*y >= M - 0.01, "page {p}: {s:?} at y {y}");
                }
            }
        }
    }

    #[test]
    fn a_jpeg_header_gives_the_thumbnail_size() {
        let mut out = std::io::Cursor::new(Vec::new());
        image::DynamicImage::new_rgb8(40, 20)
            .write_to(&mut out, image::ImageFormat::Jpeg)
            .unwrap();
        let bytes = out.into_inner();
        assert_eq!(
            jpeg_info(&bytes),
            Some(JpegInfo {
                width: 40,
                height: 20,
                components: 3
            })
        );
        assert_eq!(jpeg_info(b"\x89PNG"), None);
        assert_eq!(jpeg_info(&bytes[..20]), None);
        let room = row("Room", None);
        let item = row("Pic", Some(room.id));
        let thumbs = HashMap::from([(item.id, bytes)]);
        let pdf = write(&report(vec![room, item]), &thumbs, 0);
        assert!(String::from_utf8_lossy(&pdf).contains("/DCTDecode"));
    }
}
