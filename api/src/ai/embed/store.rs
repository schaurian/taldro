//! `item_embeddings`: what is in it, who puts it there, and how a server that has never had it
//! catches up.
//!
//! Three ways in, and they are deliberately different in cost. An item write ENQUEUES its id and
//! returns: a person saving an item must not wait on a forward pass, and an embedding that is a
//! second late is a search that is a second stale, which nobody can perceive. The worker drains
//! the queue in batches. The backfill walks whatever has no row -- or a row from another model --
//! under one advisory lock, so a two-replica deployment does the work once.

use std::collections::BTreeMap;
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use sqlx::PgPool;
use sqlx::types::Json as SqlJson;
use tokio::sync::{mpsc, watch};
use uuid::Uuid;

use crate::ai::embed::{Embedder, passage_text, text_hash, vector_literal};

/// Items per forward pass and per statement. The same number in both places, because a batch that
/// is cheap to embed and expensive to write helps nobody.
pub const BACKFILL_BATCH: i64 = 64;
/// Between backfill batches. A backfill runs while the API serves requests, and a loop that never
/// yields the pool is a backfill that makes the server it is improving slower than it was.
pub const BACKFILL_PAUSE: Duration = Duration::from_millis(200);
/// The advisory key, in [`crate::ai::ledger::ADVISORY_CLASS`] (2). `0` is the ledger reservation;
/// `1` is this.
pub const BACKFILL_LOCK: i32 = 1;
/// How many ids the queue holds before an item write starts dropping them. A dropped id is not a
/// lost embedding: the backfill finds it. It is a queue depth nobody should ever reach.
const QUEUE: usize = 4096;

pub struct Embeddings {
    pool: PgPool,
    embedder: Arc<dyn Embedder>,
    tx: mpsc::Sender<Uuid>,
    /// Ids handed to [`Embeddings::enqueue`] and accepted by the queue. Read by a test that wants
    /// to wait for exactly what it caused, and by nothing in production.
    enqueued: Arc<AtomicU64>,
    processed: Arc<AtomicU64>,
    progress: watch::Receiver<u64>,
    /// The catch-ups [`Embeddings::spawn_catch_up`] started, so a test can wait for them.
    catch_ups: crate::mail::Background,
}

impl Embeddings {
    /// The store and the worker that drains its queue.
    ///
    /// The worker holds a [`Weak`], not an `Arc`: an `Arc` would be a cycle through `tx`, the
    /// store would never be dropped, and its pool would outlive the server -- or, in a test, the
    /// database the harness is about to drop.
    pub fn new(pool: PgPool, embedder: Arc<dyn Embedder>) -> Arc<Embeddings> {
        let (tx, mut rx) = mpsc::channel(QUEUE);
        let (progress_tx, progress) = watch::channel(0u64);
        let processed = Arc::new(AtomicU64::new(0));
        let me = Arc::new(Embeddings {
            pool: pool.clone(),
            embedder: embedder.clone(),
            tx,
            enqueued: Arc::new(AtomicU64::new(0)),
            processed: processed.clone(),
            progress,
            catch_ups: crate::mail::Background::default(),
        });
        let worker = Arc::downgrade(&me);
        tokio::spawn(async move {
            let mut batch: Vec<Uuid> = Vec::with_capacity(BACKFILL_BATCH as usize);
            while let Some(first) = rx.recv().await {
                let Some(store) = worker.upgrade() else { break };
                batch.clear();
                batch.push(first);
                // Whatever else is already waiting, up to a batch: a burst of item writes is one
                // forward pass, not twenty.
                while batch.len() < BACKFILL_BATCH as usize {
                    match rx.try_recv() {
                        Ok(id) => batch.push(id),
                        Err(_) => break,
                    }
                }
                let n = batch.len() as u64;
                if let Err(e) = store.refresh(&batch).await {
                    metrics::counter!("taldro_embedding_failures_total").increment(1);
                    tracing::warn!(error = %e, items = n, "refreshing embeddings failed");
                }
                // Counted whether or not it succeeded: this counter is "the worker got to these",
                // which is what a test waits on and what a stalled worker must not fake.
                let total = processed.fetch_add(n, Ordering::SeqCst) + n;
                let _ = progress_tx.send(total);
            }
        });
        me
    }

    pub fn embedder(&self) -> &dyn Embedder {
        self.embedder.as_ref()
    }

    /// The embedder as a handle that outlives this borrow. `spawn_blocking` needs an owned value,
    /// and a forward pass must not hold a reference to the store across a task boundary.
    pub fn embedder_arc(&self) -> Arc<dyn Embedder> {
        self.embedder.clone()
    }

