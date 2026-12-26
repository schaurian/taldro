//! DejaVu Sans 2.37, embedded (label printers plan, decided question 8). Measures text and hands
//! out glyph outlines; the PDF draws them as filled paths, so no font object is ever embedded.

use std::sync::LazyLock;

use ttf_parser::{Face, OutlineBuilder};

pub static DEJAVU: &[u8] = include_bytes!("../../assets/fonts/DejaVuSans.ttf");

static FACE: LazyLock<Face<'static>> =
    LazyLock::new(|| Face::parse(DEJAVU, 0).expect("the embedded DejaVu Sans parses"));

pub fn face() -> &'static Face<'static> {
    &FACE
}

fn per_em(units: f32) -> f32 {
    units / f32::from(face().units_per_em())
}

/// Cap height over the em: `1493 / 2048` for DejaVu Sans.
pub fn cap_ratio() -> f32 {
    per_em(f32::from(face().capital_height().unwrap_or(1493)))
}

pub fn ascent_ratio() -> f32 {
    per_em(f32::from(face().ascender()))
}

pub fn descent_ratio() -> f32 {
    per_em(f32::from(face().descender()).abs())
}

/// The width of `s` in ems, or `None` when a character has no glyph.
pub fn width_em(s: &str) -> Option<f32> {
    let mut w = 0.0;
    for c in s.chars() {
        w += advance_em(c)?;
    }
    Some(w)
}

/// One character's advance in ems, or `None` when it has no glyph. Every measurement of text on
/// a label goes through here, so a test can count them (`measured`).
pub fn advance_em(c: char) -> Option<f32> {
    #[cfg(test)]
    MEASURED.with(|n| n.set(n.get() + 1));
    let f = face();
    let g = f.glyph_index(c)?;
    Some(per_em(f32::from(f.glyph_hor_advance(g).unwrap_or(0))))
}

#[cfg(test)]
thread_local! {
    static MEASURED: std::cell::Cell<usize> = const { std::cell::Cell::new(0) };
}

/// How many glyph advances this thread has looked up so far.
#[cfg(test)]
pub fn measured() -> usize {
    MEASURED.with(std::cell::Cell::get)
}

/// `s` in Unicode Normalization Form C: what is set and measured, so a letter typed as a base
/// and a combining mark is the precomposed glyph the font has.
pub fn nfc(s: &str) -> String {
    use unicode_normalization::UnicodeNormalization;
    s.nfc().collect()
}

/// Whether `s` can be set: every character is Latin, Greek or Cyrillic (or their punctuation,
/// digits and currency signs) and has a glyph. Anything else falls back to the number.
pub fn settable(s: &str) -> bool {
    s.chars()
        .all(|c| script_ok(c) && face().glyph_index(c).is_some())
}

fn script_ok(c: char) -> bool {
    matches!(c as u32,
        0x0020..=0x007E            // Basic Latin
        | 0x00A0..=0x024F          // Latin-1 Supplement, Latin Extended-A and -B
        | 0x1E00..=0x1EFF          // Latin Extended Additional
        | 0x0370..=0x03FF          // Greek and Coptic
        | 0x1F00..=0x1FFF          // Greek Extended
        | 0x0400..=0x052F          // Cyrillic, Cyrillic Supplement
        | 0x2010..=0x2027          // dashes, quotation marks, the ellipsis
        | 0x2030..=0x205E          // per mille, guillemets and other punctuation
        | 0x20A0..=0x20C0) // currency signs
}

/// One path segment, in ems, origin on the baseline at the start of the run.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Seg {
    Move(f32, f32),
    Line(f32, f32),
    Cubic(f32, f32, f32, f32, f32, f32),
    Close,
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct Path(pub Vec<Seg>);

struct Builder {
    path: Vec<Seg>,
    x0: f32,
    last: (f32, f32),
}

impl Builder {
    fn at(&self, x: f32, y: f32) -> (f32, f32) {
        (self.x0 + per_em(x), per_em(y))
    }
}

