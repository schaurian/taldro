#!/usr/bin/env python3
"""An OpenAI-compatible host that always answers the same draft.

The fuzz stack and the Android e2e stack drive the API, and the API needs something at the other
end of TALDRO_AI_ENDPOINT. This is that something: forty lines with no dependencies beyond the
standard library, so the service image is a pinned python:3.13-alpine with this file mounted and
nothing to build, and the healthcheck is python itself rather than a curl that may not be there.

Not used by the Rust tests: those drive `ai::fake::FakeProvider` in process, and the two real HTTP
clients are proved against servers `api/tests/fake_provider.rs` starts itself.

POST /v1/chat/completions -> the canned draft when the request carries an image, and the canned
ANSWER when it does not: one endpoint serves both, because `ask` and `draft` are the same call with
a different schema and no photograph. Token counts are not round numbers so a cost assertion cannot
pass by accident.
A receipt call (#377) is told apart by its system turn and gets the canned German RECEIPT: two
item lines, a food line and a deposit, and a masked card number inside a name for the scrub.
A question carrying the word `zzproposezz` (#460) is answered with one rename of the item in the
prompt whose name is another word of that question, when the API asked with the actions schema:
that is how scripts/fuzz-seed.py makes proposals for the fuzzer to confirm, cancel and undo. No
other question gets an action, so no other stack sees a proposal.
POST /v1/chat/completions?fail=1 -> 500, for driving the 502 path from an e2e flow.
GET /healthz -> ok.
"""

import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

DRAFT = {
    "name": "Cordless drill",
    "description": "An 18 V cordless drill with a keyless chuck.",
    "properties": {
        "brand": "Bosch",
        "colour": "green",
        "material": "plastic",
        "model": "PSB 1800",
        "size": "18V",
        "weight": "1.2 kg",
    },
    "tags": ["tool", "power", "cordless"],
    "serial": "SN-4711",
    "barcode": "4006381333931",
    "confidence": 0.82,
    "from_image": ["name", "serial", "barcode"],
}
# What an ask gets: a sentence and no cited ids. No ids, deliberately -- this server knows nothing
# about the inventory it is answering for, and every id it could invent would be dropped by
# `ask::normalise_answer` anyway, which is the behaviour worth exercising here.
ANSWER = {
    "answer": "I cannot see anything in this inventory that answers that.",
    "item_ids": [],
}
RECEIPT = {
    "document": "receipt",
    "shop": "Baumarkt Kessler",
    "purchased_on": "30.09.2026",
    "currency": "EUR",
    "total": "164,48",
    "lines": [
        {"name": "Akku-Bohrschrauber", "brand": "Bosch", "model": "PSR 18", "quantity": 1,
         "line_total": "129,00", "kind": "item", "warranty_months": 36},
        {"name": "Zollstock ****4711", "brand": None, "model": None, "quantity": 2,
         "line_total": "19,98", "kind": "item", "warranty_months": None},
        {"name": "Brezel", "brand": None, "model": None, "quantity": 1,
         "line_total": "1,50", "kind": "food", "warranty_months": None},
        {"name": "Pfand", "brand": None, "model": None, "quantity": 1,
         "line_total": "14,00", "kind": "deposit", "warranty_months": None},
    ],
    "more": False,
}
# The first words of `ai::prompt::RECEIPT_SYSTEM`.
RECEIPT_SYSTEM_START = "You read one shop receipt"
USAGE = {"prompt_tokens": 1234, "completion_tokens": 87, "total_tokens": 1321}


def has_image(body):
    """Whether this request carries a photograph, i.e. whether it is a draft and not a question.

    Read off the wire shape rather than the prompt: the API sends the image as an `image_url` part
    beside the text (see `ai::openai::request_body`), and a question sends one text part.
    """
    try:
        payload = json.loads(body or b"{}")
    except ValueError:
        return False
    for message in payload.get("messages") or []:
        content = message.get("content")
        if isinstance(content, list):
            if any(
                isinstance(part, dict) and part.get("type") == "image_url"
                for part in content
            ):
                return True
    return False


def is_receipt(body):
    """Whether this request reads a receipt: its system turn is the receipt prompt."""
    try:
        payload = json.loads(body or b"{}")
    except ValueError:
        return False
    for message in payload.get("messages") or []:
        if message.get("role") != "system":
            continue
        content = message.get("content")
        if isinstance(content, list):
            content = " ".join(
                part.get("text", "") for part in content if isinstance(part, dict)
            )
        if isinstance(content, str) and content.startswith(RECEIPT_SYSTEM_START):
            return True
    return False


PROPOSE_MARKER = "zzproposezz"
ITEM_LINE = re.compile(r"^- ([0-9a-f-]{36}) \| ([^|]*?) \|", re.MULTILINE)


def user_text(payload):
    texts = []
    for message in payload.get("messages") or []:
        if message.get("role") != "user":
            continue
        content = message.get("content")
        if isinstance(content, list):
            content = " ".join(
                part.get("text", "") for part in content if isinstance(part, dict)
            )
        if isinstance(content, str):
            texts.append(content)
    return "\n".join(texts)


def proposal_for(body):
    """The actions answer for a `zzproposezz <name>` question, or None."""
    try:
        payload = json.loads(body or b"{}")
    except ValueError:
        return None
    # The schema travels in the system turn (`json_object` mode): an editor's ask with actions on
    # names the `"actions"` property there, a viewer's does not.
    system = " ".join(
        m.get("content") if isinstance(m.get("content"), str) else json.dumps(m.get("content"))
        for m in payload.get("messages") or []
        if m.get("role") == "system"
    )
    if '"actions"' not in system:
        return None
    text = user_text(payload)
    question = text.split("\n\n", 1)[0].split()
    if PROPOSE_MARKER not in question:
        return None
    found = next(
        (m for m in ITEM_LINE.finditer(text) if m.group(2).strip() in question), None
    )
    if not found:
        return None
    return {
        "answer": "I propose renaming it.",
        "item_ids": [found.group(1)],
        "actions": [
            {
                "op": "rename",
                "item_ids": [found.group(1)],
                "pick_one": False,
                "to_ids": [],
                "value": found.group(2).strip() + " renamed",
            }
        ],
    }


def answer_for(body):
    if is_receipt(body):
        return RECEIPT
    if has_image(body):
        return DRAFT
    return proposal_for(body) or ANSWER


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _send(self, status, payload):
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if urlparse(self.path).path == "/healthz":
            self._send(200, {"status": "ok"})
        else:
            self._send(404, {"error": "no such path"})

    def do_POST(self):
        url = urlparse(self.path)
        # Read the body whatever happens: a request left unread makes the client's connection
        # unusable, which is the same trap api/src/lib.rs::close_on_unread_body exists for.
        length = int(self.headers.get("content-length") or 0)
        body = self.rfile.read(length)
        if url.path != "/v1/chat/completions":
            self._send(404, {"error": "no such path"})
            return
        if parse_qs(url.query).get("fail"):
            self._send(500, {"error": "the fake provider was asked to fail"})
            return
        self._send(
            200,
            {
                "id": "chatcmpl-fake",
                "object": "chat.completion",
                "model": "fake-vision",
                "choices": [
                    {
                        "index": 0,
                        "finish_reason": "stop",
                        "message": {
                            "role": "assistant",
                            "content": json.dumps(answer_for(body)),
                        },
                    }
                ],
                "usage": USAGE,
            },
        )

    def log_message(self, fmt, *args):
        print("fake-ai %s" % (fmt % args), flush=True)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
