use axum::extract::{FromRequestParts, MatchedPath};
use axum::http::Method;
use axum::http::request::Parts;
use serde::Deserialize;
use std::marker::PhantomData;
use uuid::Uuid;

use crate::AppState;
use crate::auth::extract::CurrentUser;
use crate::error::{AppError, AppPath};
use crate::inventories::model::Role;

pub trait MinRole: Send + Sync + 'static {
    const MIN: Role;
}

pub struct Viewer;
pub struct Editor;
pub struct Owner;

impl MinRole for Viewer {
    const MIN: Role = Role::Viewer;
}
impl MinRole for Editor {
    const MIN: Role = Role::Editor;
}
impl MinRole for Owner {
    const MIN: Role = Role::Owner;
}

/// Path parameter shared by every inventory-scoped route. Extra path fields are ignored by serde,
/// so this deserialises from `/inventories/{inv}` and `/inventories/{inv}/items/{id}` alike.
#[derive(Deserialize)]
pub struct InvPath {
    pub inv: Uuid,
}

/// An authenticated member of the inventory in the path holding at least role `R`.
/// Non-members are told the inventory does not exist. A write also passes the item limit
/// (`plan::guard::check`), keyed on the route it matched.
pub struct Member<R: MinRole> {
    pub user: CurrentUser,
    pub inventory_id: Uuid,
    pub role: Role,
    _min: PhantomData<R>,
}

impl<R: MinRole> FromRequestParts<AppState> for Member<R> {
    type Rejection = AppError;

    async fn from_request_parts(parts: &mut Parts, state: &AppState) -> Result<Self, AppError> {
        let user = CurrentUser::from_request_parts(parts, state).await?;
        let AppPath(InvPath { inv }) = AppPath::<InvPath>::from_request_parts(parts, state).await?;
        let role = sqlx::query_scalar!(
            r#"select role as "role: Role" from memberships where inventory_id = $1 and user_id = $2"#,
            inv,
            user.id
        )
        .fetch_optional(&state.pool)
        .await?
        .ok_or(AppError::NotFound("inventory"))?;
        if role < R::MIN {
            return Err(AppError::Forbidden);
        }
        // The item limit (plans design, *Item limits*): here, after the role, so every
        // inventory-scoped write passes it and no new route can forget it. A read costs nothing.
        if parts.method != Method::GET && parts.method != Method::HEAD {
            let template = parts
                .extensions
                .get::<MatchedPath>()
                .map(|p| p.as_str().to_owned())
                .unwrap_or_default();
            crate::plan::guard::check(state, &parts.method, &template, inv).await?;
        }
        Ok(Member {
            user,
            inventory_id: inv,
            role,
            _min: PhantomData,
        })
    }
}
