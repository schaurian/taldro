//! Pairing (spec *Setup and pairing*, *Security and limits*; label printers plan, task 9).

use crate::common;

use common::printing::*;
use common::*;
use http::StatusCode;
use serde_json::json;
use sqlx::PgPool;
use taldro::config::Config;

const ALPHABET: &str = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

fn pair_body(code: &str) -> serde_json::Value {
    json!({ "code": code, "agent_name": "pi", "version": "0.18.0" })
}

#[sqlx::test]
async fn an_owner_gets_an_eight_character_code_for_ten_minutes(pool: PgPool) {
    let mut config = Config::for_tests();
    config.public_api_url = Some("https://api.example.com".to_owned());
    let app = App::with_config(pool.clone(), config);
    let owner = bootstrap(&app).await;
    let res = app
        .post(
            &format!("/inventories/{}/printers/pairings", owner.inventory_id),
            &owner.token,
            json!({}),
        )
        .await
        .expect(StatusCode::CREATED)
        .json();
    let code = res["code"].as_str().unwrap();
    assert_eq!(code.len(), 8);
    assert!(code.chars().all(|c| ALPHABET.contains(c)), "{code}");
    assert_eq!(res["api_url"], "https://api.example.com");
    let expires = time::OffsetDateTime::parse(
        res["expires_at"].as_str().unwrap(),
        &time::format_description::well_known::Rfc3339,
    )
    .unwrap();
    let left = expires - time::OffsetDateTime::now_utc();
    assert!(
        left > time::Duration::minutes(9) && left <= time::Duration::minutes(10),
        "{left}"
    );
}

/// Mutation (MP3, must-run): drop `and used_at is null` from `pairing::claim` -> the second pair
/// with the same code gets a second credential (201) and the `BAD_REQUEST` assertion fails. The
/// claim is the only statement that reads `used_at`.
#[sqlx::test]
async fn a_pairing_code_pairs_once(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    let first = app
        .post_anon("/agent/pair", pair_body(&code))
        .await
        .expect(StatusCode::CREATED)
        .json();
    let credential = first["credential"].as_str().unwrap();
    assert!(
        credential.starts_with("tpa_") && credential.len() == 47,
        "{credential}"
    );
    assert_eq!(first["inventory_name"], "Home");
    let again = app.post_anon("/agent/pair", pair_body(&code)).await;
    assert_eq!(again.status, StatusCode::BAD_REQUEST, "{}", again.text());
    assert_eq!(
        again.json()["error"]["details"]["reason"],
        "pairing_invalid"
    );
    let stored: Vec<u8> = sqlx::query_scalar("select credential_hash from print_agents")
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_ne!(
        stored,
        credential.as_bytes(),
        "the credential is stored hashed"
    );
}

/// Mutation (MP7): drop `and expires_at > now()` from `pairing::claim` -> the expired code pairs.
#[sqlx::test]
async fn an_expired_or_wrong_code_is_the_same_400(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    sqlx::query("update print_pairings set expires_at = now() - interval '1 second'")
        .execute(&pool)
        .await
        .unwrap();
    let expired = app.post_anon("/agent/pair", pair_body(&code)).await;
    let wrong = app.post_anon("/agent/pair", pair_body("ZZZZZZZZ")).await;
    for res in [&expired, &wrong] {
        assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());
        assert_eq!(res.json()["error"]["details"]["reason"], "pairing_invalid");
    }
    assert_eq!(
        expired.json()["error"]["message"],
        wrong.json()["error"]["message"]
    );
}

#[sqlx::test]
async fn a_code_is_read_without_case_spaces_or_dashes(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    let typed = format!("{}-{} ", code[..4].to_lowercase(), &code[4..]);
    app.post_anon("/agent/pair", pair_body(&typed))
        .await
        .expect(StatusCode::CREATED);
}

