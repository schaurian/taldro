//! Where everything goes on a label. Decided question 9 of
//! docs/superpowers/plans/2026-09-28-label-printers.md is normative for every number here; the
//! tests below are tables over the spec's stock list.
//!
//! Coordinates are millimetres with the origin at the bottom left of the CANVAS: the label as it
//! is read. A horizontal layout on a label that is fed long edge first is drawn on a canvas turned
//! a quarter against the page, and `pdf::write` rotates it back (`rotated`).

use super::{LabelText, Options, font};
use crate::printing::dto::{LabelContent, Margins, Media, MediaKind};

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

/// Assumed across the feed when the agent reports no margins and the width is no Brother DK
/// width: wider than any QL's (about 1.5 mm).
pub const DEFAULT_SIDE: f32 = 2.0;
/// Assumed at each end along the feed without a report: the QL's 2.96 mm (its PPD's
/// `HWMargins`), rounded up.
pub const DEFAULT_END: f32 = 3.0;

/// Printable widths of the Brother QL on its DK widths (the raster reference's dots at 300 dpi),
/// as `(media width, printable width)`.
const QL_PRINTABLE: [(f32, f32); 7] = [
    (12.0, 8.98),
    (29.0, 25.91),
    (38.0, 34.97),
    (50.0, 46.91),
    (54.0, 49.95),
    (62.0, 58.93),
    (102.0, 98.55),
];

/// The margins to lay out in: the agent's report, else a conservative default for the width.
pub fn margins(media: &Media) -> Margins {
    media
        .margins
        .unwrap_or_else(|| default_margins(media.width_mm))
}

/// For an agent that reports no margins: a QL's own side margin on a DK width (never under 1.5),
/// `DEFAULT_SIDE` on any other width, and `DEFAULT_END` along the feed.
pub fn default_margins(width_mm: f32) -> Margins {
    let side = QL_PRINTABLE
        .iter()
        .find(|(w, _)| (w - width_mm).abs() <= 0.5)
        .map_or(DEFAULT_SIDE, |(w, p)| ((w - p) / 2.0).max(1.5));
    Margins {
        top_mm: DEFAULT_END,
        bottom_mm: DEFAULT_END,
        left_mm: side,
        right_mm: side,
    }
}

/// The blank border on the CANVAS, each side the larger of `PAD` and the printer's margin there.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Insets {
    pub l: f32,
    pub r: f32,
    pub b: f32,
    pub t: f32,
}

impl Insets {
    /// Page margins onto the canvas. A rotated canvas point `(x, y)` lands on the page at
    /// `(y, canvas_w - x)`: the canvas's left edge is the page's top, its bottom the page's left.
    pub fn of(m: Margins, rotated: bool) -> Insets {
        let (l, r, b, t) = if rotated {
            (m.top_mm, m.bottom_mm, m.left_mm, m.right_mm)
        } else {
            (m.left_mm, m.right_mm, m.bottom_mm, m.top_mm)
        };
        Insets {
            l: l.max(PAD),
            r: r.max(PAD),
            b: b.max(PAD),
            t: t.max(PAD),
        }
    }

    fn w(&self) -> f32 {
        self.l + self.r
    }

    fn h(&self) -> f32 {
        self.b + self.t
    }
}

/// A chosen continuous length, rounded up to a tenth of a millimetre: the agent names the page
/// to CUPS as `Custom.<w>x<l>mm` with one decimal, so the PDF's page is exactly that size.
pub fn feed_length(len: f32) -> f32 {
    ((len * 10.0) - 1e-3).ceil() / 10.0
}

/// Why there is no label.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Unfit {
    /// The loaded labels cannot hold what was asked at a readable size.
    TooSmall,
    /// Number only, and its text has a character the label's font cannot set (a script other
    /// than Latin, Greek or Cyrillic): no size of label would help.
    Unsettable,
}

pub use Unfit::{TooSmall, Unsettable};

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

