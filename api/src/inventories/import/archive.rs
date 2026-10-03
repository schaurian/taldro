//! The archive, read: first its central directory, then one entry at a time, never more.
//!
//! Since issue #281 the only entry an import archive may hold is `inventory.json`; a photograph is
//! refused by name, before a byte of it is read.
//!
//! The census is the whole defence. It runs before a byte is extracted, on the central directory
//! alone, and it answers every question the rest of the import would otherwise have to ask while
//! already holding a transaction: whether the one entry allowed is there, what it is called, and
//! whether the size it claims is one a real manifest could have. A zip bomb is a lie told in the
//! central directory, so it is refused there -- not discovered two hundred megabytes into an
//! extraction.
//!
//! The second defence is that the census's numbers are still not believed. Every extraction runs
//! through a reader capped at the declared size, and a stream that produces one byte more than it
//! declared is refused: a central directory and a local header that disagree is the oldest trick
//! in the format.

use std::collections::BTreeSet;

use async_zip::Compression;
use async_zip::tokio::read::seek::ZipFileReader;
use futures_lite::io::AsyncReadExt;

use crate::error::{AppError, AppResult};
use crate::inventories::import::entry::{self, Entry, MANIFEST};
use crate::inventories::import::{
    MAX_MANIFEST_BYTES, PHOTOGRAPHS_GO_SEPARATELY, RECEIPTS_GO_SEPARATELY,
};

/// What the central directory said, once it has been believed as far as it may be.
pub struct Census {
    /// Always entry 0: the census requires it, and `export::archive::write` always writes it
    /// first, so the requirement costs a real archive nothing and lets the whole shape of the
    /// import be known before an extraction begins.
    pub manifest_size: u64,
}

pub struct Archive {
    // The `tokio` alias, which is itself `base::ZipFileReader<Compat<R>>` -- naming the `Compat`
    // here as well would wrap it twice and nothing would satisfy the reader's trait bounds.
    //
    // `Option`, because every call hands the reader to a task and takes it back (see `guarded`):
    // a reader whose task panicked is gone, and the next call has to answer rather than unwrap.
    reader: Option<ZipFileReader<tokio::io::BufReader<tokio::fs::File>>>,
}

/// Why every `async_zip` call in this module runs on its own task.
///
/// async_zip 0.0.19 **panics** on some malformed archives -- measured, on the first run of this
/// module's own corpus test: a bit-flipped central directory reaches
/// `async_zip/src/spec/parse.rs:274` and unwinds. A panic in a handler is not an `AppError`: it
/// unwinds past every `?` here, hyper answers by closing the connection, and the one promise this
/// module makes -- *every* refusal is a 4xx with a sentence -- is broken by an archive an attacker
/// chooses. `tokio::spawn` is the isolation: the task's `JoinError` says it panicked, and the
/// caller answers the 422 the archive earned. The alternative was a patched or replaced zip
/// reader, which is a larger change than this feature justifies; the corpus test is what will
/// notice if the next version of the crate still needs it.
async fn guarded<T, F>(field: &str, fut: F) -> AppResult<T>
where
    F: std::future::Future<Output = T> + Send + 'static,
    T: Send + 'static,
{
    match tokio::spawn(fut).await {
        Ok(value) => Ok(value),
        Err(e) if e.is_panic() => {
            tracing::warn!(
                entry = field,
                "the zip reader panicked on an archive; answering 422"
            );
            Err(AppError::field(
                field,
                "cannot be read: the archive is malformed",
            ))
        }
        // Cancellation. Nothing cancels these tasks, so this is a bug rather than an archive.
        Err(e) => Err(AppError::Internal(anyhow::anyhow!(
            "the archive reader task did not finish: {e}"
        ))),
    }
}

/// Opens the spool and takes the census, or says which entry was wrong.
///
/// The whole census runs inside `guarded`, because reading a central directory is the part of
/// this module that touches the most attacker-chosen bytes.
pub async fn open(file: tokio::fs::File) -> AppResult<(Archive, Census)> {
    guarded(MANIFEST, async move { census(file).await }).await?
}

