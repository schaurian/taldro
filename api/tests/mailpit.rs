//! The SMTP sink the mail tests read from. No database: this is the precondition of every test
//! that reads a mail back, checked on its own so a missing sink fails here with its own name.

use crate::common;

use taldro::config::{MailConfig, SmtpTls};
use taldro::mail::smtp::SmtpMailer;
use taldro::mail::{Mail, Mailer};
use uuid::Uuid;

#[tokio::test]
async fn mailpit_answers_its_http_api() {
    let listing = common::mailpit::get_json("/api/v1/messages?limit=1").await;
    assert!(
        listing["total"].is_number(),
        "not Mailpit's message listing: {listing}"
    );
}

/// The one test that speaks SMTP: the real transport, TLS off, against Mailpit. What it proves is
/// the part the sink cannot: the sender, the subject, that the body is text and only text.
/// Mutation: drop `ContentType::TEXT_PLAIN` -> lettre sends the body as-is without the header and
/// Mailpit's `Text` is empty; put a name-less From in -> the `From.Name` assertion fails.
#[tokio::test]
async fn the_smtp_mailer_delivers_a_text_mail_to_mailpit() {
    let (host, port) = common::mailpit::smtp();
    let config = MailConfig {
        smtp_host: host,
        smtp_port: port,
        smtp_tls: SmtpTls::None,
        ..MailConfig::for_tests()
    };
    let mailer = SmtpMailer::new(&config).expect("a transport");
    let to = format!("{}@mailpit.test", Uuid::now_v7());
    mailer
        .send(Mail {
            to: to.clone(),
            subject: "[taldro] hello".to_owned(),
            body: "line one\nhttps://ui.test/verify?token=abc\n".to_owned(),
        })
        .await
        .expect("sent");
    let msg = common::mailpit::wait_for_mail_to(&to).await;
    assert_eq!(msg["Subject"], "[taldro] hello");
    assert_eq!(msg["From"]["Name"], "taldro");
    assert_eq!(msg["From"]["Address"], "noreply@taldro.test");
    assert_eq!(msg["To"][0]["Address"], to);
    assert!(
        msg["Text"]
            .as_str()
            .unwrap()
            .contains("https://ui.test/verify?token=abc"),
        "{msg}"
    );
    assert_eq!(msg["HTML"], "", "text/plain only");
}