impl OutlineBuilder for Builder {
    fn move_to(&mut self, x: f32, y: f32) {
        let p = self.at(x, y);
        self.last = p;
        self.path.push(Seg::Move(p.0, p.1));
    }
    fn line_to(&mut self, x: f32, y: f32) {
        let p = self.at(x, y);
        self.last = p;
        self.path.push(Seg::Line(p.0, p.1));
    }
    /// TrueType outlines are quadratic; PDF has cubics only. The exact elevation:
    /// c1 = p0 + 2/3 (q - p0), c2 = p + 2/3 (q - p).
    fn quad_to(&mut self, x1: f32, y1: f32, x: f32, y: f32) {
        let q = self.at(x1, y1);
        let p = self.at(x, y);
        let p0 = self.last;
        let c1 = (
            p0.0 + 2.0 / 3.0 * (q.0 - p0.0),
            p0.1 + 2.0 / 3.0 * (q.1 - p0.1),
        );
        let c2 = (p.0 + 2.0 / 3.0 * (q.0 - p.0), p.1 + 2.0 / 3.0 * (q.1 - p.1));
        self.last = p;
        self.path.push(Seg::Cubic(c1.0, c1.1, c2.0, c2.1, p.0, p.1));
    }
    fn curve_to(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, x: f32, y: f32) {
        let c1 = self.at(x1, y1);
        let c2 = self.at(x2, y2);
        let p = self.at(x, y);
        self.last = p;
        self.path.push(Seg::Cubic(c1.0, c1.1, c2.0, c2.1, p.0, p.1));
    }
    fn close(&mut self) {
        self.path.push(Seg::Close);
    }
}

/// The outlines of `s`, one glyph after another by their advances. Characters without a glyph
/// are skipped (a caller checks [`settable`] first).
pub fn outline(s: &str) -> Path {
    let f = face();
    let mut b = Builder {
        path: Vec::new(),
        x0: 0.0,
        last: (0.0, 0.0),
    };
    for c in s.chars() {
        let Some(g) = f.glyph_index(c) else { continue };
        f.outline_glyph(g, &mut b);
        b.x0 += per_em(f32::from(f.glyph_hor_advance(g).unwrap_or(0)));
    }
    Path(b.path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_embedded_font_is_dejavu_sans_2_37() {
        let family = face()
            .names()
            .into_iter()
            .find(|n| n.name_id == ttf_parser::name_id::FAMILY && n.is_unicode())
            .and_then(|n| n.to_string());
        assert_eq!(family.as_deref(), Some("DejaVu Sans"));
        let version = face()
            .names()
            .into_iter()
            .find(|n| n.name_id == ttf_parser::name_id::VERSION && n.is_unicode())
            .and_then(|n| n.to_string())
            .unwrap_or_default();
        assert!(version.contains("2.37"), "{version}");
        assert!(
            (cap_ratio() - 1493.0 / 2048.0).abs() < 1e-3,
            "{}",
            cap_ratio()
        );
        assert!(
            ascent_ratio() + descent_ratio() < 1.2,
            "a line of 1.2 em holds the ink"
        );
    }

    #[test]
    fn umlauts_greek_and_cyrillic_are_settable() {
        for s in [
            "Bohrmaschine, Größe 3",
            "Κατσαβίδι",
            "Отвёртка",
            "Café – «ça»",
            "000-042",
        ] {
            assert!(settable(s), "{s}");
        }
    }

    /// Mutation (MP20): `script_ok` returning `true` -> Arabic and Hebrew, which DejaVu Sans DOES
    /// have glyphs for, become settable and the second and third assertions fail. (CJK and emoji
    /// have no glyph here and stay unsettable either way, so they alone would not catch it.)
    #[test]
    fn other_scripts_fall_back_to_the_number() {
        assert!(!settable("電動ドリル"));
        assert!(!settable("مثقاب كهربائي"));
        assert!(!settable("מקדחה"));
        assert!(!settable("Drill 🔧"));
    }

    #[test]
    fn widths_are_proportional_and_empty_is_zero() {
        assert_eq!(width_em(""), Some(0.0));
        assert!(width_em("iiii").unwrap() < width_em("WWWW").unwrap());
        assert!(width_em("電").is_none(), "no glyph, no width");
    }

    #[test]
    fn an_outline_has_ink_for_letters_and_none_for_a_space() {
        assert!(outline(" ").0.is_empty(), "a space has no ink");
        let a = outline("A");
        assert!(a.0.iter().any(|s| matches!(s, Seg::Move(..))));
        assert!(a.0.iter().any(|s| matches!(s, Seg::Close)));
        let two = outline("AA");
        let max_x = |p: &Path| {
            p.0.iter()
                .filter_map(|s| match s {
                    Seg::Move(x, _) | Seg::Line(x, _) | Seg::Cubic(_, _, _, _, x, _) => Some(*x),
                    Seg::Close => None,
                })
                .fold(f32::MIN, f32::max)
        };
        assert!(
            max_x(&two) > max_x(&a) + 0.5,
            "the second glyph is advanced"
        );
    }
}