async fn census(file: tokio::fs::File) -> AppResult<(Archive, Census)> {
    // Buffered: `with_tokio` wants an `AsyncBufRead`, and a central-directory scan is a great
    // many small reads over a file whose directory an attacker chooses the shape of.
    let reader = ZipFileReader::with_tokio(tokio::io::BufReader::new(file))
        .await
        .map_err(|e| AppError::field(MANIFEST, &format!("the file is not a zip archive: {e}")))?;

    let entries = reader.file().entries();
    if entries.is_empty() {
        return Err(AppError::field(MANIFEST, "the archive is empty"));
    }

    let mut manifest_size = None;
    let mut seen: BTreeSet<String> = BTreeSet::new();

    for (index, stored) in entries.iter().enumerate() {
        // A name that is not UTF-8 is not a name this grammar can match, and the raw bytes are
        // not something to put in an error document.
        let name = stored
            .filename()
            .as_str()
            .map_err(|_| AppError::field(MANIFEST, "an entry name is not valid UTF-8"))?
            .to_owned();
        if !seen.insert(name.clone()) {
            return Err(AppError::field(&name, "appears twice in the archive"));
        }
        // Only what the export writes. `Stored` for photographs, `Deflate` for the manifest;
        // every other method is a format this server does not read, and saying so is better than
        // failing halfway through an extraction.
        if !matches!(
            stored.compression(),
            Compression::Stored | Compression::Deflate
        ) {
            return Err(AppError::field(
                &name,
                "is compressed with a method a taldro export does not use",
            ));
        }
        let declared = stored.uncompressed_size();

        match entry::parse(&name).map_err(|why| AppError::field(&name, &why))? {
            Entry::Manifest => {
                if index != 0 {
                    return Err(AppError::field(
                        MANIFEST,
                        "has to be the first entry of the archive",
                    ));
                }
                if declared > MAX_MANIFEST_BYTES {
                    return Err(AppError::field(
                        MANIFEST,
                        "is larger than this server reads",
                    ));
                }
                manifest_size = Some(declared);
            }
            // One entry is admitted: the manifest. Whatever comes second is refused here, from the
            // central directory, so this loop never passes index 1 and a directory of a hundred
            // thousand entries costs no more than two (decided question 19).
            Entry::Image { .. } => {
                return Err(AppError::field(&name, PHOTOGRAPHS_GO_SEPARATELY));
            }
            Entry::Receipt { .. } => {
                return Err(AppError::field(&name, RECEIPTS_GO_SEPARATELY));
            }
        }
    }

    let manifest_size = manifest_size
        .ok_or_else(|| AppError::field(MANIFEST, "is missing: this is not a taldro export"))?;
    Ok((
        Archive {
            reader: Some(reader),
        },
        Census { manifest_size },
    ))
}

impl Archive {
    /// One entry's bytes, and never one byte more than `cap`.
    ///
    /// `cap` comes from the census, which read the central directory. The local header is read
    /// here, by a different code path, and the two are allowed to disagree -- which is exactly
    /// why this reads `cap + 1` and refuses anything that fills it. A declared size is a claim,
    /// not a measurement.
    pub async fn read(&mut self, index: usize, cap: u64, name: &str) -> AppResult<Vec<u8>> {
        let Some(reader) = self.reader.take() else {
            // A previous read's task panicked and took the reader with it. Nothing more can be
            // read from this archive, and the archive is what was wrong.
            return Err(AppError::field(
                name,
                "cannot be read: the archive is malformed",
            ));
        };
        let owned = name.to_owned();
        let (reader, out) = guarded(name, async move {
            let mut reader = reader;
            let out = read_entry(&mut reader, index, cap, &owned).await;
            (reader, out)
        })
        .await?;
        self.reader = Some(reader);
        out
    }
}