    /// Asks for `item_id` to be embedded soon. Never blocks and never fails the write that called
    /// it: a full queue drops the id, and the backfill is what picks it up.
    ///
    /// There are exactly TWO callers, and the next person to read this will look for four:
    ///
    /// | Item write | What it does here |
    /// |---|---|
    /// | `items::handlers::create_item` | `enqueue(item.id)` |
    /// | `items::handlers::update_item` | `enqueue(item.id)` |
    /// | `items::trash::delete_item` | *nothing* — the text did not change, and the `deleted_at is null` join is what keeps a trashed item out of an answer |
    /// | `items::trash::restore_item` | *nothing* — same reason, which is what makes a restore instant |
    /// | `items::trash::purge_*` | *nothing* — `item_embeddings.item_id` is `on delete cascade` |
    ///
    /// The one bulk item write, `POST /inventories/import`, does not enqueue: it writes up to a
    /// plan's item limit in one transaction, far past [`QUEUE`], and calls
    /// [`Embeddings::spawn_catch_up`] after its commit instead.
    pub fn enqueue(&self, item_id: Uuid) {
        match self.tx.try_send(item_id) {
            Ok(()) => {
                self.enqueued.fetch_add(1, Ordering::SeqCst);
            }
            Err(_) => metrics::counter!("taldro_embedding_dropped_total").increment(1),
        }
    }

    /// Embeds the named items and writes their rows. Skips any whose text already hashes to what
    /// its row holds, which is what makes moving an item, photographing it or restoring it free.
    pub async fn refresh(&self, item_ids: &[Uuid]) -> anyhow::Result<usize> {
        if item_ids.is_empty() {
            return Ok(0);
        }
        // `items_view` and not `items`: the view is where an item's tags are aggregated, and the
        // tags are part of what an item IS for the purpose of being found. There is no `tags`
        // column on `items` -- they live in `item_tags` -- so reading the table would embed an
        // item without the words a person is most likely to search it by.
        let rows = sqlx::query!(
            r#"select i.id as "id!", i.inventory_id as "inventory_id!", i.name as "name!",
                      i.description as "description!",
                      i.properties as "properties!: SqlJson<BTreeMap<String, String>>",
                      i.tags as "tags!", e.text_hash as "text_hash?", e.model as "model?"
                 from items_view i
                 left join item_embeddings e on e.item_id = i.id
                where i.id = any($1)"#,
            item_ids
        )
        .fetch_all(&self.pool)
        .await?;

        let model = self.embedder.model().to_owned();
        let mut pending = Vec::new();
        for r in rows {
            let text = passage_text(&r.name, &r.description, &r.tags, &r.properties.0);
            let hash = text_hash(&text);
            let fresh = r.model.as_deref() == Some(model.as_str())
                && r.text_hash.as_deref() == Some(hash.as_slice());
            if !fresh {
                pending.push((r.id, r.inventory_id, text, hash));
            }
        }
        if pending.is_empty() {
            return Ok(0);
        }
        let texts: Vec<String> = pending.iter().map(|p| p.2.clone()).collect();
        let embedder = self.embedder.clone();
        // A forward pass is CPU-bound, exactly as an image decode is, and blocking the runtime on
        // one would stall every other request on this replica.
        let vectors =
            tokio::task::spawn_blocking(move || embedder.embed_passages(&texts)).await??;

        let mut tx = self.pool.begin().await?;
        for ((item_id, inventory_id, _, hash), vector) in pending.iter().zip(vectors) {
            sqlx::query!(
                "insert into item_embeddings (item_id, inventory_id, text_vec, model, text_hash, updated_at)
                 values ($1, $2, $3::text::vector, $4, $5, now())
                 on conflict (item_id) do update
                    set inventory_id = excluded.inventory_id,
                        text_vec     = excluded.text_vec,
                        model        = excluded.model,
                        text_hash    = excluded.text_hash,
                        updated_at   = now()",
                item_id,
                inventory_id,
                vector_literal(&vector),
                model.as_str(),
                hash.as_slice(),
            )
            .execute(&mut *tx)
            .await?;
        }
        tx.commit().await?;
        metrics::counter!("taldro_embeddings_written_total").increment(pending.len() as u64);
        Ok(pending.len())
    }

    /// Everything that has no row, or a row from another model, in batches, until nothing is
    /// left. Resumable because the state is the table: there is no cursor to lose, and a process
    /// that dies halfway leaves the rows it wrote and is re-run from where the table now is.
    ///
    /// Under `pg_try_advisory_lock`, not `pg_advisory_lock`: two replicas booting together should
    /// give the work to one of them, not queue the second behind a job that will be finished by
    /// the time it starts. This is the BOOT backfill; a write that has just made rows the queue
    /// never saw wants [`Embeddings::catch_up`] instead.
    pub async fn backfill(self: Arc<Self>) -> anyhow::Result<u64> {
        self.walk(false).await
    }

