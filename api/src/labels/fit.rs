//! Where everything goes on a label. Decided question 9 of
//! docs/superpowers/plans/2026-09-28-label-printers.md is normative for every number here; the
//! tests below are tables over the spec's stock list.
//!
//! Coordinates are millimetres with the origin at the bottom left of the CANVAS: the label as it
//! is read. A horizontal layout on a label that is fed long edge first is drawn on a canvas turned
//! a quarter against the page, and `pdf::write` rotates it back (`rotated`).

use super::{LabelText, Options, font};
use crate::printing::dto::{LabelContent, Media, MediaKind};

pub const PAD: f32 = 1.0;
pub const GAP: f32 = 1.5;
pub const QR_MIN_SYMBOL_MM: f32 = 12.0;
pub const QUIET: usize = 4;
pub const QR_DEFAULT_BOX: f32 = 24.0;
pub const NARROW: f32 = 24.0;
pub const HORIZONTAL_RATIO: f32 = 1.6;
pub const VERTICAL_QR_SHARE: f32 = 0.7;
pub const MIN_TEXT_W: f32 = 10.0;
pub const CAP_MIN: f32 = 2.5;
pub const CAP_MAX: f32 = 8.0;
pub const CAP_MAX_LARGE: f32 = 12.0;
pub const NAME_SCALE: f32 = 0.8;
pub const NAME_STEP: f32 = 0.25;
pub const MAX_NAME_LINES: usize = 2;
pub const LINE: f32 = 1.2;
pub const CONT_MIN: f32 = 20.0;
pub const CONT_MAX: f32 = 120.0;
/// The first line's share of the height when a name follows it.
const FIRST_SHARE: f32 = 0.55;
const EPS: f32 = 1e-4;

/// The loaded labels cannot hold what was asked at a readable size.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TooSmall;

#[derive(Debug, Clone, PartialEq)]
pub struct Qr {
    /// The bottom left of the QR box (symbol and quiet zone).
    pub x: f32,
    pub y: f32,
    pub box_mm: f32,
    pub modules: usize,
    /// Row-major, row 0 at the top.
    pub dark: Vec<bool>,
}

impl Qr {
    pub fn module_mm(&self) -> f32 {
        self.box_mm / (self.modules + 2 * QUIET) as f32
    }

