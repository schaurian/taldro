//! The zip, written entry by entry from row pages and never held whole.
//!
//! Two entry kinds and two reasons. `inventory.json` is written with `write_entry_stream`, whose
//! local header carries no size and no CRC and whose data descriptor comes after the bytes -- the
//! only way to emit an entry whose length nobody knows until the last item page has been read.
//! Every photo is written with `write_entry_whole`: its size and CRC ARE known (the row is in
//! hand), so it gets an ordinary local header, which is what the widest range of zip readers
//! likes best. Photos are `Stored`: a JPEG or a PNG is already compressed, and deflating one
//! spends CPU to grow it.

use async_zip::tokio::write::ZipFileWriter;
use async_zip::{Compression, ZipEntryBuilder};
use serde::Serialize;
use sqlx::PgPool;
use tokio::io::AsyncWrite;
use uuid::Uuid;

use crate::inventories::export::model::{self, ExportHead};

/// `{ …fields…,` -- the object with its closing brace turned into a comma, so the two streamed
/// arrays can be appended to it. The alternative is building the whole document as a `Value`,
/// which is the one thing this module exists to avoid.
fn open_object<T: Serialize>(value: &T) -> anyhow::Result<Vec<u8>> {
    let mut bytes = serde_json::to_vec(value)?;
    match bytes.pop() {
        Some(b'}') => bytes.push(b','),
        other => anyhow::bail!("the export head serialised to {other:?}, not to an object"),
    }
    Ok(bytes)
}

pub async fn write<W>(
    writer: W,
    pool: PgPool,
    inventory_id: Uuid,
    head: ExportHead,
) -> anyhow::Result<W>
where
    W: AsyncWrite + Unpin + Send,
{
    // The futures trait, not tokio's: see the `futures-lite` note in Cargo.toml. `json.close()`
    // below is `EntryStreamWriter`'s own inherent method -- the one that writes the entry's data
    // descriptor -- and an inherent method wins over this trait's same-named one.
    use futures_lite::io::AsyncWriteExt;

    let mut zip = ZipFileWriter::with_tokio(writer);
    let mut json = zip
        .write_entry_stream(ZipEntryBuilder::new(
            "inventory.json".into(),
            Compression::Deflate,
        ))
        .await?;

    json.write_all(&open_object(&head)?).await?;

    // ONE SNAPSHOT for the whole document. Each page is its own statement, and at READ COMMITTED
    // each statement sees whatever committed before it -- so a box trashed and restored between
    // two pages was written trashed on one page while the thing inside it, read after the restore,
    // was written live: an archive saying "a live item inside a trashed box", which no database
    // state ever said and which the trash cannot hold (a purge of the box would cascade into the
    // live item). REPEATABLE READ pins the snapshot the first page takes for every page after it.
    // Read-only, so it cannot fail with a serialization error. Taken here, after the head is
    // written, and only for the document: the photos and receipts after it are one row per
    // statement on the pool, so a client that reads them slowly holds no connection between rows.
    let mut snapshot = crate::db::begin_snapshot_read(&pool).await?;

    // The retired numbers before the items, so the one unbounded array is last: a consumer reading
    // the document as a stream has the whole numbering state before the first item arrives.
    json.write_all(b"\"retired_numbers\":[").await?;
    let mut after = String::new();
    let mut first = true;
    loop {
        let page = model::retired_number_page(&mut *snapshot, inventory_id, &after).await?;
        let Some(last) = page.last().cloned() else {
            break;
        };
        for tag in &page {
            if !std::mem::take(&mut first) {
                json.write_all(b",").await?;
            }
            json.write_all(&serde_json::to_vec(tag)?).await?;
        }
        after = last;
    }

    json.write_all(b"],\"items\":[").await?;
    let mut after = Uuid::nil();
    let mut first = true;
    loop {
        let mut page = model::item_page(&mut *snapshot, inventory_id, after).await?;
        if !head.receipts {
            // A viewer's export names no receipt entry, because it carries none (#575).
            for purchase in page.iter_mut().filter_map(|i| i.purchase.as_mut()) {
                purchase.receipt = None;
            }
        }
        let Some(last) = page.last().map(|i| i.id) else {
            break;
        };
        for item in &page {
            if !std::mem::take(&mut first) {
                json.write_all(b",").await?;
            }
            json.write_all(&serde_json::to_vec(item)?).await?;
        }
        after = last;
    }
    // Ended before the closing bytes are written: everything the document says has been read.
    snapshot.commit().await?;
    json.write_all(b"]}").await?;
    json.close().await?;

    let mut after = Uuid::nil();
    while let Some(image) = model::next_image(&pool, inventory_id, after).await? {
        let name = format!("images/{}.{}", image.item_id, model::extension(&image.mime));
        zip.write_entry_whole(
            ZipEntryBuilder::new(name.into(), Compression::Stored),
            &image.bytes,
        )
        .await?;
        after = image.item_id;
    }

    // The receipts the purchases point at (#377), each once, after the photos. Editors and owners
    // only (#575): a viewer never reads a receipt document, and an export is no way round that.
    let mut after = Uuid::nil();
    while head.receipts
        && let Some(receipt) = model::next_receipt(&pool, inventory_id, after).await?
    {
        let name = format!(
            "receipts/{}.{}",
            receipt.id,
            model::extension(&receipt.mime)
        );
        zip.write_entry_whole(
            ZipEntryBuilder::new(name.into(), Compression::Stored),
            &receipt.bytes,
        )
        .await?;
        after = receipt.id;
    }

    // Without this the central directory is never written and the archive is not one. The writer
    // comes back unflushed: a caller writing to a file flushes and syncs it (`backup`), and the
    // response body ends when the pipe is dropped.
    Ok(zip.close().await?.into_inner())
}

#[cfg(test)]
mod tests {
    use super::open_object;

    #[test]
    fn opening_an_object_replaces_its_closing_brace_with_a_comma() {
        let value = serde_json::json!({ "a": 1 });
        assert_eq!(open_object(&value).unwrap(), br#"{"a":1,"#.to_vec());
    }

    #[test]
    fn opening_anything_that_is_not_an_object_is_an_error() {
        assert!(open_object(&serde_json::json!([1, 2])).is_err());
    }
}