/// A string's glyph advances in ems, looked up once: `pre[k]` is the width of its first `k`
/// characters and `at[k]` the byte where character `k` starts (`at[len]` is the string's length).
/// Every width a wrap or an ellipsis needs is then a subtraction, never another pass over the text:
/// rescanning each candidate made a 200-character name cost seconds (adversary finding, 2026-09-29).
struct Measured<'a> {
    s: &'a str,
    chars: Vec<char>,
    at: Vec<usize>,
    pre: Vec<f32>,
    space: f32,
}

impl<'a> Measured<'a> {
    fn new(s: &'a str) -> Measured<'a> {
        let (mut chars, mut at, mut pre) = (Vec::new(), Vec::new(), vec![0.0]);
        let mut w = 0.0;
        for (i, c) in s.char_indices() {
            chars.push(c);
            at.push(i);
            w += font::advance_em(c).unwrap_or(f32::INFINITY);
            pre.push(w);
        }
        at.push(s.len());
        Measured {
            s,
            chars,
            at,
            pre,
            space: font::advance_em(' ').unwrap_or(0.0),
        }
    }

    /// The width of characters `a..b`, in ems.
    fn width(&self, a: usize, b: usize) -> f32 {
        if a == b {
            0.0
        } else {
            self.pre[b] - self.pre[a]
        }
    }

    fn slice(&self, a: usize, b: usize) -> &'a str {
        &self.s[self.at[a]..self.at[b]]
    }