    pub fn symbol_mm(&self) -> f32 {
        self.module_mm() * self.modules as f32
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Line {
    pub text: String,
    pub x: f32,
    pub baseline: f32,
    pub cap: f32,
    pub width: f32,
}

impl Line {
    pub fn top(&self) -> f32 {
        self.baseline + font::ascent_ratio() * em(self.cap)
    }

    pub fn bottom(&self) -> f32 {
        self.baseline - font::descent_ratio() * em(self.cap)
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Area {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Layout {
    /// The PDF page: across the feed, and along it.
    pub page_w: f32,
    pub page_h: f32,
    pub canvas_w: f32,
    pub canvas_h: f32,
    pub rotated: bool,
    pub qr: Option<Qr>,
    pub lines: Vec<Line>,
    pub text_area: Option<Area>,
}

impl Layout {
    fn blank(page_w: f32, page_h: f32, canvas_w: f32, canvas_h: f32, rotated: bool) -> Layout {
        Layout {
            page_w,
            page_h,
            canvas_w,
            canvas_h,
            rotated,
            qr: None,
            lines: Vec::new(),
            text_area: None,
        }
    }

    /// The lines as a block centred vertically in `area`; left-aligned, or centred.
    fn set_text(&mut self, area: Area, lines: Vec<(String, f32)>, centred: bool) {
        if lines.is_empty() {
            return;
        }
        let total: f32 = lines.iter().map(|(_, c)| line_h(*c)).sum();
        let mut top = area.y + area.h - (area.h - total).max(0.0) / 2.0;
        let inked = font::ascent_ratio() + font::descent_ratio();
        self.lines = lines
            .into_iter()
            .map(|(text, cap)| {
                let e = em(cap);
                let baseline = top - (line_h(cap) - inked * e) / 2.0 - font::ascent_ratio() * e;
                top -= line_h(cap);
                let width = text_w(&text, cap);
                let x = if centred {
                    area.x + (area.w - width) / 2.0
                } else {
                    area.x
                };
                Line {
                    text,
                    x,
                    baseline,
                    cap,
                    width,
                }
            })
            .collect();
        self.text_area = Some(area);
    }
}

pub fn em(cap: f32) -> f32 {
    cap / font::cap_ratio()
}

pub fn line_h(cap: f32) -> f32 {
    LINE * em(cap)
}

fn text_w(s: &str, cap: f32) -> f32 {
    font::width_em(s).map_or(f32::INFINITY, |w| w * em(cap))
}

fn block_h(lines: &[(String, f32)]) -> f32 {
    lines.iter().map(|(_, c)| line_h(*c)).sum()
}

/// The smallest QR box whose symbol is `QR_MIN_SYMBOL_MM`.
pub fn box_min(modules: usize) -> f32 {
    QR_MIN_SYMBOL_MM * (modules + 2 * QUIET) as f32 / modules as f32
}

fn qr_code(link: &str) -> (usize, Vec<bool>) {
    let code = qrcode::QrCode::with_error_correction_level(link.as_bytes(), qrcode::EcLevel::M)
        .expect("a link of a few dozen bytes fits a QR code");
    let n = code.width();
    let dark = code
        .to_colors()
        .into_iter()
        .map(|c| c == qrcode::Color::Dark)
        .collect();
    (n, dark)
}

/// Greedy word wrap into width `w`; a word wider than `w` is broken between characters.
pub fn wrap(s: &str, w: f32, cap: f32) -> Vec<String> {
    let mut lines = Vec::new();
    let mut cur = String::new();
    for word in s.split_whitespace() {
        let candidate = if cur.is_empty() {
            word.to_owned()
        } else {
            format!("{cur} {word}")
        };
        if text_w(&candidate, cap) <= w {
            cur = candidate;
            continue;
        }
        if !cur.is_empty() {
            lines.push(std::mem::take(&mut cur));
        }
        if text_w(word, cap) <= w {
            cur = word.to_owned();
            continue;
        }
        for ch in word.chars() {
            let mut next = cur.clone();
            next.push(ch);
            if cur.is_empty() || text_w(&next, cap) <= w {
                cur = next;
            } else {
                lines.push(std::mem::replace(&mut cur, ch.to_string()));
            }
        }
    }
    if !cur.is_empty() {
        lines.push(cur);
    }
    lines
}

/// `s` if it fits, else [`force_ellipsis`].
pub fn ellipsize(s: &str, w: f32, cap: f32) -> Option<String> {
    if text_w(s, cap) <= w {
        Some(s.to_owned())
    } else {
        force_ellipsis(s, w, cap)
    }
}

/// `s` shortened until it and `…` fit, or `None` when not even one character does.
pub fn force_ellipsis(s: &str, w: f32, cap: f32) -> Option<String> {
    let mut chars: Vec<char> = s.trim_end().chars().collect();
    while !chars.is_empty() {
        let candidate = format!("{}…", chars.iter().collect::<String>().trim_end());
        if text_w(&candidate, cap) <= w {
            return Some(candidate);
        }
        chars.pop();
    }
    None
}

/// The lines of a `w × h` text area, as `(text, cap height)`: the first line, then the name.
pub fn fit_text(
    w: f32,
    h: f32,
    text: &LabelText,
    show_name: bool,
    cap_max: f32,
) -> Result<Vec<(String, f32)>, TooSmall> {
    if !font::settable(&text.primary) {
        return Ok(Vec::new());
    }
    let cr = font::cap_ratio();
    let name = if show_name && text.primary_is_number {
        text.name.as_deref().filter(|n| font::settable(n))
    } else {
        None
    };
    let share = if name.is_some() { FIRST_SHARE * h } else { h };
    let mut cap = cap_max.min(share * cr / LINE);
    let wem = font::width_em(&text.primary).unwrap_or(f32::INFINITY);
    if wem > 0.0 {
        cap = cap.min(w * cr / wem);
    }
    let mut lines = Vec::new();
    if cap + EPS < CAP_MIN {
        if text.primary_is_number || line_h(CAP_MIN) > h + EPS {
            return Err(TooSmall);
        }
        lines.push((
            ellipsize(&text.primary, w, CAP_MIN).ok_or(TooSmall)?,
            CAP_MIN,
        ));
    } else {
        lines.push((text.primary.clone(), cap));
    }
    let Some(name) = name else { return Ok(lines) };
    let rest = h - line_h(lines[0].1);
    let fits = |c: f32| ((rest / line_h(c) + EPS).floor() as usize).min(MAX_NAME_LINES);
    let mut c = (NAME_SCALE * lines[0].1).min(cap_max);
    while c + EPS >= CAP_MIN {
        let max = fits(c);
        if max > 0 {
            let wrapped = wrap(name, w, c);
            if wrapped.len() <= max {
                lines.extend(wrapped.into_iter().map(|l| (l, c)));
                return Ok(lines);
            }
        }
        c -= NAME_STEP;
    }
    let max = fits(CAP_MIN);
    if max == 0 {
        return Ok(lines);
    }
    let mut wrapped = wrap(name, w, CAP_MIN);
    if wrapped.len() > max {
        wrapped.truncate(max);
        let last = wrapped.pop().expect("max is at least 1");
        match force_ellipsis(&last, w, CAP_MIN) {
            Some(end) => wrapped.push(end),
            None if wrapped.is_empty() => return Ok(lines),
            None => {}
        }
    }
    lines.extend(wrapped.into_iter().map(|l| (l, CAP_MIN)));
    Ok(lines)
}

struct Ctx<'a> {
    opts: Options,
    text: &'a LabelText,
    modules: usize,
    dark: Vec<bool>,
    min_box: f32,
    cap_max: f32,
}

impl Ctx<'_> {
    fn wants_qr(&self) -> bool {
        self.opts.content != LabelContent::NumberOnly
    }

    fn wants_text(&self) -> bool {
        self.opts.content != LabelContent::QrOnly
    }

    fn qr(&self, x: f32, y: f32, b: f32) -> Result<Qr, TooSmall> {
        if b + EPS < self.min_box {
            return Err(TooSmall);
        }
        Ok(Qr {
            x,
            y,
            box_mm: b,
            modules: self.modules,
            dark: self.dark.clone(),
        })
    }

    fn text(&self, w: f32, h: f32) -> Result<Vec<(String, f32)>, TooSmall> {
        if w <= 0.0 || h <= 0.0 {
            return Err(TooSmall);
        }
        let lines = fit_text(w, h, self.text, self.opts.show_name, self.cap_max)?;
        if lines.is_empty() && self.opts.content == LabelContent::NumberOnly {
            return Err(TooSmall);
        }
        Ok(lines)
    }

    /// Room for a first line at `cap_max` and two name lines under it.
    fn block_room(&self) -> f32 {
        line_h(self.cap_max) + MAX_NAME_LINES as f32 * line_h(NAME_SCALE * self.cap_max)
    }

    fn die_cut(&self, w: f32, l: f32) -> Result<Layout, TooSmall> {
        let (long, high) = (w.max(l), w.min(l));
        let horizontal = long / high >= HORIZONTAL_RATIO;
        let (cw, ch) = if horizontal { (long, high) } else { (w, l) };
        let (aw, ah) = (cw - 2.0 * PAD, ch - 2.0 * PAD);
        let mut out = Layout::blank(w, l, cw, ch, horizontal && w < l);
        match (self.wants_qr(), self.wants_text()) {
            (true, false) => {
                let b = aw.min(ah);
                out.qr = Some(self.qr(PAD + (aw - b) / 2.0, PAD + (ah - b) / 2.0, b)?);
            }
            (false, _) => {
                let area = Area {
                    x: PAD,
                    y: PAD,
                    w: aw,
                    h: ah,
                };
                out.set_text(area, self.text(aw, ah)?, !horizontal);
            }
            (true, true) if horizontal => {
                let b = ah.min(aw - GAP - MIN_TEXT_W);
                out.qr = Some(self.qr(PAD, PAD + (ah - b) / 2.0, b)?);
                let area = Area {
                    x: PAD + b + GAP,
                    y: PAD,
                    w: aw - b - GAP,
                    h: ah,
                };
                out.set_text(area, self.text(area.w, area.h)?, false);
            }
            (true, true) => {
                let b = aw.min(VERTICAL_QR_SHARE * (ah - GAP));
                out.qr = Some(self.qr(PAD + (aw - b) / 2.0, ch - PAD - b, b)?);
                let area = Area {
                    x: PAD,
                    y: PAD,
                    w: aw,
                    h: ah - b - GAP,
                };
                out.set_text(area, self.text(area.w, area.h)?, true);
            }
        }
        Ok(out)
    }

    /// Tape and rolls up to `NARROW`: always along the feed, the canvas `L × W`.
    fn narrow(&self, w: f32) -> Result<Layout, TooSmall> {
        let ah = w - 2.0 * PAD;
        let b = if self.wants_qr() { ah } else { 0.0 };
        let lead = if self.wants_qr() && self.wants_text() {
            b + GAP
        } else {
            b
        };
        let lines = if self.wants_text() {
            self.text(CONT_MAX - 2.0 * PAD - lead, ah)?
        } else {
            Vec::new()
        };
        let widest = lines.iter().map(|(t, c)| text_w(t, *c)).fold(0.0, f32::max);
        let len = if lines.is_empty() {
            (b + 2.0 * PAD).max(CONT_MIN)
        } else {
            (PAD + lead + widest + PAD).clamp(CONT_MIN, CONT_MAX)
        };
        let mut out = Layout::blank(w, len, len, w, true);
        if self.wants_qr() {
            let x = if lines.is_empty() {
                (len - b) / 2.0
            } else {
                PAD
            };
            out.qr = Some(self.qr(x, PAD, b)?);
        }
        let area = Area {
            x: PAD + lead,
            y: PAD,
            w: len - 2.0 * PAD - lead,
            h: ah,
        };
        out.set_text(area, lines, false);
        Ok(out)
    }

    /// Continuous rolls wider than `NARROW`: the canvas is the page, text across the roll.
    fn wide(&self, w: f32) -> Result<Layout, TooSmall> {
        let aw = w - 2.0 * PAD;
        let small = aw.min(QR_DEFAULT_BOX);
        let big = if self.opts.large { aw } else { small };
        match (self.wants_qr(), self.wants_text()) {
            (true, false) => {
                let len = (big + 2.0 * PAD).max(CONT_MIN);
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(PAD + (aw - big) / 2.0, (len - big) / 2.0, big)?);
                Ok(out)
            }
            (false, _) => {
                let lines = self.text(aw, self.block_room())?;
                let len = (block_h(&lines) + 2.0 * PAD).clamp(CONT_MIN, CONT_MAX);
                let mut out = Layout::blank(w, len, w, len, false);
                out.set_text(
                    Area {
                        x: PAD,
                        y: PAD,
                        w: aw,
                        h: len - 2.0 * PAD,
                    },
                    lines,
                    false,
                );
                Ok(out)
            }
            (true, true) if !self.opts.large && aw - small - GAP >= MIN_TEXT_W => {
                let len = (small + 2.0 * PAD).max(CONT_MIN);
                let y = (len - small) / 2.0;
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(PAD, y, small)?);
                let area = Area {
                    x: PAD + small + GAP,
                    y,
                    w: aw - small - GAP,
                    h: small,
                };
                out.set_text(area, self.text(area.w, area.h)?, false);
                Ok(out)
            }
            (true, true) => {
                let room = self.block_room().min(CONT_MAX - 2.0 * PAD - big - GAP);
                let lines = self.text(aw, room)?;
                let len = (PAD + big + GAP + block_h(&lines) + PAD).clamp(CONT_MIN, CONT_MAX);
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(PAD + (aw - big) / 2.0, len - PAD - big, big)?);
                out.set_text(
                    Area {
                        x: PAD,
                        y: PAD,
                        w: aw,
                        h: len - 2.0 * PAD - big - GAP,
                    },
                    lines,
                    true,
                );
                Ok(out)
            }
        }
    }
}

