//! The two template inventories a demo starts from (spec D6), and the copy a guest gets.
//!
//! The trees and their photos are compiled into the binary from `api/assets/demo/`: nothing is
//! downloaded at runtime. Boot and the nightly reset call [`ensure_all`], which builds a template
//! in the database once and rebuilds it only when its checksum or its item count no longer match.
//! A template inventory has no members, so no route can reach it: every inventory route goes
//! through a membership. A guest's inventory is [`copy_into`]: one SQL statement, no image decode.

use std::sync::LazyLock;

use serde::Deserialize;
use sha2::{Digest, Sha256};
use sqlx::PgTransaction;
use uuid::Uuid;

use super::{DEMO_LOCK_CLASS, DemoLang};
use crate::AppState;
use crate::error::{AppError, AppResult};
use crate::images::{self, DecodedImage, decode};
use crate::inventories::model::{self, Numbering};
use crate::items::numbers;

/// The advisory lock key, under [`DEMO_LOCK_CLASS`], that serialises template builds.
const TEMPLATE_LOCK_KEY: i32 = 2;

const TREE_EN: &str = include_str!("../../assets/demo/inventory.en.json");
const TREE_DE: &str = include_str!("../../assets/demo/inventory.de.json");

macro_rules! photos {
    ($($key:literal),* $(,)?) => {
        &[$(($key, include_bytes!(concat!("../../assets/demo/photos/", $key, ".jpg")) as &[u8])),*]
    };
}

/// Every photo a template uses, by its key in `photos.tsv`, in key order (the checksum's order).
pub const PHOTOS: &[(&str, &[u8])] = photos![
    "baubles",
    "bike-pump",
    "boots",
    "cutlery",
    "drill",
    "first-aid",
    "grinder",
    "hdmi",
    "headphones",
    "laptop",
    "level",
    "lights",
    "organiser",
    "repair-stand",
    "screwdrivers",
    "sewing-kit",
    "sewing-machine",
    "sleeping-bag",
    "stove",
];

/// What [`ensure`] did.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Ensured {
    /// The template in the database matches the compiled-in one.
    Unchanged,
    /// The template was missing or stale and has been built anew.
    Rebuilt,
}

/// One template tree: the inventory's name and its top-level items.
#[derive(Debug, Deserialize)]
pub struct TemplateSource {
    pub name: String,
    pub items: Vec<Node>,
}

/// One item of a template tree, as `docs/store/demo/seed-demo.sh` reads it too.
#[derive(Debug, Deserialize)]
pub struct Node {
    pub name: String,
    #[serde(default)]
    pub description: String,
    #[serde(default = "one")]
    pub quantity: i32,
    #[serde(default)]
    pub properties: serde_json::Map<String, serde_json::Value>,
    #[serde(default)]
    pub tags: Vec<String>,
    /// A key of [`PHOTOS`].
    #[serde(default)]
    pub photo: Option<String>,
    #[serde(default)]
    pub children: Vec<Node>,
}

fn one() -> i32 {
    1
}

impl TemplateSource {
    /// Every node, depth first in document order: a parent before its children.
    pub fn nodes(&self) -> Vec<&Node> {
        let mut out = Vec::new();
        let mut stack: Vec<&Node> = self.items.iter().rev().collect();
        while let Some(node) = stack.pop() {
            out.push(node);
            stack.extend(node.children.iter().rev());
        }
        out
    }
}

fn tree(lang: DemoLang) -> &'static str {
    match lang {
        DemoLang::En => TREE_EN,
        DemoLang::De => TREE_DE,
    }
}

static SOURCE_EN: LazyLock<TemplateSource> =
    LazyLock::new(|| serde_json::from_str(TREE_EN).expect("api/assets/demo/inventory.en.json"));
static SOURCE_DE: LazyLock<TemplateSource> =
    LazyLock::new(|| serde_json::from_str(TREE_DE).expect("api/assets/demo/inventory.de.json"));

/// The compiled-in tree of `lang`, parsed once. The unit tests below parse both, so a broken asset
/// fails the build's tests rather than a boot.
pub fn source(lang: DemoLang) -> &'static TemplateSource {
    match lang {
        DemoLang::En => &SOURCE_EN,
        DemoLang::De => &SOURCE_DE,
    }
}

/// Hex SHA-256 over the tree's JSON bytes, then each photo's bytes in key order: any change to
/// either makes [`ensure`] rebuild.
pub fn checksum(lang: DemoLang) -> String {
    let mut hash = Sha256::new();
    hash.update(tree(lang).as_bytes());
    for (_, bytes) in PHOTOS {
        hash.update(bytes);
    }
    // By hand: sha2 0.11's output (a `hybrid_array::Array`) has no `LowerHex`, which 0.10's had.
    hash.finalize().iter().map(|b| format!("{b:02x}")).collect()
}