    /// The largest `k` in `a..=b` whose characters `a..k` fit, by binary search: advances are
    /// never negative, so the widths of growing prefixes never shrink.
    fn longest(&self, a: usize, b: usize, fits: &impl Fn(f32) -> bool) -> usize {
        let (mut lo, mut hi) = (a, b);
        while lo < hi {
            let mid = (lo + hi).div_ceil(2);
            if fits(self.width(a, mid)) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        lo
    }

    /// The words, as character ranges (what `split_whitespace` yields).
    fn words(&self) -> Vec<(usize, usize)> {
        let mut words = Vec::new();
        let mut start = None;
        for (k, c) in self.chars.iter().enumerate() {
            match (c.is_whitespace(), start) {
                (true, Some(a)) => {
                    words.push((a, k));
                    start = None;
                }
                (false, None) => start = Some(k),
                _ => {}
            }
        }
        if let Some(a) = start {
            words.push((a, self.chars.len()));
        }
        words
    }

    /// The index of the hyphen ending the longest prefix of the word `a..b` that fits, when the
    /// word itself does not fit: a hyphen between two letters, so `-` alone or a trailing `-`
    /// never breaks.
    fn hyphen_break(&self, a: usize, b: usize, fits: &impl Fn(f32) -> bool) -> Option<usize> {
        if fits(self.width(a, b)) {
            return None;
        }
        // Characters `a..k` fit, so a hyphen at `i` does when `i + 1 <= k`.
        let k = self.longest(a, b, fits);
        (a + 1..k.min(b - 1)).rev().find(|&i| {
            self.chars[i] == '-'
                && self.chars[i - 1].is_alphabetic()
                && self.chars[i + 1].is_alphabetic()
        })
    }
}

/// Greedy word wrap into width `w`. A word wider than `w` breaks after a hyphen first (the
/// hyphen stays at the end of the line), and between characters only where a part is still
/// wider than `w` (decided question 9, text rule 3).
pub fn wrap(s: &str, w: f32, cap: f32) -> Vec<String> {
    wrap_measured(&Measured::new(s), w, cap)
}

fn wrap_measured(m: &Measured, w: f32, cap: f32) -> Vec<String> {
    let e = em(cap);
    let fits = |width_em: f32| width_em * e <= w;
    let mut lines = Vec::new();
    let mut cur = String::new();
    let mut cur_w = 0.0;
    for (start, b) in m.words() {
        let word_w = m.width(start, b);
        let candidate = if cur.is_empty() {
            word_w
        } else {
            cur_w + m.space + word_w
        };
        if fits(candidate) {
            if !cur.is_empty() {
                cur.push(' ');
            }
            cur.push_str(m.slice(start, b));
            cur_w = candidate;
            continue;
        }
        if !cur.is_empty() {
            lines.push(std::mem::take(&mut cur));
        }
        let mut a = start;
        while let Some(i) = m.hyphen_break(a, b, &fits) {
            lines.push(m.slice(a, i + 1).to_owned());
            a = i + 1;
        }
        // What is left breaks between characters, at least one to a line.
        loop {
            let k = m.longest(a, b, &fits).max(a + 1);
            if k >= b {
                cur = m.slice(a, b).to_owned();
                cur_w = m.width(a, b);
                break;
            }
            lines.push(m.slice(a, k).to_owned());
            a = k;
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
    let m = Measured::new(s);
    let dots = font::advance_em('…').unwrap_or(f32::INFINITY);
    let e = em(cap);
    let trimmed = |mut t: usize| {
        while t > 0 && m.chars[t - 1].is_whitespace() {
            t -= 1;
        }
        t
    };
    let mut k = trimmed(m.chars.len());
    while k > 0 {
        let t = trimmed(k);
        if (m.width(0, t) + dots) * e <= w {
            return Some(format!("{}…", m.slice(0, t)));
        }
        k -= 1;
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
) -> Result<Vec<(String, f32)>, Unfit> {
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
    // Measured once for every size tried below.
    let measured = Measured::new(name);
    let mut c = (NAME_SCALE * lines[0].1).min(cap_max);
    while c + EPS >= CAP_MIN {
        let max = fits(c);
        if max > 0 {
            let wrapped = wrap_measured(&measured, w, c);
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
    let mut wrapped = wrap_measured(&measured, w, CAP_MIN);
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
    margins: Margins,
}

impl Ctx<'_> {
    fn wants_qr(&self) -> bool {
        self.opts.content != LabelContent::NumberOnly
    }

    fn wants_text(&self) -> bool {
        self.opts.content != LabelContent::QrOnly
    }

    fn qr(&self, x: f32, y: f32, b: f32) -> Result<Qr, Unfit> {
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

    fn text(&self, w: f32, h: f32) -> Result<Vec<(String, f32)>, Unfit> {
        if w <= 0.0 || h <= 0.0 {
            return Err(TooSmall);
        }
        let lines = fit_text(w, h, self.text, self.opts.show_name, self.cap_max)?;
        if lines.is_empty() && self.opts.content == LabelContent::NumberOnly {
            return Err(if font::settable(&self.text.primary) {
                TooSmall
            } else {
                Unsettable
            });
        }
        Ok(lines)
    }

    /// Room for a first line at `cap_max` and two name lines under it.
    fn block_room(&self) -> f32 {
        line_h(self.cap_max) + MAX_NAME_LINES as f32 * line_h(NAME_SCALE * self.cap_max)
    }

    fn die_cut(&self, w: f32, l: f32) -> Result<Layout, Unfit> {
        let (long, high) = (w.max(l), w.min(l));
        let horizontal = long / high >= HORIZONTAL_RATIO;
        let (cw, ch) = if horizontal { (long, high) } else { (w, l) };
        let rotated = horizontal && w < l;
        let p = Insets::of(self.margins, rotated);
        let (aw, ah) = (cw - p.w(), ch - p.h());
        let mut out = Layout::blank(w, l, cw, ch, rotated);
        match (self.wants_qr(), self.wants_text()) {
            (true, false) => {
                let b = aw.min(ah);
                out.qr = Some(self.qr(p.l + (aw - b) / 2.0, p.b + (ah - b) / 2.0, b)?);
            }
            (false, _) => {
                let area = Area {
                    x: p.l,
                    y: p.b,
                    w: aw,
                    h: ah,
                };
                out.set_text(area, self.text(aw, ah)?, true);
            }
            (true, true) if horizontal => {
                let b = ah.min(aw - GAP - MIN_TEXT_W);
                out.qr = Some(self.qr(p.l, p.b + (ah - b) / 2.0, b)?);
                let area = Area {
                    x: p.l + b + GAP,
                    y: p.b,
                    w: aw - b - GAP,
                    h: ah,
                };
                out.set_text(area, self.text(area.w, area.h)?, false);
            }
            (true, true) => {
                let b = aw.min(VERTICAL_QR_SHARE * (ah - GAP));
                out.qr = Some(self.qr(p.l + (aw - b) / 2.0, ch - p.t - b, b)?);
                let area = Area {
                    x: p.l,
                    y: p.b,
                    w: aw,
                    h: ah - b - GAP,
                };
                out.set_text(area, self.text(area.w, area.h)?, true);
            }
        }
        Ok(out)
    }

    /// Tape and rolls up to `NARROW`, and Number only where it is larger so: along the feed, the
    /// canvas `L × W`.
    fn narrow(&self, w: f32) -> Result<Layout, Unfit> {
        let p = Insets::of(self.margins, true);
        let ah = w - p.h();
        let b = if self.wants_qr() { ah } else { 0.0 };
        let lead = if self.wants_qr() && self.wants_text() {
            b + GAP
        } else {
            b
        };
        let lines = if self.wants_text() {
            self.text(CONT_MAX - p.w() - lead, ah)?
        } else {
            Vec::new()
        };
        let widest = lines.iter().map(|(t, c)| text_w(t, *c)).fold(0.0, f32::max);
        let len = feed_length(if lines.is_empty() {
            (b + p.w()).max(CONT_MIN)
        } else {
            (p.l + lead + widest + p.r).clamp(CONT_MIN, CONT_MAX)
        });
        let mut out = Layout::blank(w, len, len, w, true);
        if self.wants_qr() {
            let x = if lines.is_empty() {
                p.l + (len - p.w() - b) / 2.0
            } else {
                p.l
            };
            out.qr = Some(self.qr(x, p.b, b)?);
        }
        let area = Area {
            x: p.l + lead,
            y: p.b,
            w: len - p.w() - lead,
            h: ah,
        };
        out.set_text(area, lines, !self.wants_qr());
        Ok(out)
    }

    /// Continuous rolls wider than `NARROW`: the canvas is the page, text across the roll -- except
    /// Number only, which runs along the feed when its first line is larger so.
    fn wide(&self, w: f32) -> Result<Layout, Unfit> {
        let p = Insets::of(self.margins, false);
        let aw = w - p.w();
        let small = aw.min(QR_DEFAULT_BOX);
        let big = if self.opts.large { aw } else { small };
        match (self.wants_qr(), self.wants_text()) {
            (true, false) => {
                let len = feed_length((big + p.h()).max(CONT_MIN));
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr =
                    Some(self.qr(p.l + (aw - big) / 2.0, p.b + (len - p.h() - big) / 2.0, big)?);
                Ok(out)
            }
            (false, _) => {
                let across = self.text(aw, self.block_room()).map(|lines| {
                    let len = feed_length((block_h(&lines) + p.h()).clamp(CONT_MIN, CONT_MAX));
                    let mut out = Layout::blank(w, len, w, len, false);
                    out.set_text(
                        Area {
                            x: p.l,
                            y: p.b,
                            w: aw,
                            h: len - p.h(),
                        },
                        lines,
                        true,
                    );
                    out
                });
                let first = |l: &Result<Layout, Unfit>| {
                    l.as_ref()
                        .ok()
                        .and_then(|l| l.lines.first())
                        .map_or(0.0, |x| x.cap)
                };
                let along = self.narrow(w);
                if first(&along) > first(&across) + EPS {
                    along
                } else {
                    across
                }
            }
            (true, true) if !self.opts.large && aw - small - GAP >= MIN_TEXT_W => {
                let len = feed_length((small + p.h()).max(CONT_MIN));
                let y = p.b + (len - p.h() - small) / 2.0;
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(p.l, y, small)?);
                let area = Area {
                    x: p.l + small + GAP,
                    y,
                    w: aw - small - GAP,
                    h: small,
                };
                out.set_text(area, self.text(area.w, area.h)?, false);
                Ok(out)
            }
            (true, true) => {
                // The page stops at `CONT_MAX`: on a roll wider than ~100 mm a QR code as wide
                // as the roll would leave the text no room at all (a 409 for a label that fits).
                // Kept: room for the first line at `CAP_MIN` in its share beside a name.
                let big = big.min(CONT_MAX - p.h() - GAP - line_h(CAP_MIN) / FIRST_SHARE - EPS);
                let room = self.block_room().min(CONT_MAX - p.h() - big - GAP);
                let lines = self.text(aw, room)?;
                let len = feed_length(
                    (p.t + big + GAP + block_h(&lines) + p.b).clamp(CONT_MIN, CONT_MAX),
                );
                let mut out = Layout::blank(w, len, w, len, false);
                out.qr = Some(self.qr(p.l + (aw - big) / 2.0, len - p.t - big, big)?);
                out.set_text(
                    Area {
                        x: p.l,
                        y: p.b,
                        w: aw,
                        h: len - p.h() - big - GAP,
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
pub fn layout(media: &Media, opts: &Options, text: &LabelText) -> Result<Layout, Unfit> {
    // Composed before anything is measured: "a" + U+0308 is "ä", which the font has, while the
    // combining mark alone is not settable.
    let text = &LabelText {
        primary: font::nfc(&text.primary),
        name: text.name.as_deref().map(font::nfc),
        ..text.clone()
    };
    let (modules, dark) = qr_code(&text.link);
    let ctx = Ctx {
        opts: *opts,
        text,
        modules,
        dark,
        min_box: box_min(modules),
        cap_max: if opts.large { CAP_MAX_LARGE } else { CAP_MAX },
        margins: margins(media),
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

    /// `https://production.taldro.com/t/` and a generated tag: 51 bytes, QR version 4 at level M.
    pub(crate) const LINK: &str = "https://production.taldro.com/t/tt-abcdefghijklmn23";

    pub(crate) fn roll(w: f32) -> Media {
        Media {
            width_mm: w,
            length_mm: None,
            kind: MediaKind::Continuous,
            margins: None,
        }
    }

    pub(crate) fn die(w: f32, l: f32) -> Media {
        Media {
            width_mm: w,
            length_mm: Some(l),
            kind: MediaKind::DieCut,
            margins: None,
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

    /// A name typed with a decomposed accent ("a" + U+0308) is the same name as "ä": it is set,
    /// composed. Before, the combining mark made it unsettable and Number only answered too small.
    /// Mutation: drop the `font::nfc` normalisation in `layout` -> `Err(Unsettable)`.
    #[test]
    fn a_decomposed_accent_is_set_composed() {
        let o = Options {
            content: LabelContent::NumberOnly,
            show_name: false,
            large: false,
        };
        let t = LabelText {
            link: LINK.to_owned(),
            primary: "Ha\u{0308}mmer".to_owned(),
            primary_is_number: false,
            name: None,
        };
        let l = layout(&roll(62.0), &o, &t).expect("a layout");
        assert_eq!(l.lines[0].text, "H\u{e4}mmer");
    }

    /// Number only with text no size could set is its own refusal, not "too small".
    /// Mutation: `TooSmall` for both in `Ctx::text` -> the first assertion fails.
    #[test]
    fn unsettable_text_is_not_too_small() {
        let o = Options {
            content: LabelContent::NumberOnly,
            show_name: false,
            large: false,
        };
        let t = LabelText {
            link: LINK.to_owned(),
            primary: "\u{9524}\u{5b50}".to_owned(),
            primary_is_number: false,
            name: None,
        };
        assert_eq!(layout(&roll(62.0), &o, &t), Err(Unsettable));
        assert_eq!(layout(&roll(12.0), &o, &text("Drill")).map(|_| ()), Ok(()));
    }

    /// A large QR code and the number on a continuous roll wider than ~110 mm: the QR code as
    /// wide as the roll left negative room for the text under `CONT_MAX`, a 409.
    /// Mutation: drop the `big.min(..)` cap -> `layout` is `Err(TooSmall)` at 116 mm.
    #[test]
    fn a_large_qr_on_a_wide_roll_leaves_room_for_the_number() {
        for w in [110.0, 116.0, 120.0, 150.0] {
            let o = Options {
                content: LabelContent::QrAndNumber,
                show_name: true,
                large: true,
            };
            let l = layout(&roll(w), &o, &text("Akku-Bohrschrauber"))
                .unwrap_or_else(|e| panic!("{w} mm: {e:?}"));
            assert!(!l.lines.is_empty(), "{w} mm: no number");
            assert!(l.canvas_h <= CONT_MAX + 1e-3 || l.canvas_w <= CONT_MAX + 1e-3);
            assert_inside(&l, &format!("{w} mm"));
        }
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

    /// What the QL-700 on w0 reports through CUPS (`media-col-default`, from its PPD's
    /// `HWMargins`): 1.52 mm across, 2.96 mm along the feed.
    pub(crate) const QL700: Margins = Margins {
        top_mm: 2.96,
        bottom_mm: 2.96,
        left_mm: 1.52,
        right_mm: 1.52,
    };

    pub(crate) fn with(m: Media, margins: Margins) -> Media {
        Media {
            margins: Some(margins),
            ..m
        }
    }

    /// Everything drawn -- the QR box, each line's ink -- on the PAGE, inside `m`.
    pub(crate) fn assert_within(l: &Layout, m: Margins, what: &str) {
        let eps = 1e-3;
        let page = |x0: f32, y0: f32, x1: f32, y1: f32| {
            if l.rotated {
                (y0, l.canvas_w - x1, y1, l.canvas_w - x0)
            } else {
                (x0, y0, x1, y1)
            }
        };
        let mut rects = Vec::new();
        if let Some(q) = &l.qr {
            rects.push((
                "the QR code".to_owned(),
                page(q.x, q.y, q.x + q.box_mm, q.y + q.box_mm),
            ));
        }
        for line in &l.lines {
            rects.push((
                line.text.clone(),
                page(line.x, line.bottom(), line.x + line.width, line.top()),
            ));
        }
        for (name, (x0, y0, x1, y1)) in rects {
            assert!(
                x0 >= m.left_mm - eps
                    && x1 <= l.page_w - m.right_mm + eps
                    && y0 >= m.bottom_mm - eps
                    && y1 <= l.page_h - m.top_mm + eps,
                "{what}: {name:?} at ({x0}, {y0})-({x1}, {y1}) leaves the printable area of a {} x {} page",
                l.page_w,
                l.page_h
            );
        }
    }

    /// The owner's first real label (29 mm roll, 2026-09-29) lost the last `0` of its number on
    /// the right and the name's second line at the end: the layout used the paper, not the
    /// printable area.
    ///
    /// Mutation (P6-M3): `Insets::of` ignoring the margins (every side `PAD`) -> the 29 mm roll's
    /// number and name run to 1 mm from the edge and this fails.
    #[test]
    fn nothing_is_drawn_outside_the_printers_margins() {
        let dymo = Margins {
            top_mm: 2.0,
            bottom_mm: 2.0,
            left_mm: 2.5,
            right_mm: 2.5,
        };
        let cases = [
            ("29 mm roll, QL-700", with(roll(29.0), QL700)),
            ("62 mm roll, QL-700", with(roll(62.0), QL700)),
            ("DK 29 x 90, QL-700", with(die(29.0, 90.0), QL700)),
            ("DK 62 x 29, QL-700", with(die(62.0, 29.0), QL700)),
            ("Dymo 57 x 32", with(die(57.0, 32.0), dymo)),
            ("29 mm roll, no report", roll(29.0)),
            ("62 mm roll, no report", roll(62.0)),
            ("DK 29 x 90, no report", die(29.0, 90.0)),
        ];
        for (what, media) in cases {
            let m = margins(&media);
            for opts in every_option() {
                for name in [
                    "taldro label test 2026-09-29",
                    "Akku-Bohrschrauber mit zwei Ladegeräten und Koffer",
                ] {
                    let l = layout(&media, &opts, &text(name))
                        .unwrap_or_else(|_| panic!("{what} {opts:?} refused"));
                    let label = format!("{what}, {opts:?}, {name}");
                    assert_inside(&l, &label);
                    assert_within(&l, m, &label);
                }
            }
        }
    }

    /// Number only on the 29 mm roll: the number runs along the roll, at the full cap height,
    /// centred, and the label is only as long as the number.
    ///
    /// Mutation (P6-M4): `wide` always keeping the across layout for Number only -> the number
    /// is set across 26 mm at about 4 mm and the cap assertion fails.
    #[test]
    fn number_only_on_a_29_mm_roll_is_a_large_centred_number_inside_the_margins() {
        let o = Options {
            content: LabelContent::NumberOnly,
            show_name: false,
            large: false,
        };
        let l = layout(&with(roll(29.0), QL700), &o, &text("ignored")).unwrap();
        assert_within(&l, QL700, "number only, 29 mm");
        assert!(l.rotated, "along the roll");
        assert_eq!(l.lines.len(), 1, "{:?}", l.lines);
        let n = &l.lines[0];
        assert_eq!(n.text, "000-042");
        assert!(n.cap + 1e-3 >= CAP_MAX, "a {} mm number", n.cap);
        let centre = n.x + n.width / 2.0;
        assert!(
            (centre - l.canvas_w / 2.0).abs() < 0.05,
            "centred along the label: {centre} of {}",
            l.canvas_w
        );
        let mid = (n.top() + n.bottom()) / 2.0;
        assert!(
            (mid - l.canvas_h / 2.0).abs() < 1.0,
            "centred across the roll: {mid} of {}",
            l.canvas_h
        );
        assert!(
            (l.page_h - feed_length(QL700.top_mm + n.width + QL700.bottom_mm)).abs() < 1e-3,
            "as long as the number and the feed margins: {}",
            l.page_h
        );
        assert!(l.page_h <= 60.0, "a {} mm label for a number", l.page_h);
    }

    /// The agent names a continuous page to CUPS with one decimal; the PDF must be that page.
    ///
    /// Mutation (P6-M5): `feed_length` returning its argument -> a length like 43.46 mm fails.
    #[test]
    fn a_continuous_page_is_a_whole_tenth_of_a_millimetre() {
        for w in [12.0, 19.0, 24.0, 29.0, 62.0] {
            for opts in every_option() {
                for m in [roll(w), with(roll(w), QL700)] {
                    let Ok(l) = layout(&m, &opts, &text("taldro label test")) else {
                        continue;
                    };
                    let tenths = l.page_h * 10.0;
                    assert!(
                        (tenths - tenths.round()).abs() < 1e-3,
                        "{w} mm, {opts:?}: a {} mm page",
                        l.page_h
                    );
                }
            }
        }
    }

    #[test]
    fn an_agent_without_margins_gets_the_ql_margin_for_a_dk_width_and_more_elsewhere() {
        let ql = default_margins(29.0);
        assert!((ql.left_mm - 1.545).abs() < 1e-3, "{ql:?}");
        assert_eq!((ql.top_mm, ql.bottom_mm), (DEFAULT_END, DEFAULT_END));
        assert_eq!(default_margins(70.0).left_mm, DEFAULT_SIDE);
        let reported = with(roll(29.0), QL700);
        assert_eq!(margins(&reported), QL700);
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
                    Err(Unsettable) => panic!("{what}: a number is always settable"),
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
            (wide.page_h - (24.0 + 2.0 * DEFAULT_END)).abs() < 1e-3,
            "a 24 mm code and the feed margin at each end: {}",
            wide.page_h
        );
        let large = layout(&roll(62.0), &Options { large: true, ..o }, &t).unwrap();
        let side = default_margins(62.0).left_mm;
        assert!(
            (large.qr.unwrap().box_mm - (62.0 - 2.0 * side)).abs() < 1e-3,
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

    /// Mutation (P6): `hyphen_break` returning `None` -> the word breaks between letters,
    /// `Akku-Bohrschraube` / `r`, and both assertions fail.
    #[test]
    fn akku_bohrschrauber_breaks_at_its_hyphen_not_between_letters() {
        let cap = 3.0;
        let w = text_w("Bohrschrauber", cap) + 0.1;
        assert!(text_w("Akku-Bohrschrauber", cap) > w);
        assert_eq!(
            wrap("Akku-Bohrschrauber", w, cap),
            ["Akku-", "Bohrschrauber"]
        );
        // After the hyphen, a part still too wide breaks between letters.
        let narrow = text_w("Akku-", cap) + 0.1;
        let lines = wrap("Akku-Bohrschrauber", narrow, cap);
        assert_eq!(lines[0], "Akku-");
        assert_eq!(lines.concat(), "Akku-Bohrschrauber");
        assert!(lines.iter().all(|l| text_w(l, cap) <= narrow), "{lines:?}");
        // On the 29 mm roll the owner prints on, the name keeps whole parts.
        let o = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        let l = layout(&roll(29.0), &o, &text("Akku-Bohrschrauber")).unwrap();
        assert_inside(&l, "29 mm roll, Akku-Bohrschrauber");
        let name: Vec<&str> = l.lines[1..].iter().map(|x| x.text.as_str()).collect();
        assert!(
            name == ["Akku-Bohrschrauber"] || name == ["Akku-", "Bohrschrauber"],
            "{name:?}"
        );
    }

    /// The wrap before prefix widths, kept as the reference the new one must agree with.
    pub(crate) fn reference_wrap(s: &str, w: f32, cap: f32) -> Vec<String> {
        fn hyphen(word: &str, w: f32, cap: f32) -> Option<usize> {
            if text_w(word, cap) <= w {
                return None;
            }
            word.char_indices()
                .filter(|&(i, c)| {
                    c == '-'
                        && word[..i]
                            .chars()
                            .next_back()
                            .is_some_and(char::is_alphabetic)
                        && word[i + 1..]
                            .chars()
                            .next()
                            .is_some_and(char::is_alphabetic)
                })
                .map(|(i, _)| i)
                .rfind(|&i| text_w(&word[..=i], cap) <= w)
        }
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
            let mut word = word;
            while let Some(i) = hyphen(word, w, cap) {
                lines.push(word[..=i].to_owned());
                word = &word[i + 1..];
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

    /// Mutation (R2): `hyphen_break`'s range `a + 1..k.min(b - 1)` -> `a + 1..b - 1` (a hyphen
    /// past the fitting prefix) -> lines wider than `w`, and the agreement with the reference fails.
    #[test]
    fn the_measured_wrap_breaks_where_the_rescanning_one_did() {
        let names = [
            "Akku-Bohrschrauber",
            "Akku-Bohrschrauber mit zwei Ladegeräten, Koffer und Bits",
            "Schraubendreher-Set-mit-Bits-und-Halter",
            "a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a-a",
            "Donaudampfschifffahrtsgesellschaftskapitän",
            "  zwei   Leerzeichen -  und - Striche- -hier  ",
            "Αλφάβητο-Κυριλλица Ünïcödé-Wörter",
            "x",
        ];
        for name in names {
            for cap in [CAP_MIN, 3.0, 4.5] {
                for w in [3.0, 8.0, 12.5, 20.0, 31.0, 58.9] {
                    let got = wrap(name, w, cap);
                    assert_eq!(
                        got,
                        reference_wrap(name, w, cap),
                        "{name:?} in {w} at {cap}"
                    );
                }
            }
        }
    }

    /// Mutation (R3): the old wrap, which measured every candidate line and every hyphen's prefix
    /// again from the start (`reference_wrap` in `fit_text`) -> a 200-character name costs
    /// hundreds of thousands of glyph lookups on one label, and the bound fails.
    #[test]
    fn a_200_character_name_costs_a_bounded_number_of_glyph_lookups() {
        let name = "a-".repeat(100);
        let unnumbered = LabelText {
            link: LINK.to_owned(),
            primary: name.clone(),
            primary_is_number: false,
            name: None,
        };
        let mut worst = 0;
        for (_, media) in stocks() {
            for o in every_option() {
                for t in [text(&name), unnumbered.clone()] {
                    let before = font::measured();
                    let _ = layout(&media, &o, &t);
                    worst = worst.max(font::measured() - before);
                }
            }
        }
        // A handful of passes over the name per text area tried, not one per line and size.
        assert!(
            worst <= 20 * name.len(),
            "{worst} glyph lookups for one label"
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
            Err(Unsettable)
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
