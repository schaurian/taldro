//! The real mailer: lettre over SMTP, one connection per send.

use anyhow::Context;
use lettre::message::Mailbox;
use lettre::message::header::ContentType;
use lettre::transport::smtp::authentication::Credentials;
use lettre::transport::smtp::client::{Tls, TlsParameters};
use lettre::{AsyncSmtpTransport, AsyncTransport, Message, Tokio1Executor};

use crate::config::{MailConfig, SmtpTls};
use crate::mail::{Mail, MailError, Mailer, SEND_TIMEOUT, SendFuture};

pub struct SmtpMailer {
    transport: AsyncSmtpTransport<Tokio1Executor>,
    from: Mailbox,
}

impl SmtpMailer {
    /// Builds the transport; nothing is dialled until the first send. The `From` was already
    /// parsed once by the configuration, so a failure here is a bug rather than a typo.
    pub fn new(config: &MailConfig) -> anyhow::Result<SmtpMailer> {
        let from: Mailbox = config.from.parse().context("TALDRO_SMTP_FROM")?;
        let tls = match config.smtp_tls {
            SmtpTls::StartTls => Tls::Required(TlsParameters::new(config.smtp_host.clone())?),
            SmtpTls::Tls => Tls::Wrapper(TlsParameters::new(config.smtp_host.clone())?),
            SmtpTls::None => Tls::None,
        };
        // `builder_dangerous` is lettre's name for "I will say what TLS to use myself", which is
        // what the three-way `TALDRO_SMTP_TLS` needs; the `_dangerous` is about `Tls::None`.
        let mut builder =
            AsyncSmtpTransport::<Tokio1Executor>::builder_dangerous(&config.smtp_host)
                .port(config.smtp_port)
                .tls(tls)
                .timeout(Some(SEND_TIMEOUT));
        if let Some((user, password)) = &config.smtp_credentials {
            builder = builder.credentials(Credentials::new(user.clone(), password.clone()));
        }
        Ok(SmtpMailer {
            transport: builder.build(),
            from,
        })
    }
}

impl Mailer for SmtpMailer {
    fn send<'a>(&'a self, mail: Mail) -> SendFuture<'a> {
        Box::pin(async move {
            let to: Mailbox = mail
                .to
                .parse()
                .map_err(|e| MailError::Smtp(format!("recipient: {e}")))?;
            let message = Message::builder()
                .from(self.from.clone())
                .to(to)
                .subject(mail.subject)
                .header(ContentType::TEXT_PLAIN)
                .body(mail.body)
                .map_err(|e| MailError::Smtp(format!("building the message: {e}")))?;
            self.transport
                .send(message)
                .await
                .map(drop)
                .map_err(|e| MailError::Smtp(e.to_string()))
        })
    }
}
