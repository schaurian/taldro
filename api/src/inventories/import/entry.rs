//! What an archive entry may be called, and nothing else.
//!
//! A zip entry name is the one field in the format that can name something outside the archive,
//! and every extraction bug ever written starts by trusting one. So this module does not
//! sanitise a name -- it matches one, against the two shapes `export::archive::write` produces,
//! and refuses everything else including the shapes that *would* sanitise cleanly. Nothing here
//! touches a file system: the archive is never unpacked to disk, entries go straight to the
//! database, and this grammar is what says an entry is addressed to an item of this archive and
//! not to a path.

use uuid::Uuid;

/// The one entry that is not a photograph, and the one the census requires to come first.
pub const MANIFEST: &str = "inventory.json";

const IMAGES: &str = "images/";

/// Where an export (version 2) keeps the receipts its purchases point at (#377).
const RECEIPTS: &str = "receipts/";

/// The extensions `export::model::extension` writes for a stored receipt.
const RECEIPT_EXTENSIONS: [&str; 4] = ["jpg", "png", "pdf", "txt"];

/// The extensions `export::model::extension` can write. `webp` is here and is still refused later
/// by `images::decode::probe`: the grammar says what an export may be called, the decoder says
/// what this server can store, and conflating the two would make a forward-compatible archive
/// name look like an attack.
const EXTENSIONS: [&str; 3] = ["jpg", "png", "webp"];

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Entry {
    Manifest,
    Image {
        item: Uuid,
        ext: &'static str,
    },
    /// `receipts/<receipt id>.<ext>`: a stored receipt, sent separately like a photograph.
    Receipt {
        receipt: Uuid,
    },
}

/// The sentence in `Err` becomes a `FieldError`'s `message`; the caller puts the raw entry name
/// in `field`, so a person reading the failure sees exactly which entry was wrong.
pub fn parse(name: &str) -> Result<Entry, String> {
    if name == MANIFEST {
        return Ok(Entry::Manifest);
    }
    // Before anything else, because these are the answers to "can this name reach outside".
    // Checked on the whole string rather than per segment: a backslash is a separator on one of
    // the three platforms a client runs on, and a NUL truncates a path in every C API underneath.
    if name.starts_with('/')
        || name.starts_with('\\')
        || name.contains('\\')
        || name.contains('\0')
        || name
            .split('/')
            .any(|seg| seg.is_empty() || seg == "." || seg == "..")
    {
        return Err("an entry name may not contain a path".to_owned());
    }
    if let Some(rest) = name.strip_prefix(RECEIPTS) {
        let parsed = rest.rsplit_once('.').and_then(|(stem, ext)| {
            RECEIPT_EXTENSIONS
                .contains(&ext)
                .then(|| Uuid::parse_str(stem).ok())
                .flatten()
        });
        return parsed
            .map(|receipt| Entry::Receipt { receipt })
            .ok_or_else(|| "a receipt entry is named <receipt id>.<jpg|png|pdf|txt>".to_owned());
    }
    let Some(rest) = name.strip_prefix(IMAGES) else {
        return Err(format!(
            "a taldro export holds {MANIFEST}, images/<item id>.<jpg|png|webp> and \
             receipts/<receipt id>.<jpg|png|pdf|txt>, nothing else"
        ));
    };
    let Some((stem, ext)) = rest.rsplit_once('.') else {
        return Err("a photograph entry needs an extension".to_owned());
    };
    let Some(ext) = EXTENSIONS.iter().copied().find(|e| *e == ext) else {
        return Err(format!(
            "{ext:?} is not a photograph extension a taldro export writes"
        ));
    };
    let item = Uuid::parse_str(stem)
        .map_err(|_| "a photograph entry is named after its item's id".to_owned())?;
    Ok(Entry::Image { item, ext })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_manifest_and_a_photo_are_the_only_two_shapes() {
        assert!(matches!(parse("inventory.json"), Ok(Entry::Manifest)));
        let id = "018f4b2c-0000-7000-8000-000000000001";
        match parse(&format!("images/{id}.jpg")) {
            Ok(Entry::Image { item, ext }) => {
                assert_eq!(item.to_string(), id);
                assert_eq!(ext, "jpg");
            }
            other => panic!("expected an image, got {other:?}"),
        }
        assert!(matches!(
            parse(&format!("images/{id}.png")),
            Ok(Entry::Image { .. })
        ));
        // The export can name a webp (its `extension` maps the mime), so the grammar admits one
        // and `images::decode::probe` is what refuses the bytes. Two rules, one each.
        assert!(matches!(
            parse(&format!("images/{id}.webp")),
            Ok(Entry::Image { .. })
        ));
    }

    /// MUST-RUN mutation target. Every one of these is a real archive an attacker writes, and a
    /// name is the only thing in a zip that can reach outside it.
    ///
    /// The refusal is asserted by its *message*, not merely as an error, and that is the whole
    /// point of the test. Refusing these names is over-determined: `images/../../etc/passwd.jpg`
    /// is also refused because `../../etc/passwd` is not a UUID, so a version of `parse` with the
    /// traversal branch deleted still answers `Err` for every name below and a test that only
    /// asserted `is_err()` would pass over the deletion in silence (measured: it did). Pinning
    /// the message means only the branch that exists to say "this name is a path" can satisfy it.
    #[test]
    fn an_entry_name_may_not_escape_the_archive() {
        const REFUSAL: &str = "an entry name may not contain a path";
        for name in [
            "images/../../etc/passwd.jpg",
            "../inventory.json",
            "/inventory.json",
            "/images/018f4b2c-0000-7000-8000-000000000001.jpg",
            "images\\018f4b2c-0000-7000-8000-000000000001.jpg",
            "C:\\images\\018f4b2c-0000-7000-8000-000000000001.jpg",
            "images/./018f4b2c-0000-7000-8000-000000000001.jpg",
            "images//018f4b2c-0000-7000-8000-000000000001.jpg",
            "images/",
            "images/018f4b2c-0000-7000-8000-000000000001.jpg/",
        ] {
            let err = parse(name).expect_err(
                "an entry name is the one part of a zip that can name something outside it",
            );
            assert_eq!(
                err, REFUSAL,
                "{name:?} has to be refused as a path, by the branch that exists to say so"
            );
        }
    }

    #[test]
    fn anything_that_is_not_one_of_the_two_shapes_is_named_and_refused() {
        for name in [
            "inventory.JSON",
            "Inventory.json",
            "images/not-a-uuid.jpg",
            "images/018f4b2c-0000-7000-8000-000000000001.gif",
            "images/018f4b2c-0000-7000-8000-000000000001",
            "images/018f4b2c-0000-7000-8000-000000000001.jpg.exe",
            "thumbs/018f4b2c-0000-7000-8000-000000000001.jpg",
            "inventory.json\u{0}",
            "",
        ] {
            let err = parse(name).expect_err("not a taldro export entry");
            assert!(!err.is_empty(), "the refusal has to say something");
        }
    }

    /// A zip entry name is bytes; a person's archive can carry any of them. Nothing here may
    /// panic, and nothing may be accepted.
    #[test]
    fn a_name_with_anything_in_it_is_refused_without_panicking() {
        for name in [
            "\u{202e}gpj.x",
            "images/\u{0}.jpg",
            "images/\u{feff}x.jpg",
            "🙂",
        ] {
            assert!(parse(name).is_err());
        }
    }
}