/// The layout of one label for `media`.
pub fn layout(media: &Media, opts: &Options, text: &LabelText) -> Result<Layout, TooSmall> {
    let (modules, dark) = qr_code(&text.link);
    let ctx = Ctx {
        opts: *opts,
        text,
        modules,
        dark,
        min_box: box_min(modules),
        cap_max: if opts.large { CAP_MAX_LARGE } else { CAP_MAX },
    };
    match (media.kind, media.length_mm) {
        (MediaKind::DieCut, Some(len)) => ctx.die_cut(media.width_mm, len),
        _ if media.width_mm <= NARROW => ctx.narrow(media.width_mm),
        _ => ctx.wide(media.width_mm),
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::printing::dto::{LabelContent, Media, MediaKind};

    /// `https://ui.taldro.com/t/` and a generated tag: 43 bytes, QR version 4 at level M.
    pub(crate) const LINK: &str = "https://ui.taldro.com/t/tt-abcdefghijklmn23";

    pub(crate) fn roll(w: f32) -> Media {
        Media {
            width_mm: w,
            length_mm: None,
            kind: MediaKind::Continuous,
        }
    }

    pub(crate) fn die(w: f32, l: f32) -> Media {
        Media {
            width_mm: w,
            length_mm: Some(l),
            kind: MediaKind::DieCut,
        }
    }

    /// The manual list of the spec (*Automatic label fit*, 3).
    pub(crate) fn stocks() -> Vec<(&'static str, Media)> {
        vec![
            ("Brother DK 62 mm continuous", roll(62.0)),
            ("Brother DK 29 × 90 mm", die(29.0, 90.0)),
            ("Brother DK 12 mm continuous", roll(12.0)),
            ("Dymo 11354, 57 × 32 mm", die(57.0, 32.0)),
            ("Dymo 99012, 36 × 89 mm", die(36.0, 89.0)),
            ("Dymo 99014, 54 × 101 mm", die(54.0, 101.0)),
            ("12 mm tape", roll(12.0)),
            ("19 mm tape", roll(19.0)),
            ("24 mm tape", roll(24.0)),
        ]
    }

    pub(crate) fn text(name: &str) -> LabelText {
        LabelText {
            link: LINK.to_owned(),
            primary: "000-042".to_owned(),
            primary_is_number: true,
            name: Some(name.to_owned()),
        }
    }

    pub(crate) fn every_option() -> Vec<Options> {
        let mut all = Vec::new();
        for content in [
            LabelContent::QrAndNumber,
            LabelContent::QrOnly,
            LabelContent::NumberOnly,
        ] {
            for large in [false, true] {
                for show_name in [true, false] {
                    all.push(Options {
                        content,
                        show_name,
                        large,
                    });
                }
            }
        }
        all
    }

    pub(crate) fn assert_inside(l: &Layout, what: &str) {
        let eps = 1e-3;
        if let Some(q) = &l.qr {
            assert!(
                q.x >= -eps
                    && q.y >= -eps
                    && q.x + q.box_mm <= l.canvas_w + eps
                    && q.y + q.box_mm <= l.canvas_h + eps,
                "{what}: the QR code leaves the label"
            );
            assert!(
                q.symbol_mm() + eps >= QR_MIN_SYMBOL_MM,
                "{what}: a {} mm QR code",
                q.symbol_mm()
            );
        }
        if let Some(a) = l.text_area {
            assert!(
                a.x >= -eps
                    && a.y >= -eps
                    && a.x + a.w <= l.canvas_w + eps
                    && a.y + a.h <= l.canvas_h + eps,
                "{what}: the text area leaves the label"
            );
            if let Some(q) = &l.qr {
                let apart = a.x >= q.x + q.box_mm - eps
                    || a.x + a.w <= q.x + eps
                    || a.y >= q.y + q.box_mm - eps
                    || a.y + a.h <= q.y + eps;
                assert!(apart, "{what}: text over the QR code");
            }
            for line in &l.lines {
                assert!(
                    line.x >= a.x - eps && line.x + line.width <= a.x + a.w + eps,
                    "{what}: {:?} overflows across",
                    line.text
                );
                assert!(
                    line.bottom() >= a.y - eps && line.top() <= a.y + a.h + eps,
                    "{what}: {:?} overflows up or down",
                    line.text
                );
                assert!(
                    line.cap + eps >= CAP_MIN,
                    "{what}: {:?} at {} mm",
                    line.text,
                    line.cap
                );
            }
        } else {
            assert!(l.lines.is_empty(), "{what}: lines without an area");
        }
    }

    #[test]
    fn every_stock_fits_or_is_refused_only_for_a_qr_code_on_12_mm() {
        for (name, media) in stocks() {
            for opts in every_option() {
                let what = format!("{name} {opts:?}");
                match layout(&media, &opts, &text("Akkuschrauber")) {
                    Ok(l) => {
                        assert!(
                            media.width_mm > 12.5 || opts.content == LabelContent::NumberOnly,
                            "{what}: a QR code on 12 mm"
                        );
                        assert!(
                            (l.page_w - media.width_mm).abs() < 1e-3,
                            "{what}: page width {}",
                            l.page_w
                        );
                        match media.length_mm {
                            Some(len) => assert!(
                                (l.page_h - len).abs() < 1e-3,
                                "{what}: page length {}",
                                l.page_h
                            ),
                            None => assert!(
                                (CONT_MIN..=CONT_MAX).contains(&l.page_h),
                                "{what}: chosen length {}",
                                l.page_h
                            ),
                        }
                        assert_inside(&l, &what);
                        if opts.content != LabelContent::QrOnly {
                            assert_eq!(
                                l.lines.first().map(|x| x.text.as_str()),
                                Some("000-042"),
                                "{what}"
                            );
                        }
                        assert_eq!(
                            l.qr.is_some(),
                            opts.content != LabelContent::NumberOnly,
                            "{what}"
                        );
                    }
                    Err(TooSmall) => assert!(
                        media.width_mm < 12.5 && opts.content != LabelContent::NumberOnly,
                        "{what}: refused"
                    ),
                }
            }
        }
    }

    /// Mutation (MP15): `QR_MIN_SYMBOL_MM = 6.0` -> 12 mm tape holds a 7.5 mm box and the first
    /// assertion gets a layout instead of `TooSmall`.
    #[test]
    fn twelve_millimetre_stock_cannot_carry_a_qr_code() {
        let o = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        assert_eq!(layout(&roll(12.0), &o, &text("Drill")), Err(TooSmall));
        assert_eq!(
            layout(
                &roll(12.0),
                &Options {
                    content: LabelContent::QrOnly,
                    ..o
                },
                &text("Drill")
            ),
            Err(TooSmall)
        );
        assert!(
            layout(
                &roll(12.0),
                &Options {
                    content: LabelContent::NumberOnly,
                    ..o
                },
                &text("Drill")
            )
            .is_ok()
        );
        let tape = layout(&roll(19.0), &o, &text("Drill")).unwrap();
        assert!(tape.qr.unwrap().symbol_mm() >= 12.0);
    }

    /// Mutation (MP16): `HORIZONTAL_RATIO = 3.5` -> 29 × 90 (3.1) and 57 × 32 (1.78) become
    /// vertical and the first assertion fails.
    #[test]
    fn orientation_follows_the_shape() {
        let o = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        let t = text("Drill");
        let dk = layout(&die(29.0, 90.0), &o, &t).unwrap();
        assert!(dk.rotated, "29 × 90 is horizontal, drawn along its length");
        assert_eq!((dk.canvas_w, dk.canvas_h), (90.0, 29.0));
        let dymo = layout(&die(57.0, 32.0), &o, &t).unwrap();
        assert!(!dymo.rotated, "57 across the head is already the long side");
        let q = dymo.qr.clone().unwrap();
        assert!(dymo.lines[0].x >= q.x + q.box_mm, "QR left, text right");
        let near = layout(&die(40.0, 62.0), &o, &t).unwrap();
        let nq = near.qr.clone().unwrap();
        assert!(
            !near.rotated && near.lines[0].top() <= nq.y,
            "1.55: vertical, QR on top"
        );
        let tape = layout(&roll(19.0), &o, &t).unwrap();
        assert!(tape.rotated, "tape is always along the feed");
        let wide = layout(&roll(62.0), &o, &t).unwrap();
        assert!(!wide.rotated);
        assert!(
            (wide.page_h - 26.0).abs() < 1e-3,
            "a 24 mm code and a millimetre each side: {}",
            wide.page_h
        );
        let large = layout(&roll(62.0), &Options { large: true, ..o }, &t).unwrap();
        assert!(
            (large.qr.unwrap().box_mm - 60.0).abs() < 1e-3,
            "Large: the full printable width"
        );
    }

    /// Mutation (MP17): `force_ellipsis` returning `Some(s.to_owned())` -> the last line keeps its
    /// word without `…` and `ends_with('…')` fails; the wrapped lines themselves still fit.
    #[test]
    fn a_long_name_is_shortened_with_an_ellipsis_and_stays_in_its_box() {
        let o = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        let long = "Akku-Bohrschrauber mit zwei Ladegeräten, Koffer und einem vollständigen Satz Bits für jede Gelegenheit";
        let l = layout(&die(57.0, 32.0), &o, &text(long)).unwrap();
        assert_inside(&l, "57 × 32, a long name");
        assert!(l.lines.len() <= 1 + MAX_NAME_LINES);
        assert!(l.lines.last().unwrap().text.ends_with('…'), "{:?}", l.lines);
        assert!(
            l.lines[1..].iter().all(|x| (x.cap - CAP_MIN).abs() < 1e-3),
            "shrunk to the floor first"
        );
    }

    #[test]
    fn a_short_name_keeps_its_size() {
        let o = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        let l = layout(&die(29.0, 90.0), &o, &text("Drill")).unwrap();
        assert_eq!(l.lines.len(), 2);
        assert!(
            (l.lines[1].cap - NAME_SCALE * l.lines[0].cap).abs() < 1e-3,
            "{:?}",
            l.lines
        );
    }

    #[test]
    fn a_number_is_never_shortened() {
        let o = Options {
            content: LabelContent::NumberOnly,
            show_name: false,
            large: false,
        };
        let t = LabelText {
            link: LINK.to_owned(),
            primary: "SHELF-0000000000000000000042".to_owned(),
            primary_is_number: true,
            name: None,
        };
        assert_eq!(layout(&die(29.0, 20.0), &o, &t), Err(TooSmall));
    }

    #[test]
    fn a_name_that_cannot_be_set_is_dropped_and_leaves_the_code() {
        let o = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        let l = layout(&roll(62.0), &o, &text("電動ドリル")).unwrap();
        assert_eq!(
            l.lines.iter().map(|x| x.text.as_str()).collect::<Vec<_>>(),
            ["000-042"]
        );
        let unnumbered = LabelText {
            link: LINK.to_owned(),
            primary: "電動ドリル".to_owned(),
            primary_is_number: false,
            name: None,
        };
        let l = layout(&roll(62.0), &o, &unnumbered).unwrap();
        assert!(l.lines.is_empty() && l.qr.is_some());
        assert_eq!(
            layout(
                &roll(62.0),
                &Options {
                    content: LabelContent::NumberOnly,
                    ..o
                },
                &unnumbered
            ),
            Err(TooSmall)
        );
    }

    #[test]
    fn a_name_as_first_line_is_shortened_not_refused() {
        let o = Options {
            content: LabelContent::NumberOnly,
            show_name: true,
            large: false,
        };
        let t = LabelText {
            link: LINK.to_owned(),
            primary: "Werkzeugkoffer mit Schraubendrehern und Bits".to_owned(),
            primary_is_number: false,
            name: None,
        };
        let l = layout(&die(29.0, 20.0), &o, &t).unwrap();
        assert!(l.lines[0].text.ends_with('…'));
        assert_inside(&l, "29 × 20, a long name as first line");
    }
}