    /// The backfill, for a write that has just committed items the queue was never told about --
    /// an import, which writes up to the plan's item limit in one transaction and would overflow
    /// [`QUEUE`] if it enqueued them one by one.
    ///
    /// It WAITS for the lock rather than trying it. A backfill already running when the import
    /// commits may have run its last, empty `select` a moment before the import's rows became
    /// visible; with a try-lock this call would give up to that run, the run would finish without
    /// them, and the imported items would stay invisible to every meaning search until the next
    /// boot. Waiting costs one pooled connection for as long as the other run takes, once per
    /// import, and imports are one at a time per process (`import::Slots`).
    pub async fn catch_up(self: Arc<Self>) -> anyhow::Result<u64> {
        self.walk(true).await
    }

    /// Starts [`Embeddings::catch_up`] off the request path, keeping its handle so a test can wait
    /// for it ([`Embeddings::settle_catch_ups`]). A failure is logged and counted: the rows it did
    /// not write are found by the next catch-up or the next boot, because the state is the table.
    pub fn spawn_catch_up(self: &Arc<Self>) {
        let me = self.clone();
        self.catch_ups.spawn(async move {
            if let Err(e) = me.catch_up().await {
                metrics::counter!("taldro_embedding_failures_total").increment(1);
                tracing::error!(error = %e, "the embedding catch-up failed");
            }
        });
    }

    /// Waits for every catch-up started so far. For tests, and for nothing else.
    pub async fn settle_catch_ups(&self) {
        self.catch_ups.join().await;
    }

    async fn walk(self: Arc<Self>, wait: bool) -> anyhow::Result<u64> {
        let mut conn = self.pool.acquire().await?;
        // The lock is a SESSION lock on a pooled connection. Returned to the pool after an error
        // between the lock and the unlock below, the connection would go on holding it, and every
        // later catch-up would wait on it forever. Closing the connection instead ends the session,
        // which is the one release that cannot be skipped.
        conn.close_on_drop();
        let locked: bool = if wait {
            sqlx::query_scalar!(
                r#"select true as "locked!" from (select pg_advisory_lock($1, $2)) l"#,
                crate::ai::ledger::ADVISORY_CLASS,
                BACKFILL_LOCK
            )
            .fetch_one(&mut *conn)
            .await?;
            true
        } else {
            sqlx::query_scalar!(
                r#"select pg_try_advisory_lock($1, $2) as "locked!""#,
                crate::ai::ledger::ADVISORY_CLASS,
                BACKFILL_LOCK
            )
            .fetch_one(&mut *conn)
            .await?
        };
        if !locked {
            tracing::info!("another replica is backfilling embeddings");
            return Ok(0);
        }
        let mut total = 0u64;
        loop {
            let ids: Vec<Uuid> = sqlx::query_scalar!(
                r#"select i.id as "id!" from items i
                     left join item_embeddings e on e.item_id = i.id
                    where e.item_id is null or e.model is distinct from $1
                    order by i.id
                    limit $2"#,
                self.embedder.model(),
                BACKFILL_BATCH
            )
            .fetch_all(&self.pool)
            .await?;
            if ids.is_empty() {
                break;
            }
            let written = self.refresh(&ids).await?;
            total += written as u64;
            if written == 0 {
                // Every candidate was already fresh, which can only mean another writer got there
                // first. Stopping is right: looping would be a spin.
                break;
            }
            tracing::info!(total, "embedding backfill progress");
            tokio::time::sleep(BACKFILL_PAUSE).await;
        }
        // `fetch_one`, not `execute`: `select pg_advisory_unlock(...)` is a SELECT and returns the
        // boolean it decided. The value is not read -- the lock is released either way, and a false
        // here would mean this session never held it, which the `if !locked` above already ruled out.
        sqlx::query_scalar!(
            r#"select pg_advisory_unlock($1, $2) as "unlocked!""#,
            crate::ai::ledger::ADVISORY_CLASS,
            BACKFILL_LOCK
        )
        .fetch_one(&mut *conn)
        .await?;
        tracing::info!(total, "embedding backfill finished");
        Ok(total)
    }

    /// How many ids the queue has accepted. With [`Embeddings::processed`] it is what makes a test
    /// wait for exactly the writes it made, rather than for a guessed number of milliseconds.
    pub fn enqueued(&self) -> u64 {
        self.enqueued.load(Ordering::SeqCst)
    }

    pub fn processed(&self) -> u64 {
        self.processed.load(Ordering::SeqCst)
    }

    /// Waits until the worker has taken at least `processed` ids off the queue. For tests, and
    /// for nothing else: production never needs to know.
    pub async fn wait_for(&self, processed: u64) {
        let mut rx = self.progress.clone();
        while self.processed() < processed {
            if rx.changed().await.is_err() {
                return;
            }
        }
    }
}
