#!/usr/bin/env python3
"""Seed a throwaway taldro instance and write the id pools scripts/schemathesis.toml binds.

Why this exists. Twenty-four of the thirty-four operations are `/{inv}`-scoped, and Schemathesis
generates `{inv}`, `{id}`, `{user}`, `{tag}` and `{code}` from the document -- a random UUID names
nothing, so the request was answered 404 before its body, its query string or its headers were
worth anything. Measured on an empty instance, seed 312244671057747190030875534773864009801:
six of the thirty selected operations ever saw a 2xx, and Schemathesis said so itself --
"Missing test data: 24 operations repeatedly returned 404 Not Found".

Stateful testing is the other way to reach those operations, and this document cannot do it: it
declares no `links`, so the run's own statistics report `transitions: {total: 0}` and the stateful
phase has nothing to chain. Adding links means changing `api/openapi.json`, which forces the
committed Kotlin client check -- so the ids come from here instead.

The pools are deliberately separate rather than one pool per parameter name, because half of these
operations consume what they are given. `DELETE /inventories/{inv}` must never see the inventory
the other nineteen `{inv}` operations read; `PATCH .../items/{id}` must not be handed an item
whose tags and image `GET .../lookup/{tag}` and `GET .../items/{id}/image` depend on. Each
consuming operation gets its own pool, sized so that a whole run's worth of positive cases can
spend it without running dry. What is never consumed -- the read inventory, the read items, their
tags, the unlimited invites -- is shared.

Failure is loud: every call asserts its status, and a pool that comes out empty is a hard error.
An empty or missing dictionary file is a Schemathesis config error, so a seeding run that half
worked cannot quietly turn the job back into the 404 wall it was.

Usage: fuzz-seed.py <base-url> <token> <out-dir> <login-email> <login-password>
"""

from __future__ import annotations

import json
import os
import struct
import sys
import zlib
from http.client import HTTPConnection, HTTPSConnection
from urllib.parse import urlsplit

# Pool sizes. A consuming operation gets one success per entry and 404s afterwards, so a pool has
# to outlast the positive cases of one run. Measured on the baseline run: the busiest consuming
# operation, `PATCH /inventories/{inv}/items/{id}`, made 164 requests with a well-formed UUID in
# the path; the median consuming operation made about 50. 48 covers the median outright and leaves
# the busiest one with far more successes than the single 2xx the warning needs, at a seeding cost
# of a few hundred loopback requests.
POOL = 48
# Proposals the seeder asks for. Confirm, cancel and undo share a brake of 30 a minute per user
# (`ai::actions::ACTIONS_PER_MIN`), and the seeder's confirms count against it.
ACTION_POOL = 16
# Members cost an Argon2id hash each (19 MiB, t=2) because a member is a registration, so this
# pool is smaller than the rest. 32 hashes is under two seconds and still 32 removals.
MEMBER_POOL = 32
# Items that are read but never written: `GET .../items/{id}`, its image, and the tags the two
# lookups resolve. Small on purpose -- nothing consumes them.
READ_ITEMS = 6
# Inventories whose trash `DELETE /inventories/{inv}/trash` empties. It answers 204 whether or not
# there was anything to purge, so this only decides how many purges delete real rows.
PURGE_INVENTORIES = 4
PURGE_ITEMS_EACH = 5

PREFIX = "/api/v1"


class Api:
    """One keep-alive connection. A few hundred sequential requests over loopback."""

    def __init__(self, base: str, token: str) -> None:
        parts = urlsplit(base)
        cls = HTTPSConnection if parts.scheme == "https" else HTTPConnection
        self.conn = cls(parts.hostname, parts.port, timeout=30)
        self.token = token

    def call(self, method: str, path: str, body: dict | None = None, *, expect: int) -> dict | None:
        payload = json.dumps(body).encode() if body is not None else None
        headers = {"authorization": f"Bearer {self.token}"}
        if payload is not None:
            headers["content-type"] = "application/json"
        self.conn.request(method, PREFIX + path, payload, headers)
        response = self.conn.getresponse()
        raw = response.read()
        if response.status != expect:
            raise SystemExit(
                f"seed: {method} {path} answered {response.status}, expected {expect}: {raw[:400]!r}"
            )
        return json.loads(raw) if raw else None