/// The read itself, off the `Archive` so that it can be moved into a task with the reader.
async fn read_entry(
    archive: &mut ZipFileReader<tokio::io::BufReader<tokio::fs::File>>,
    index: usize,
    cap: u64,
    name: &str,
) -> AppResult<Vec<u8>> {
    let mut reader = archive
        .reader_without_entry(index)
        .await
        .map_err(|e| AppError::field(name, &format!("cannot be read: {e}")))?;
    let mut out = Vec::new();
    let read = (&mut reader)
        .take(cap.saturating_add(1))
        .read_to_end(&mut out)
        .await
        .map_err(|e| AppError::field(name, &format!("cannot be read: {e}")))?;
    if read as u64 > cap {
        return Err(AppError::field(
            name,
            "holds more data than the archive's directory declared",
        ));
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Where a zip's central directory keeps an entry's uncompressed size, and where its name
    /// starts. A bomb is a lie told in exactly these four bytes, so a test that wants to prove
    /// the census refuses the lie has to be able to tell it.
    const CD_SIGNATURE: [u8; 4] = [b'P', b'K', 1, 2];
    const CD_UNCOMPRESSED_SIZE: usize = 24;
    const CD_NAME: usize = 46;

    /// A real archive of tiny entries whose directory claims each photograph is `declared` bytes.
    /// The `zip` crate will not write a lie, and an attacker does not use the `zip` crate.
    fn lying_zip(names: &[&str], declared: u32) -> Vec<u8> {
        use std::io::Write;
        let mut out = std::io::Cursor::new(Vec::new());
        {
            let mut w = zip::ZipWriter::new(&mut out);
            for name in names {
                w.start_file::<_, ()>(*name, zip::write::SimpleFileOptions::default())
                    .expect("the fixture writes");
                w.write_all(b"x").expect("the fixture writes");
            }
            w.finish().expect("the fixture closes");
        }
        let mut bytes = out.into_inner();
        let mut i = 0;
        while i + CD_NAME <= bytes.len() {
            if bytes[i..i + 4] != CD_SIGNATURE {
                i += 1;
                continue;
            }
            let name_len = u16::from_le_bytes([bytes[i + 28], bytes[i + 29]]) as usize;
            let name =
                String::from_utf8_lossy(&bytes[i + CD_NAME..i + CD_NAME + name_len]).into_owned();
            if name.starts_with("images/") {
                bytes[i + CD_UNCOMPRESSED_SIZE..i + CD_UNCOMPRESSED_SIZE + 4]
                    .copy_from_slice(&declared.to_le_bytes());
            }
            i += CD_NAME + name_len;
        }
        bytes
    }

    async fn spooled(bytes: Vec<u8>) -> tokio::fs::File {
        crate::inventories::import::spool::to_temp_file(
            axum::body::Body::from(bytes),
            crate::inventories::import::MAX_IMPORT_BYTES,
        )
        .await
        .expect("the fixture spools")
    }

    /// The census admits one entry, the manifest. A photograph after it is refused from the
    /// central directory, before a byte of it is read, with the sentence that tells a client what
    /// to do instead (decided question 1).
    #[tokio::test]
    async fn a_photograph_in_the_archive_is_refused_from_the_directory() {
        let name = "images/018f4b2c-0000-7000-8000-000000000001.png";
        let bytes = lying_zip(&["inventory.json", name], 1);
        let Err(err) = open(spooled(bytes).await).await else {
            panic!("a photograph in the archive is refused");
        };
        let crate::error::AppError::Validation(fields) = err else {
            panic!("a 422 naming the entry");
        };
        assert_eq!(fields[0].field, name);
        assert_eq!(
            fields[0].message,
            crate::inventories::import::PHOTOGRAPHS_GO_SEPARATELY
        );
    }

    /// The other half of "the numbers are still not believed": the directory may also lie the
    /// other way, declaring less than the entry holds, and the capped reader is what catches it.
    #[tokio::test]
    async fn an_entry_that_holds_more_than_it_declared_is_refused() {
        let bytes = lying_zip(&["inventory.json"], 0);
        let (mut archive, census) = open(spooled(bytes).await)
            .await
            .expect("the census admits a one-byte manifest");
        assert_eq!(census.manifest_size, 1);
        let err = archive
            .read(0, 0, MANIFEST)
            .await
            .expect_err("one byte is more than the zero the caller allowed");
        let crate::error::AppError::Validation(fields) = err else {
            panic!("a lying entry is a 422");
        };
        assert!(
            fields.iter().any(|f| f.message.contains("more data than")),
            "{fields:?}"
        );
    }

    /// The property `import_inventory` exists to have: **whatever the bytes are, the answer is a
    /// sentence and never a crash**.
    ///
    /// This was meant to be the fuzzer's job (the plan's decided question 19), and the fuzzer
    /// cannot do it: Schemathesis has no serializer for `application/zip`, so it errors on the
    /// operation instead of generating a single case -- measured on PR 2's first run,
    /// "No supported serializers for media types: application/zip". So the corpus lives here,
    /// deterministic and seeded, over the two functions that actually read attacker-controlled
    /// bytes: the census and the manifest parser. Every case must answer `Err(Validation)` or a
    /// well-formed `Ok`, and none may panic or produce `AppError::Internal` -- an `Internal` on
    /// this path is the bug the whole module exists to prevent.
    #[tokio::test]
    async fn a_thousand_malformed_archives_are_all_sentences_and_none_is_a_crash() {
        // xorshift64*, so the corpus is the same on every machine and every run: a fuzz finding
        // nobody can reproduce is a rumour.
        let mut state: u64 = 0x2026_0918_1207;
        let mut next = move || {
            state ^= state << 13;
            state ^= state >> 7;
            state ^= state << 17;
            state
        };
        let good = lying_zip(&["inventory.json"], 1024);

        for case in 0..1000 {
            let bytes = match case % 4 {
                // Pure noise, of every length up to a few kilobytes.
                0 => {
                    let len = (next() % 4096) as usize;
                    (0..len).map(|_| (next() % 256) as u8).collect::<Vec<u8>>()
                }
                // A real archive, truncated anywhere -- the shape a half-finished upload has.
                1 => {
                    let cut = (next() as usize) % good.len().max(1);
                    good[..cut].to_vec()
                }
                // A real archive with bytes flipped: the central directory says one thing and the
                // entries another, which is the whole family of zip attacks.
                2 => {
                    let mut b = good.clone();
                    for _ in 0..(1 + next() % 8) {
                        let at = (next() as usize) % b.len();
                        b[at] ^= (next() % 256) as u8;
                    }
                    b
                }
                // A real archive with noise appended or prepended.
                _ => {
                    let mut b = if next() % 2 == 0 {
                        good.clone()
                    } else {
                        Vec::new()
                    };
                    for _ in 0..(next() % 64) {
                        b.push((next() % 256) as u8);
                    }
                    b
                }
            };

            let file = spooled(bytes).await;
            let opened = open(file).await;
            let (mut archive, census) = match opened {
                Ok(pair) => pair,
                Err(e) => {
                    assert!(
                        matches!(e, crate::error::AppError::Validation(_)),
                        "case {case}: a malformed archive is a 422, got {e:?}"
                    );
                    continue;
                }
            };
            // It opened, so the bytes got as far as a manifest read -- which is the other place
            // attacker bytes are interpreted.
            match archive.read(0, census.manifest_size, MANIFEST).await {
                Ok(manifest) => {
                    if let Err(e) = crate::inventories::import::document::parse(&manifest) {
                        assert!(
                            matches!(e, crate::error::AppError::Validation(_)),
                            "case {case}: a malformed manifest is a 422, got {e:?}"
                        );
                    }
                }
                Err(e) => assert!(
                    matches!(e, crate::error::AppError::Validation(_)),
                    "case {case}: an unreadable entry is a 422, got {e:?}"
                ),
            }
        }
    }
}
