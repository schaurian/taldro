//! An item's maintenance tasks: "every 6 months: replace the filter", and **Done**.

use axum::Json;
use axum::extract::State;
use http::StatusCode;
use serde::{Deserialize, Serialize};
use sqlx::PgExecutor;
use time::{Date, OffsetDateTime};
use uuid::Uuid;

use crate::AppState;
use crate::error::{AppError, AppJson, AppPath, AppResult, ErrorBody};
use crate::inventories::extract::{Editor, Member, Viewer};
use crate::items::model::Patch;
use crate::reminders::due::{EVERY_MAX, IntervalUnit, advance};
use crate::validate::Validator;

pub const TITLE_MAX: usize = 120;
/// Tasks per item: a guard against a loop, not a product limit.
pub const TASKS_PER_ITEM: i64 = 20;

#[derive(Deserialize)]
pub struct ItemPath {
    pub inv: Uuid,
    pub id: Uuid,
}

#[derive(Deserialize)]
pub struct TaskPath {
    pub inv: Uuid,
    pub id: Uuid,
    pub task: Uuid,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct MaintenanceTask {
    pub id: Uuid,
    pub item_id: Uuid,
    pub title: String,
    /// Every `every` `unit`s.
    pub every: i32,
    pub unit: IntervalUnit,
    /// `YYYY-MM-DD`.
    #[serde(with = "crate::validate::iso_date")]
    #[schema(value_type = String, format = Date)]
    pub next_due: Date,
    /// `YYYY-MM-DD`, or null until the first **Done**.
    #[serde(with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date)]
    pub last_done: Option<Date>,
}

#[derive(Debug, Clone, Serialize, utoipa::ToSchema)]
pub struct MaintenanceList {
    pub tasks: Vec<MaintenanceTask>,
}

#[derive(Debug, Clone, Deserialize, utoipa::ToSchema)]
pub struct MaintenanceWrite {
    /// Trimmed, 1 to 120 characters.
    #[schema(max_length = 120)]
    pub title: String,
    /// 1 to 1000.
    #[schema(minimum = 1, maximum = 1000)]
    pub every: i32,
    pub unit: IntervalUnit,
    /// `YYYY-MM-DD`; defaults to one interval from today (UTC).
    #[serde(default, with = "crate::validate::iso_date::option")]
    #[schema(value_type = Option<String>, format = Date, required = false)]
    pub next_due: Option<Date>,
}

#[derive(Debug, Clone, Default, Deserialize, utoipa::ToSchema)]
pub struct MaintenancePatch {
    #[serde(default)]
    #[schema(value_type = Option<String>, required = false, max_length = 120)]
    pub title: Patch<String>,
    #[serde(default)]
    #[schema(value_type = Option<i32>, required = false, minimum = 1, maximum = 1000)]
    pub every: Patch<i32>,
    #[serde(default)]
    #[schema(value_type = Option<IntervalUnit>, required = false)]
    pub unit: Patch<IntervalUnit>,
    #[serde(default)]
    #[schema(value_type = Option<String>, format = Date, required = false)]
    pub next_due: Patch<IsoDate>,
}

/// A `YYYY-MM-DD` inside a [`Patch`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
#[serde(transparent)]
pub struct IsoDate(#[serde(with = "crate::validate::iso_date")] pub Date);

/// The earliest and latest due date a task takes.
fn date_ok(d: Date) -> bool {
    (1990..=2100).contains(&d.year())
}

fn check_title(v: &mut Validator, title: &str) -> String {
    v.text("title", title, 1, TITLE_MAX)
}

async fn item_live(exec: impl PgExecutor<'_>, inv: Uuid, item: Uuid) -> AppResult<()> {
    sqlx::query_scalar!(
        "select id from items where id = $1 and inventory_id = $2 and deleted_at is null",
        item,
        inv
    )
    .fetch_optional(exec)
    .await?
    .ok_or(AppError::NotFound("item"))?;
    Ok(())
}

struct Row {
    id: Uuid,
    item_id: Uuid,
    title: String,
    every: i32,
    unit: String,
    next_due: Date,
    last_done: Option<Date>,
}

fn unit_of(raw: &str) -> IntervalUnit {
    match raw {
        "day" => IntervalUnit::Day,
        "week" => IntervalUnit::Week,
        "year" => IntervalUnit::Year,
        _ => IntervalUnit::Month,
    }
}

impl From<Row> for MaintenanceTask {
    fn from(r: Row) -> Self {
        MaintenanceTask {
            id: r.id,
            item_id: r.item_id,
            title: r.title,
            every: r.every,
            unit: unit_of(&r.unit),
            next_due: r.next_due,
            last_done: r.last_done,
        }
    }
}

async fn fetch(
    pool: &sqlx::PgPool,
    inv: Uuid,
    item: Uuid,
    task: Uuid,
) -> AppResult<MaintenanceTask> {
    let row = sqlx::query_as!(
        Row,
        "select id, item_id, title, every, unit, next_due, last_done from maintenance_tasks
         where id = $1 and item_id = $2 and inventory_id = $3",
        task,
        item,
        inv
    )
    .fetch_optional(pool)
    .await?
    .ok_or(AppError::NotFound("task"))?;
    Ok(row.into())
}

/// The item's maintenance tasks, soonest due first.
#[utoipa::path(get, path = "/inventories/{inv}/items/{id}/maintenance", tag = "reminders", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)),
    responses((status = 200, description = "The tasks, possibly none", body = MaintenanceList),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory or item", body = ErrorBody)))]
pub async fn list_tasks(
    State(state): State<AppState>,
    m: Member<Viewer>,
    AppPath(p): AppPath<ItemPath>,
) -> AppResult<Json<MaintenanceList>> {
    sqlx::query_scalar!(
        "select id from items where id = $1 and inventory_id = $2",
        p.id,
        m.inventory_id
    )
    .fetch_optional(&state.pool)
    .await?
    .ok_or(AppError::NotFound("item"))?;
    let rows = sqlx::query_as!(
        Row,
        "select id, item_id, title, every, unit, next_due, last_done from maintenance_tasks
         where item_id = $1 and inventory_id = $2 order by next_due, title, id",
        p.id,
        m.inventory_id
    )
    .fetch_all(&state.pool)
    .await?;
    Ok(Json(MaintenanceList {
        tasks: rows.into_iter().map(Into::into).collect(),
    }))
}

/// Add a maintenance task to the item.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/maintenance", tag = "reminders", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path)), request_body = MaintenanceWrite,
    responses((status = 201, description = "Created", body = MaintenanceTask),
              (status = 400, description = "bad_request", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a viewer", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, or the item is gone or in the trash", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn create_task(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<ItemPath>,
    AppJson(w): AppJson<MaintenanceWrite>,
) -> AppResult<(StatusCode, Json<MaintenanceTask>)> {
    let mut v = Validator::new();
    let title = check_title(&mut v, &w.title);
    v.range_i32("every", w.every, 1, EVERY_MAX);
    if let Some(d) = w.next_due
        && !date_ok(d)
    {
        v.fail("next_due", "must be between 1990 and 2100");
    }
    v.finish()?;
    let today = OffsetDateTime::now_utc().date();
    let next_due = w
        .next_due
        .unwrap_or_else(|| advance(today, w.every, w.unit));
    let mut tx = state.pool.begin().await?;
    item_live(&mut *tx, m.inventory_id, p.id).await?;
    let count = sqlx::query_scalar!(
        r#"select count(*) as "n!" from maintenance_tasks where item_id = $1 and inventory_id = $2"#,
        p.id,
        m.inventory_id
    )
    .fetch_one(&mut *tx)
    .await?;
    if count >= TASKS_PER_ITEM {
        let mut v = Validator::new();
        v.fail(
            "title",
            &format!("an item holds at most {TASKS_PER_ITEM} tasks"),
        );
        v.finish()?;
    }
    let id = Uuid::now_v7();
    sqlx::query!(
        "insert into maintenance_tasks (id, inventory_id, item_id, title, every, unit, next_due)
         values ($1, $2, $3, $4, $5, $6, $7)",
        id,
        m.inventory_id,
        p.id,
        title,
        w.every,
        w.unit.as_str(),
        next_due
    )
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok((
        StatusCode::CREATED,
        Json(fetch(&state.pool, m.inventory_id, p.id, id).await?),
    ))
}

/// Change a task. Absent fields stay; `null` is refused (every field is required on the task).
#[utoipa::path(patch, path = "/inventories/{inv}/items/{id}/maintenance/{task}", tag = "reminders", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path), ("task" = Uuid, Path)), request_body = MaintenancePatch,
    responses((status = 200, description = "Changed", body = MaintenanceTask),
              (status = 400, description = "bad_request", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a viewer", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or task", body = ErrorBody),
              (status = 413, description = "payload_too_large", body = ErrorBody),
              (status = 422, description = "validation_failed", body = ErrorBody)))]
pub async fn update_task(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<TaskPath>,
    AppJson(w): AppJson<MaintenancePatch>,
) -> AppResult<Json<MaintenanceTask>> {
    let current = fetch(&state.pool, m.inventory_id, p.id, p.task).await?;
    let mut v = Validator::new();
    let title = match &w.title {
        Patch::Absent => current.title.clone(),
        Patch::Null => {
            v.fail("title", "must not be null");
            String::new()
        }
        Patch::Value(t) => check_title(&mut v, t),
    };
    let every = match w.every {
        Patch::Absent => current.every,
        Patch::Null => {
            v.fail("every", "must not be null");
            1
        }
        Patch::Value(e) => {
            v.range_i32("every", e, 1, EVERY_MAX);
            e
        }
    };
    let unit = match w.unit {
        Patch::Absent => current.unit,
        Patch::Null => {
            v.fail("unit", "must not be null");
            current.unit
        }
        Patch::Value(u) => u,
    };
    let next_due = match w.next_due {
        Patch::Absent => current.next_due,
        Patch::Null => {
            v.fail("next_due", "must not be null");
            current.next_due
        }
        Patch::Value(IsoDate(d)) => {
            if !date_ok(d) {
                v.fail("next_due", "must be between 1990 and 2100");
            }
            d
        }
    };
    v.finish()?;
    sqlx::query!(
        "update maintenance_tasks set title = $1, every = $2, unit = $3, next_due = $4, updated_at = now()
         where id = $5 and item_id = $6 and inventory_id = $7",
        title,
        every,
        unit.as_str(),
        next_due,
        p.task,
        p.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?;
    Ok(Json(
        fetch(&state.pool, m.inventory_id, p.id, p.task).await?,
    ))
}

/// Delete a task.
#[utoipa::path(delete, path = "/inventories/{inv}/items/{id}/maintenance/{task}", tag = "reminders", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path), ("task" = Uuid, Path)),
    responses((status = 204, description = "Deleted"),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a viewer", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or task", body = ErrorBody)))]
pub async fn delete_task(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<TaskPath>,
) -> AppResult<StatusCode> {
    let rows = sqlx::query!(
        "delete from maintenance_tasks where id = $1 and item_id = $2 and inventory_id = $3",
        p.task,
        p.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?
    .rows_affected();
    if rows == 0 {
        return Err(AppError::NotFound("task"));
    }
    Ok(StatusCode::NO_CONTENT)
}

/// Mark a task done today (UTC): `last_done` is today and `next_due` one interval from today.
#[utoipa::path(post, path = "/inventories/{inv}/items/{id}/maintenance/{task}/done", tag = "reminders", security(("bearer" = [])),
    params(("inv" = Uuid, Path), ("id" = Uuid, Path), ("task" = Uuid, Path)),
    responses((status = 200, description = "Done; the next due date moved on", body = MaintenanceTask),
              (status = 400, description = "bad_request: an id is not a UUID", body = ErrorBody),
              (status = 401, description = "unauthorized", body = ErrorBody),
              (status = 403, description = "forbidden: a viewer", body = ErrorBody),
              (status = 404, description = "not_found: no such inventory, item or task", body = ErrorBody)))]
