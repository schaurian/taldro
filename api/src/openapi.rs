use utoipa::openapi::security::{HttpAuthScheme, HttpBuilder, SecurityScheme};
use utoipa::{Modify, OpenApi};

#[derive(OpenApi)]
#[openapi(
    info(title = "taldro", description = "Home inventory with NFC and QR tags"),
    modifiers(&BearerScheme),
    components(schemas(crate::error::ErrorBody, crate::error::FieldError))
)]
pub struct ApiDoc;

struct BearerScheme;

impl Modify for BearerScheme {
    fn modify(&self, openapi: &mut utoipa::openapi::OpenApi) {
        // utoipa defaults this to CARGO_PKG_VERSION, which stays 0.0.0 on purpose; the release
        // version reaches the binary through TALDRO_VERSION instead.
        openapi.info.version = crate::version().to_owned();
        let components = openapi.components.get_or_insert_with(Default::default);
        components.add_security_scheme(
            "bearer",
            SecurityScheme::Http(
                HttpBuilder::new()
                    .scheme(HttpAuthScheme::Bearer)
                    .bearer_format("tal_...")
                    .build(),
            ),
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// The document has to report the same version as the binary serving it. Both sides read
    /// `crate::version()`, so the two agree trivially unless `TALDRO_VERSION` was set when this
    /// test was compiled -- which is how the released image is built:
    /// `TALDRO_VERSION=v9.9.9 cargo test --lib` fails this assertion against a document that
    /// kept utoipa's default (the crate version, pinned at 0.0.0).
    #[test]
    fn document_version_follows_the_binary() {
        assert_eq!(ApiDoc::openapi().info.version, crate::version());
    }
}