/// Mutation (MP4, must-run): `state.pairing_limiter.refund(&ip.0);` right after the `hit` -> every
/// attempt is given back, the sixth wrong code is another 400, and the `TOO_MANY_REQUESTS`
/// assertion fails. The limiter is the only thing between a guesser and the code space.
#[sqlx::test]
async fn the_sixth_wrong_code_from_one_address_is_429(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let code = pairing_code(&app, &owner, owner.inventory_id).await;
    for _ in 0..4 {
        let res = app
            .post_anon_from("198.51.100.7", "/agent/pair", pair_body("ZZZZZZZZ"))
            .await;
        assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());
    }
    // A right code does not count against the address.
    app.post_anon_from("198.51.100.7", "/agent/pair", pair_body(&code))
        .await
        .expect(StatusCode::CREATED);
    let fifth = app
        .post_anon_from("198.51.100.7", "/agent/pair", pair_body("ZZZZZZZZ"))
        .await;
    assert_eq!(fifth.status, StatusCode::BAD_REQUEST, "{}", fifth.text());
    let sixth = app
        .post_anon_from("198.51.100.7", "/agent/pair", pair_body("ZZZZZZZZ"))
        .await;
    assert_eq!(
        sixth.status,
        StatusCode::TOO_MANY_REQUESTS,
        "{}",
        sixth.text()
    );
    let elsewhere = app
        .post_anon_from("198.51.100.8", "/agent/pair", pair_body("ZZZZZZZZ"))
        .await;
    assert_eq!(
        elsewhere.status,
        StatusCode::BAD_REQUEST,
        "another address has its own five"
    );
}

/// One IPv6 subscriber holds a whole /64 and can take a new address for every guess; the limit
/// counts the /64.
///
/// Mutation (L5b): `hit(&ip.network_key())` -> `hit(&ip.0)` in `pair_agent` -> each address has
/// its own five and the `TOO_MANY_REQUESTS` assertion gets a 400.
#[sqlx::test]
async fn an_ipv6_64_shares_one_allowance(pool: PgPool) {
    let app = App::new(pool.clone());
    bootstrap(&app).await;
    for n in 1..=5 {
        let res = app
            .post_anon_from(
                &format!("2001:db8:7:9::{n}"),
                "/agent/pair",
                pair_body("ZZZZZZZZ"),
            )
            .await;
        assert_eq!(res.status, StatusCode::BAD_REQUEST, "{}", res.text());
    }
    let sixth = app
        .post_anon_from("2001:db8:7:9:abcd::6", "/agent/pair", pair_body("ZZZZZZZZ"))
        .await;
    assert_eq!(
        sixth.status,
        StatusCode::TOO_MANY_REQUESTS,
        "{}",
        sixth.text()
    );
    let next_block = app
        .post_anon_from("2001:db8:7:a::1", "/agent/pair", pair_body("ZZZZZZZZ"))
        .await;
    assert_eq!(
        next_block.status,
        StatusCode::BAD_REQUEST,
        "another /64 has its own five"
    );
}

#[sqlx::test]
async fn a_paired_agent_reaches_the_agent_routes_and_nothing_else(pool: PgPool) {
    let app = App::new(pool.clone());
    let owner = bootstrap(&app).await;
    let (_, credential) = pair(&app, &owner, owner.inventory_id, "pi").await;
    next(&app, &credential, 0)
        .await
        .expect(StatusCode::NO_CONTENT);
    let user_route = app
        .get(
            &format!("/inventories/{}/printers", owner.inventory_id),
            &credential,
        )
        .await;
    assert_eq!(
        user_route.status,
        StatusCode::UNAUTHORIZED,
        "{}",
        user_route.text()
    );
    let items = app
        .get(
            &format!("/inventories/{}/items", owner.inventory_id),
            &credential,
        )
        .await;
    assert_eq!(
        items.status,
        StatusCode::UNAUTHORIZED,
        "an agent reads no item"
    );
    let user_on_agent = next(&app, &owner.token, 0).await;
    assert_eq!(
        user_on_agent.status,
        StatusCode::UNAUTHORIZED,
        "a user's token is never an agent's"
    );
}

/// The document says `code` has `minLength: 1`, so an empty one is a malformed request: 422,
/// answered before the limiter, never a wrong code and never one of the address's five.
/// Mutation: the code check back to `> 32` only -> the empty code reaches the limiter and is a
/// 400 `pairing_invalid`, and the first assertion fails.
#[sqlx::test]
async fn an_empty_code_is_a_422_and_spends_no_attempt(pool: PgPool) {
    let app = App::new(pool.clone());
    for _ in 0..6 {
        let res = app
            .post_anon_from("198.51.100.9", "/agent/pair", pair_body(""))
            .await;
        assert_eq!(
            res.status,
            StatusCode::UNPROCESSABLE_ENTITY,
            "{}",
            res.text()
        );
        assert_eq!(res.json()["error"]["code"], "validation_failed");
    }
    let wrong = app
        .post_anon_from("198.51.100.9", "/agent/pair", pair_body("ZZZZZZZZ"))
        .await;
    assert_eq!(wrong.status, StatusCode::BAD_REQUEST, "{}", wrong.text());
}
