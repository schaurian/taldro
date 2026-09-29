//! One PDF page at the media's exact size: the QR code as filled rectangles, the text as filled
//! glyph outlines. Uncompressed (decided question 29); no document information.

use pdf_writer::{Content, Finish, Pdf, Rect, Ref};

use super::fit::{Layout, QUIET, em};
use super::font::{self, Seg};

/// Points per millimetre.
pub const PT: f32 = 72.0 / 25.4;

pub fn write(l: &Layout) -> Vec<u8> {
    let (catalog, tree, page, body) = (Ref::new(1), Ref::new(2), Ref::new(3), Ref::new(4));
    let mut pdf = Pdf::new();
    pdf.catalog(catalog).pages(tree);
    pdf.pages(tree).kids([page]).count(1);
    let mut p = pdf.page(page);
    p.media_box(Rect::new(0.0, 0.0, l.page_w * PT, l.page_h * PT));
    p.parent(tree);
    p.contents(body);
    p.finish();

    // A canvas point on the page: turned a quarter when the canvas is, never mirrored.
    let at = |x: f32, y: f32| -> (f32, f32) {
        let (px, py) = if l.rotated {
            (y, l.canvas_w - x)
        } else {
            (x, y)
        };
        (px * PT, py * PT)
    };
    let mut c = Content::new();
    c.set_fill_gray(0.0);
    if let Some(q) = &l.qr {
        let m = q.module_mm();
        for row in 0..q.modules {
            for col in 0..q.modules {
                if !q.dark[row * q.modules + col] {
                    continue;
                }
                let x0 = q.x + (QUIET + col) as f32 * m;
                let y0 = q.y + q.box_mm - (QUIET + row + 1) as f32 * m;
                let (ax, ay) = at(x0, y0);
                let (bx, by) = at(x0 + m, y0 + m);
                c.rect(ax.min(bx), ay.min(by), (bx - ax).abs(), (by - ay).abs());
            }
        }
        c.fill_nonzero();
    }
    for line in &l.lines {
        let e = em(line.cap);
        let pt = |x: f32, y: f32| at(line.x + x * e, line.baseline + y * e);
        for seg in font::outline(&line.text).0 {
            match seg {
                Seg::Move(x, y) => {
                    let (a, b) = pt(x, y);
                    c.move_to(a, b);
                }
                Seg::Line(x, y) => {
                    let (a, b) = pt(x, y);
                    c.line_to(a, b);
                }
                Seg::Cubic(x1, y1, x2, y2, x, y) => {
                    let (a1, b1) = pt(x1, y1);
                    let (a2, b2) = pt(x2, y2);
                    let (a, b) = pt(x, y);
                    c.cubic_to(a1, b1, a2, b2, a, b);
                }
                Seg::Close => {
                    c.close_path();
                }
            }
        }
        c.fill_nonzero();
    }
    pdf.stream(body, &c.finish());
    pdf.finish()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::labels::fit::tests::{LINK, every_option, stocks, text};
    use crate::labels::{Options, render};
    use crate::printing::dto::LabelContent;

    /// The page's size in points, from `/MediaBox [0 0 w h]`.
    fn media_box(pdf: &[u8]) -> (f32, f32) {
        let s = String::from_utf8_lossy(pdf);
        let at = s.find("/MediaBox [").expect("a MediaBox") + "/MediaBox [".len();
        let n: Vec<f32> = s[at..]
            .split(']')
            .next()
            .unwrap()
            .split_whitespace()
            .map(|v| v.parse().unwrap())
            .collect();
        (n[2], n[3])
    }

    /// The one content stream, as text (it is never compressed: decided question 29).
    fn content(pdf: &[u8]) -> String {
        let s = String::from_utf8_lossy(pdf).into_owned();
        let start = s.find("stream").expect("a stream") + "stream".len();
        let body = s[start..].trim_start_matches(['\r', '\n']);
        body[..body.find("endstream").expect("its end")].to_owned()
    }

    /// Every `x y w h re` of the page, in points.
    fn rects(pdf: &[u8]) -> Vec<[f32; 4]> {
        let mut stack: Vec<f32> = Vec::new();
        let mut out = Vec::new();
        for token in content(pdf).split_whitespace() {
            if let Ok(v) = token.parse::<f32>() {
                stack.push(v);
                continue;
            }
            if token == "re" && stack.len() >= 4 {
                let n = stack.len();
                out.push([stack[n - 4], stack[n - 3], stack[n - 2], stack[n - 1]]);
            }
            stack.clear();
        }
        out
    }

    /// The page's rectangles, filled black on white at 12 pixels per millimetre, decoded.
    fn decode(pdf: &[u8]) -> String {
        const PX: f32 = 12.0;
        let (wp, hp) = media_box(pdf);
        let (w, h) = (
            (wp / PT * PX).ceil() as usize,
            (hp / PT * PX).ceil() as usize,
        );
        let mut px = vec![255u8; w * h];
        for [x, y, rw, rh] in rects(pdf) {
            let (x0, x1) = (
                (x / PT * PX).round() as usize,
                ((x + rw) / PT * PX).round() as usize,
            );
            let (y0, y1) = (
                (y / PT * PX).round() as usize,
                ((y + rh) / PT * PX).round() as usize,
            );
            for row in y0..y1.min(h) {
                for col in x0..x1.min(w) {
                    px[(h - 1 - row) * w + col] = 0;
                }
            }
        }
        let mut img = rqrr::PreparedImage::prepare_from_greyscale(w, h, |x, y| px[y * w + x]);
        let grids = img.detect_grids();
        assert_eq!(grids.len(), 1, "one QR code on the page");
        grids[0].decode().expect("the QR code decodes").1
    }

    /// Mutation (MP18): the MediaBox written as `page_h × page_w` -> every die-cut stock's width
    /// and length swap and the first `assert!` fails (29 × 90 reads 90 × 29).
    #[test]
    fn the_page_is_the_media() {
        for (name, media) in stocks() {
            let opts = Options {
                content: LabelContent::NumberOnly,
                show_name: true,
                large: false,
            };
            let r = render(&media, &opts, &text("Drill")).unwrap();
            let (w, h) = media_box(&r.pdf);
            assert!(
                (w - media.width_mm * PT).abs() < 0.01,
                "{name}: width {w} pt"
            );
            let expected = media.length_mm.unwrap_or(r.layout.page_h);
            assert!((h - expected * PT).abs() < 0.01, "{name}: length {h} pt");
        }
    }

    /// Mutation (MP19): the modules inverted (`if q.dark[..] { continue }`) -> the rectangles are
    /// the light modules and no decoder finds a code; `assert_eq!(grids.len(), 1)` fails.
    #[test]
    fn every_stock_decodes_to_its_link() {
        for (name, media) in stocks() {
            for opts in every_option()
                .into_iter()
                .filter(|o| o.content != LabelContent::NumberOnly)
            {
                let Ok(r) = render(&media, &opts, &text("Akkuschrauber")) else {
                    continue;
                };
                assert_eq!(decode(&r.pdf), LINK, "{name} {opts:?}");
            }
        }
    }

    /// Regression net (MP22): a label PDF says nothing but the page -- no document information, no
    /// text a copy could lift: the number and the name are outlines.
    #[test]
    fn the_pdf_carries_nothing_but_the_page() {
        let opts = Options {
            content: LabelContent::QrAndNumber,
            show_name: true,
            large: false,
        };
        let r = render(
            &crate::labels::fit::tests::roll(62.0),
            &opts,
            &text("Akkuschrauber"),
        )
        .unwrap();
        let s = String::from_utf8_lossy(&r.pdf);
        assert!(s.starts_with("%PDF-"));
        for absent in [
            "/Info",
            "/Producer",
            "/Font",
            "Akkuschrauber",
            "000-042",
            LINK,
        ] {
            assert!(!s.contains(absent), "{absent} in the PDF");
        }
        assert!(r.pdf.len() < 200_000, "{} bytes", r.pdf.len());
    }
}
