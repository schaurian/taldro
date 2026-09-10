# Task 7: Seed account on staging

**Files:**
- Create: `.env.e2e.example` (committed; `.gitignore` already negates it since Task 1); `.env.e2e` locally (gitignored)
- Bitwarden item "taldro staging seed owner"

**Interfaces:**
- Consumes: `https://staging.api.taldro.com` answering `/readyz` (Task 6) with an empty database.
- Produces: the seed owner account and its device token, which the app's end-to-end runner uses to create throwaway inventories and invites.

- [ ] **Step 1: Bootstrap**

The first registration on an empty instance needs no invite and creates the owner of `Home`:

```bash
BASE=https://staging.api.taldro.com
SEED_PW=$(openssl rand -base64 30 | tr -d '/+=' | cut -c1-32)
RESP=$(curl -s -w '\n%{http_code}' -X POST "$BASE/api/v1/auth/register" -H 'content-type: application/json' \
  -d "{\"email\":\"seed@taldro.com\",\"password\":\"$SEED_PW\",\"display_name\":\"Seed owner\",\"token_name\":\"e2e runner\"}")
echo "$RESP" | tail -1     # must be 201
SEED_TOKEN=$(echo "$RESP" | head -1 | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')
curl -sf "$BASE/api/v1/me" -H "Authorization: Bearer $SEED_TOKEN"
```

Expected: 201 from register, `/me` returns `seed@taldro.com`. Any other status means the instance is not empty: 422 with `invite_code` in `details` (the API asks for an invite because users exist), 404 `not_found` or 410 `invite_expired` for the same reason with a code supplied. In every such case stop and report; do not create a second account or guess at invites.

- [ ] **Step 2: Store**

Bitwarden, in the AI Access collection of the Lobster organisation, one login item "taldro staging seed owner" with username `seed@taldro.com`, password `SEED_PW`, a custom field `token` holding `SEED_TOKEN`, and the note "staging.api.taldro.com; used by app/e2e/run.sh". Verify with `bw get item "taldro staging seed owner" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d["login"]["username"], [f["name"] for f in d.get("fields", [])])'`.

Local `.env.e2e`:

```
TALDRO_E2E_BASE_URL=https://staging.api.taldro.com
TALDRO_E2E_SEED_TOKEN=<SEED_TOKEN>
```

Committed `.env.e2e.example`:

```
# Copy to .env.e2e. The seed token is in Bitwarden: "taldro staging seed owner".
TALDRO_E2E_BASE_URL=https://staging.api.taldro.com
TALDRO_E2E_SEED_TOKEN=
```

- [ ] **Step 3: Prod**

Prod is bootstrapped by the user with their real account once `api.taldro.com` serves a release; nothing to do here except state it in the report.

- [ ] **Step 4: Commit**

```bash
git add .env.e2e.example
git commit -m "chore: document the staging seed account for end-to-end runs"
```

`git status` must show `.env.e2e` as ignored, not untracked; if it appears, the `.gitignore` from Task 1 is wrong and this task fixes it before committing.