fn photo(key: &str) -> AppResult<usize> {
    PHOTOS.iter().position(|(k, _)| *k == key).ok_or_else(|| {
        AppError::Internal(anyhow::anyhow!(
            "demo template names photo {key}, which is not compiled in"
        ))
    })
}

/// Decodes every photo off the runtime, through the memory budget like an upload: before any
/// transaction, so no lock is held while pixels are decoded.
async fn decode_photos(state: &AppState) -> AppResult<Vec<DecodedImage>> {
    let mut out = Vec::with_capacity(PHOTOS.len());
    for (_, bytes) in PHOTOS {
        let probe = decode::probe(bytes)?;
        let permit = state
            .budget
            .acquire(probe.cost_mib(bytes.len()), "demo template photo")
            .await?;
        let img = tokio::task::spawn_blocking(move || {
            let _permit = permit;
            decode::decode(bytes.to_vec(), &probe)
        })
        .await
        .map_err(|e| AppError::Internal(e.into()))??;
        out.push(img);
    }
    Ok(out)
}

/// Whether the database's template of `lang` is the compiled-in one: its checksum matches AND its
/// recorded item count equals the live item count of its inventory.
async fn is_current(
    exec: impl sqlx::PgExecutor<'_>,
    lang: DemoLang,
    checksum: &str,
) -> AppResult<bool> {
    let row = sqlx::query!(
        r#"select t.checksum, t.item_count,
                  (select count(*) from items i
                    where i.inventory_id = t.inventory_id and i.deleted_at is null) as "live!"
             from demo_templates t where t.lang = $1"#,
        lang.as_str()
    )
    .fetch_optional(exec)
    .await?;
    Ok(row.is_some_and(|r| r.checksum == checksum && i64::from(r.item_count) == r.live))
}

