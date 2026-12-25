//! Labels for label printers (spec *Automatic label fit*): one PDF page at the exact size of what
//! is loaded. `fit` decides where everything goes, `font` measures and outlines the text, `pdf`
//! writes the page. Nothing here reads the database.

pub mod font;

pub mod fit;
pub mod pdf;

use serde::{Deserialize, Serialize};

use crate::printing::dto::LabelContent;

/// The words and the link of one label, decided by the caller (the printing module): `primary` is
/// the item's number, or its name when it has none; `name` is shown under a number only.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct LabelText {
    pub link: String,
    pub primary: String,
    pub primary_is_number: bool,
    pub name: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Options {
    pub content: LabelContent,
    pub show_name: bool,
    pub large: bool,
}

use crate::printing::dto::Media;

/// A drawn label: the PDF and the layout it was written from.
#[derive(Debug, Clone)]
pub struct Rendered {
    pub pdf: Vec<u8>,
    pub layout: fit::Layout,
}

/// The label for `media`, or why there is none, before anything is drawn.
pub fn render(media: &Media, opts: &Options, text: &LabelText) -> Result<Rendered, fit::Unfit> {
    let layout = fit::layout(media, opts, text)?;
    let pdf = pdf::write(&layout);
    Ok(Rendered { pdf, layout })
}