def png(side: int = 8) -> str:
    """A minimal opaque PNG, built rather than pasted so it is checkable by reading it.

    `GET /inventories/{inv}/items/{id}/image` is a 404 on an item that has no image, so the read
    items carry one; the API re-encodes a thumbnail from it, which at this size is nothing.
    """
    import base64

    raw = b"".join(b"\x00" + b"\x7f\x7f\x7f" * side for _ in range(side))

    def chunk(kind: bytes, data: bytes) -> bytes:
        return (
            struct.pack(">I", len(data))
            + kind
            + data
            + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
        )

    header = struct.pack(">IIBBBBB", side, side, 8, 2, 0, 0, 0)
    body = (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", header)
        + chunk(b"IDAT", zlib.compress(raw, 9))
        + chunk(b"IEND", b"")
    )
    return base64.b64encode(body).decode()


def write_pool(out_dir: str, name: str, values: list[str]) -> None:
    """Write one libFuzzer-format dictionary: one quoted entry per line."""
    if not values:
        raise SystemExit(f"seed: pool '{name}' is empty; nothing would be fuzzed with it")
    with open(os.path.join(out_dir, f"{name}.txt"), "w", encoding="utf-8") as fd:
        fd.write(f"# generated by scripts/fuzz-seed.py -- {len(values)} entries\n")
        for value in values:
            escaped = value.replace("\\", "\\\\").replace('"', '\\"')
            fd.write(f'"{escaped}"\n')