/// Builds the template of `lang` unless the database already holds this one.
pub async fn ensure(state: &AppState, lang: DemoLang) -> AppResult<Ensured> {
    let checksum = checksum(lang);
    // Every boot of every replica and every nightly reset come here; when nothing changed, that
    // must not cost 19 image decodes. The answer is checked again under the lock below.
    if is_current(&state.pool, lang, &checksum).await? {
        return Ok(Ensured::Unchanged);
    }
    let photos = decode_photos(state).await?;
    let src = source(lang);

    let mut tx = state.pool.begin().await?;
    sqlx::query!(
        "select pg_advisory_xact_lock($1, $2)",
        DEMO_LOCK_CLASS,
        TEMPLATE_LOCK_KEY
    )
    .execute(&mut *tx)
    .await?;
    if is_current(&mut *tx, lang, &checksum).await? {
        tx.commit().await?;
        return Ok(Ensured::Unchanged);
    }
    // The old inventory takes its items, tags, images and its `demo_templates` row with it.
    sqlx::query!(
        "delete from inventories where id = (select inventory_id from demo_templates where lang = $1)",
        lang.as_str()
    )
    .execute(&mut *tx)
    .await?;
    // No membership: nobody can reach a template through the API.
    let inventory_id = Uuid::now_v7();
    sqlx::query!(
        "insert into inventories (id, name, numbering) values ($1, $2, $3)",
        inventory_id,
        src.name,
        Numbering::Auto.as_str()
    )
    .execute(&mut *tx)
    .await?;

    let mut count: i32 = 0;
    let mut stack: Vec<(Option<Uuid>, &Node)> = src.items.iter().rev().map(|n| (None, n)).collect();
    while let Some((parent, node)) = stack.pop() {
        let id = Uuid::now_v7();
        sqlx::query!(
            "insert into items (id, inventory_id, parent_id, name, description, quantity, properties)
             values ($1, $2, $3, $4, $5, $6, $7)",
            id,
            inventory_id,
            parent,
            node.name,
            node.description,
            node.quantity,
            serde_json::Value::Object(node.properties.clone())
        )
        .execute(&mut *tx)
        .await?;
        if !node.tags.is_empty() {
            sqlx::query!(
                "insert into item_tags (inventory_id, tag, item_id, kind)
                 select $1, unnest($2::text[]), $3, 'tag'",
                inventory_id,
                &node.tags,
                id
            )
            .execute(&mut *tx)
            .await?;
        }
        numbers::assign_next(&mut tx, inventory_id, id).await?;
        if let Some(key) = &node.photo {
            images::store(&mut tx, id, &photos[photo(key)?]).await?;
        }
        count += 1;
        stack.extend(node.children.iter().rev().map(|c| (Some(id), c)));
    }

    sqlx::query!(
        "insert into demo_templates (lang, inventory_id, checksum, item_count) values ($1, $2, $3, $4)
         on conflict (lang) do update
           set inventory_id = excluded.inventory_id, checksum = excluded.checksum,
               item_count = excluded.item_count, built_at = now()",
        lang.as_str(),
        inventory_id,
        checksum,
        count
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(Ensured::Rebuilt)
}

/// [`ensure`] for both languages, logging what each did. Boot and the nightly reset call this.
pub async fn ensure_all(state: &AppState) -> AppResult<()> {
    for lang in [DemoLang::En, DemoLang::De] {
        let outcome = ensure(state, lang).await?;
        tracing::info!(lang = lang.as_str(), ?outcome, "demo template");
    }
    Ok(())
}

/// Copies the template inventory `template` into a new inventory owned by `owner`, inside the
/// caller's transaction, and returns the new inventory's id.
///
/// The items, their tags and numbers, and their images go in ONE statement. Data-modifying CTEs
/// see one snapshot and the foreign keys are checked at the end of the statement, so parents,
/// children, tags and images can go in together; `map` is referenced more than once and calls a
/// volatile function, so Postgres materialises it once. Embeddings are not copied: the demo runs
/// with them off (spec D14).
pub async fn copy_into(tx: &mut PgTransaction<'_>, template: Uuid, owner: Uuid) -> AppResult<Uuid> {
    let t = sqlx::query!(
        r#"select name, numbering as "numbering: Numbering", next_number, reuse_numbers
             from inventories where id = $1"#,
        template
    )
    .fetch_optional(&mut **tx)
    .await?
    .ok_or(AppError::NotFound("inventory"))?;
    let id = model::create_owned(
        tx,
        owner,
        &t.name,
        t.numbering,
        t.next_number,
        t.reuse_numbers,
    )
    .await?;
    sqlx::query_scalar!(
        r#"
        -- $1 template inventory, $2 new inventory
        with map as (
          select id as old_id, uuidv7() as new_id
            from items where inventory_id = $1 and deleted_at is null
        ),
        items_in as (
          insert into items (id, inventory_id, parent_id, name, description, quantity, properties)
          select m.new_id, $2, p.new_id, i.name, i.description, i.quantity, i.properties
            from items i join map m on m.old_id = i.id
            left join map p on p.old_id = i.parent_id
          returning id
        ),
        tags as (
          insert into item_tags (inventory_id, tag, item_id, kind)
          select $2, t.tag, m.new_id, t.kind
            from item_tags t join map m on m.old_id = t.item_id
           where t.inventory_id = $1
        ),
        images as (
          insert into item_images (item_id, mime, bytes, thumb, size, width, height)
          select m.new_id, g.mime, g.bytes, g.thumb, g.size, g.width, g.height
            from item_images g join map m on m.old_id = g.item_id
        )
        select count(*) as "n!" from items_in
        "#,
        template,
        id
    )
    .fetch_one(&mut **tx)
    .await?;
    Ok(id)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn both_trees_have_38_items_and_19_photos() {
        for lang in [DemoLang::En, DemoLang::De] {
            let nodes = source(lang).nodes();
            assert_eq!(nodes.len(), 38, "{lang:?}");
            let photos: Vec<_> = nodes.iter().filter_map(|n| n.photo.as_deref()).collect();
            assert_eq!(photos.len(), 19, "{lang:?}");
            for key in photos {
                assert!(photo(key).is_ok(), "{lang:?} names {key}");
            }
        }
    }

    #[test]
    fn the_photos_are_the_keys_of_photos_tsv_in_order() {
        let tsv = include_str!("../../assets/demo/photos.tsv");
        let mut keys: Vec<&str> = tsv
            .lines()
            .filter(|l| !l.starts_with('#') && !l.trim().is_empty())
            .map(|l| l.split('\t').next().unwrap())
            .collect();
        keys.sort_unstable();
        let compiled: Vec<&str> = PHOTOS.iter().map(|(k, _)| *k).collect();
        assert_eq!(compiled, keys);
    }

    #[test]
    fn the_checksum_differs_by_language_and_is_stable() {
        assert_eq!(checksum(DemoLang::En), checksum(DemoLang::En));
        assert_ne!(checksum(DemoLang::En), checksum(DemoLang::De));
        assert_eq!(checksum(DemoLang::En).len(), 64);
    }
}
