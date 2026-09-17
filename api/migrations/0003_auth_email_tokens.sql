-- Email verification, password reset, email change and API tokens
-- (docs/superpowers/specs/2026-09-16-auth-email-tokens-design.md, "Data model").
--
-- Additive only, like 0002: production's database is never rolled back.

alter table users add column email_verified_at timestamptz;
update users set email_verified_at = now();            -- existing accounts are trusted

create table mail_tokens (
  id            uuid primary key,
  user_id       uuid not null references users(id) on delete cascade,
  kind          text not null check (kind in ('verify','reset','email_change')),
  token_hash    bytea not null unique,
  new_email     text,                                   -- email_change only
  created_at    timestamptz not null default now(),
  expires_at    timestamptz not null,
  used_at       timestamptz
);
create index on mail_tokens (user_id, kind, created_at desc);

alter table api_tokens
  add column kind text not null default 'session' check (kind in ('session','api')),
  add column expires_at timestamptz,
  add column read_only boolean not null default false;

-- Beyond the design's text, and needed by its rule that API token names are unique per user: an
-- insert with `on conflict do nothing` against this index is the one way two concurrent creates
-- of the same name cannot both succeed. Session tokens are outside it on purpose -- a phone that
-- logs in twice names both sessions "phone", and always has.
create unique index api_tokens_api_name_idx on api_tokens (user_id, name) where kind = 'api';