def main() -> None:
    base, token, out_dir, login_email, login_password = sys.argv[1:6]
    os.makedirs(out_dir, exist_ok=True)
    api = Api(base, token)
    # The owner allows AI first (App Store 5.1.2(i)): every AI route answers 403 ai_consent_required
    # until it has, and the proposals below need a real ask.
    api.call("PUT", "/me/ai-consent", expect=204)

    def inventory(name: str) -> str:
        return api.call("POST", "/inventories", {"name": name}, expect=201)["id"]

    def created(inv: str, name: str, **extra: object) -> dict:
        body = api.call("POST", f"/inventories/{inv}/items", {"name": name, **extra}, expect=201)
        # Every seeding inventory numbers automatically (spec section 9, "Numbers"), so an item
        # without one means numbering broke -- and the lookup pool below would quietly shrink.
        if not body.get("number"):
            raise SystemExit(f"seed: item {name!r} was created without a number: {body!r}")
        return body

    def item(inv: str, name: str, **extra: object) -> str:
        return created(inv, name, **extra)["id"]

    def trash(inv: str, item_id: str) -> str:
        api.call("DELETE", f"/inventories/{inv}/items/{item_id}", expect=204)
        return item_id

    def invite(inv: str) -> dict:
        return api.call("POST", f"/inventories/{inv}/invites", {"role": "viewer"}, expect=201)

    # The inventory the twenty non-consuming `{inv}` operations read, and the only one they see.
    main_inv = inventory("fuzz-main")
    write_pool(out_dir, "inventories", [main_inv])

    # Read-only items: an image apiece so the image endpoint is not a 404, and one tag apiece so
    # both lookups resolve to something. Nothing is bound to write to these. Every item also has a
    # number -- the counter's on the first half, a custom one on the rest -- and the numbers join
    # the lookup pool, because a lookup resolves a number exactly as it resolves a tag.
    image = {"base64": png(), "mime": "image/png"}
    tags = []
    numbers = []
    read_items = []
    for i in range(READ_ITEMS):
        tag = f"FUZZSEEDTAG{i:04X}"
        custom = {"number": f"FUZZSEEDNO-{i}"} if i >= READ_ITEMS // 2 else {}
        body = created(
            main_inv,
            f"fuzz-read-{i}",
            tags=[tag],
            image=image,
            properties={"seeded": "true"},
            **custom,
        )
        read_items.append(body["id"])
        tags.append(tag)
        numbers.append(body["number"])
    write_pool(out_dir, "items", read_items)
    write_pool(out_dir, "tags", tags + numbers)

    # `PATCH .../items/{id}` rewrites tags and can drop the image, so it gets its own items. An
    # update is repeatable, so this pool is not consumed -- it is separated to protect the readers.
    write_pool(out_dir, "items-mutable", [item(main_inv, f"fuzz-patch-{i}") for i in range(POOL)])

    # Consumed once each: trashing is a no-op the second time (the item is no longer live).
    write_pool(out_dir, "items-expendable", [item(main_inv, f"fuzz-delete-{i}") for i in range(POOL)])

    # Restore needs a trashed item and answers 409 `not_trashed` once it is live again; purge needs
    # a trashed item and answers 404 once it is gone. Two pools, because one would race the other.
    write_pool(
        out_dir,
        "items-trashed-restore",
        [trash(main_inv, item(main_inv, f"fuzz-restore-{i}")) for i in range(POOL)],
    )
    write_pool(
        out_dir,
        "items-trashed-purge",
        [trash(main_inv, item(main_inv, f"fuzz-purge-{i}")) for i in range(POOL)],
    )

    # Actions from Ask taldro (#460): a `zzproposezz <name>` question makes the fake propose
    # renaming the item called <name> (scripts/fake-ai/server.py), so each ask is one open proposal
    # on an item of its own. Half are confirmed at once and their changes are what undo consumes;
    # the rest stay open for get, confirm and cancel. The names are one word that no other item
    # contains, so the question's word search puts exactly that item in the prompt.
    proposals = []
    for i in range(ACTION_POOL):
        name = f"Quokka{chr(ord('a') + i)}"
        item(main_inv, name)
        asked = api.call(
            "POST",
            f"/inventories/{main_inv}/ai/ask",
            {"question": f"zzproposezz {name}"},
            expect=200,
        )
        if not asked.get("proposal"):
            raise SystemExit(f"seed: the zzproposezz ask made no proposal: {asked!r}")
        proposals.append(asked["proposal"]["id"])
    changes = []
    for pid in proposals[: ACTION_POOL // 2]:
        done = api.call(
            "POST",
            f"/inventories/{main_inv}/ai/proposals/{pid}/confirm",
            {"picks": [], "skip": []},
            expect=200,
        )
        changes.append(done["change"]["change_id"])
    write_pool(out_dir, "proposals", proposals[ACTION_POOL // 2 :])
    write_pool(out_dir, "changes", changes)

    # `DELETE /inventories/{inv}` takes the whole inventory with it, so it never sees `main_inv`.
    write_pool(
        out_dir,
        "inventories-expendable",
        [inventory(f"fuzz-expendable-{i}") for i in range(POOL)],
    )

    # `DELETE /inventories/{inv}/trash` empties an inventory's trash. Pointing it at `main_inv`
    # would purge the two trashed-item pools out from under restore and purge, so it gets its own
    # inventories, each with trash of its own to delete.
    purge_invs = []
    for i in range(PURGE_INVENTORIES):
        inv = inventory(f"fuzz-purge-all-{i}")
        for j in range(PURGE_ITEMS_EACH):
            trash(inv, item(inv, f"fuzz-purge-all-{i}-{j}"))
        purge_invs.append(inv)
    write_pool(out_dir, "inventories-purge", purge_invs)

    # An invite with no expiry and no use cap: `GET /invites/{code}` previews it forever, and
    # `POST /invites/{code}/accept` is idempotent for a user who is already a member, so the
    # owner's own token can accept it as often as it is drawn. Kept apart from the invites below,
    # which get revoked.
    codes = [invite(main_inv)["code"] for _ in range(3)]
    write_pool(out_dir, "invite-codes", codes)

    # `DELETE .../invites/{id}` consumes one invite per success.
    write_pool(out_dir, "invites-expendable", [invite(main_inv)["id"] for _ in range(POOL)])

    # Registration past the first needs an invite code (spec section 10), which is why every
    # generated registration was a 4xx; one unlimited code turns it into a real create. The same
    # code recruits the members below, so every registration -- seeded or generated -- joins
    # `main_inv` as a viewer.
    recruit = invite(main_inv)["code"]
    write_pool(out_dir, "register-invite", [recruit])

    def register(i: int) -> str:
        body = {
            "email": f"fuzz-member-{i}@example.com",
            "password": "fuzz-password-1",
            "display_name": f"Fuzz Member {i}",
            "invite_code": recruit,
        }
        return api.call("POST", "/auth/register", body, expect=201)["user"]["id"]

    # `PATCH .../members/{user}` only rewrites a role, so one stable member serves every case;
    # `DELETE .../members/{user}` consumes one per success, so it gets the rest.
    write_pool(out_dir, "members", [register(0)])
    write_pool(out_dir, "members-expendable", [register(i) for i in range(1, MEMBER_POOL + 1)])

    # `POST /auth/login` never guessed a real pair, so it only ever exercised the rejection path.
    # These are the credentials scripts/fuzz.sh registered the owner with.
    write_pool(out_dir, "login-email", [login_email])
    write_pool(out_dir, "login-password", [login_password])

    print(
        f"seeded: 1 inventory read by {len(read_items)} items, {POOL} each of mutable, expendable, "
        f"restorable and purgeable items, {POOL} expendable inventories, "
        f"{PURGE_INVENTORIES} purgeable trashes, {len(codes)} live invites, {POOL} revocable "
        f"invites, {MEMBER_POOL + 1} members, {len(proposals) - len(changes)} open proposals, "
        f"{len(changes)} changes"
    )


if __name__ == "__main__":
    main()
