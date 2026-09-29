//! The labels loaded in a printer, in the API's wire shape (`printing::dto::Media`), and the CUPS
//! media names that describe them.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Kind {
    Continuous,
    DieCut,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Source {
    Printer,
    Cups,
    Manual,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Media {
    pub width_mm: f32,
    pub length_mm: Option<f32>,
    pub kind: Kind,
}

impl Media {
    /// The same labels within half a millimetre (plan, decided question 11).
    pub fn same_as(&self, other: &Media) -> bool {
        self.kind == other.kind
            && (self.width_mm - other.width_mm).abs() <= 0.5
            && match (self.length_mm, other.length_mm) {
                (None, None) => true,
                (Some(a), Some(b)) => (a - b).abs() <= 0.5,
                _ => false,
            }
    }
}

/// A PWG self-describing media name (`class_name_WxHunit`) or a CUPS `Custom.WxHmm`: its size. A
/// `roll_` class, or a name saying `continuous`, is a roll whose length is not a label's.
pub fn from_keyword(k: &str) -> Option<Media> {
    // The size is everything after the last `_` of a PWG name (`2.25x1.25in` keeps its dots), or
    // after `Custom.`.
    let size = match k.strip_prefix("Custom.") {
        Some(rest) => rest,
        None => k.rsplit('_').next()?,
    };
    let (dims, scale) = if let Some(s) = size.strip_suffix("mm") {
        (s, 1.0)
    } else if let Some(s) = size.strip_suffix("in") {
        (s, 25.4)
    } else {
        return None;
    };
    let (w, h) = dims.split_once('x')?;
    let (w, h) = (
        w.parse::<f32>().ok()? * scale,
        h.parse::<f32>().ok()? * scale,
    );
    let roll = k.starts_with("roll_") || k.contains("continuous");
    Some(if roll {
        Media {
            width_mm: w,
            length_mm: None,
            kind: Kind::Continuous,
        }
    } else {
        Media {
            width_mm: w,
            length_mm: Some(h),
            kind: Kind::DieCut,
        }
    })
}

/// A `media-col`'s `media-size` members: `x-dimension` and `y-dimension` in hundredths of a
/// millimetre; a `y-dimension` given as a range is a roll.
pub fn from_col(size: &[(String, crate::ipp::Value)]) -> Option<Media> {
    use crate::ipp::Value;
    let x = size.iter().find(|(n, _)| n == "x-dimension")?.1.int()?;
    let width_mm = x as f32 / 100.0;
    match &size.iter().find(|(n, _)| n == "y-dimension")?.1 {
        Value::Range(..) => Some(Media {
            width_mm,
            length_mm: None,
            kind: Kind::Continuous,
        }),
        Value::Integer(y) => Some(Media {
            width_mm,
            length_mm: Some(*y as f32 / 100.0),
            kind: Kind::DieCut,
        }),
        _ => None,
    }
}

fn mm(v: f32) -> String {
    let rounded = (v * 10.0).round() / 10.0;
    if rounded.fract() == 0.0 {
        format!("{}", rounded as i32)
    } else {
        format!("{rounded}")
    }
}

/// The `media` job attribute for a page of `width × page_length_mm`: the queue's own size when one
/// matches within half a millimetre, else `Custom.<w>x<l>mm` (plan, decided question 18).
pub fn media_option(m: &Media, page_length_mm: f32, supported: &[String]) -> String {
    let page = Media {
        width_mm: m.width_mm,
        length_mm: Some(page_length_mm),
        kind: Kind::DieCut,
    };
    supported
        .iter()
        .find(|k| from_keyword(k).is_some_and(|s| s.kind == Kind::DieCut && s.same_as(&page)))
        .cloned()
        .unwrap_or_else(|| format!("Custom.{}x{}mm", mm(m.width_mm), mm(page_length_mm)))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ipp::Value;

    /// Mutation (MT10): drop the `in` unit branch of `from_keyword` -> the Dymo keyword in inches
    /// parses to nothing and the second assertion fails.
    #[test]
    fn a_pwg_keyword_names_its_size() {
        assert_eq!(
            from_keyword("om_dk-22205_62x100mm"),
            Some(Media {
                width_mm: 62.0,
                length_mm: Some(100.0),
                kind: Kind::DieCut
            })
        );
        let dymo = from_keyword("oe_w162h90_2.25x1.25in").unwrap();
        assert!(
            (dymo.width_mm - 57.15).abs() < 0.01 && (dymo.length_mm.unwrap() - 31.75).abs() < 0.01
        );
        assert_eq!(
            from_keyword("roll_max_62x1000mm").map(|m| m.kind),
            Some(Kind::Continuous)
        );
        assert_eq!(
            from_keyword("Custom.62x29mm"),
            Some(Media {
                width_mm: 62.0,
                length_mm: Some(29.0),
                kind: Kind::DieCut
            })
        );
        assert_eq!(from_keyword("na_letter"), None);
    }

    #[test]
    fn a_media_col_with_a_range_is_a_roll() {
        let size = vec![
            ("x-dimension".to_owned(), Value::Integer(6200)),
            ("y-dimension".to_owned(), Value::Range(0, 100_000)),
        ];
        assert_eq!(
            from_col(&size),
            Some(Media {
                width_mm: 62.0,
                length_mm: None,
                kind: Kind::Continuous
            })
        );
        let label = vec![
            ("x-dimension".to_owned(), Value::Integer(2900)),
            ("y-dimension".to_owned(), Value::Integer(9000)),
        ];
        assert_eq!(
            from_col(&label),
            Some(Media {
                width_mm: 29.0,
                length_mm: Some(90.0),
                kind: Kind::DieCut
            })
        );
    }

    #[test]
    fn the_queues_own_size_wins_over_a_custom_one() {
        let die = Media {
            width_mm: 29.0,
            length_mm: Some(90.0),
            kind: Kind::DieCut,
        };
        assert_eq!(
            media_option(&die, 90.0, &["om_dk-11201_29x90mm".to_owned()]),
            "om_dk-11201_29x90mm"
        );
        let roll = Media {
            width_mm: 62.0,
            length_mm: None,
            kind: Kind::Continuous,
        };
        assert_eq!(
            media_option(&roll, 26.0, &["om_dk-11201_29x90mm".to_owned()]),
            "Custom.62x26mm"
        );
        assert_eq!(media_option(&roll, 26.5, &[]), "Custom.62x26.5mm");
    }

    #[test]
    fn the_same_labels_within_half_a_millimetre() {
        let a = Media {
            width_mm: 62.0,
            length_mm: None,
            kind: Kind::Continuous,
        };
        assert!(a.same_as(&Media {
            width_mm: 62.4,
            ..a
        }));
        assert!(!a.same_as(&Media {
            width_mm: 62.6,
            ..a
        }));
        assert!(!a.same_as(&Media {
            width_mm: 62.0,
            length_mm: Some(62.0),
            kind: Kind::DieCut
        }));
    }
}