pub async fn done_task(
    State(state): State<AppState>,
    m: Member<Editor>,
    AppPath(p): AppPath<TaskPath>,
) -> AppResult<Json<MaintenanceTask>> {
    let current = fetch(&state.pool, m.inventory_id, p.id, p.task).await?;
    let today = OffsetDateTime::now_utc().date();
    let (last_done, next_due) = mark_done(today, current.every, current.unit);
    sqlx::query!(
        "update maintenance_tasks set last_done = $1, next_due = $2, updated_at = now()
         where id = $3 and item_id = $4 and inventory_id = $5",
        last_done,
        next_due,
        p.task,
        p.id,
        m.inventory_id
    )
    .execute(&state.pool)
    .await?;
    Ok(Json(
        fetch(&state.pool, m.inventory_id, p.id, p.task).await?,
    ))
}

/// Done on `today`: the next one is counted from today, not from the old due date, so a late
/// filter change does not leave the next one already overdue.
pub fn mark_done(today: Date, every: i32, unit: IntervalUnit) -> (Date, Date) {
    (today, advance(today, every, unit))
}

#[cfg(test)]
mod tests {
    use super::*;
    use time::macros::date;

    #[test]
    fn done_counts_from_the_day_it_was_done() {
        assert_eq!(
            mark_done(date!(2026 - 12 - 25), 6, IntervalUnit::Month),
            (date!(2026 - 12 - 25), date!(2027 - 06 - 25))
        );
    }
}
