#!/usr/bin/env python3
"""An OpenAI-compatible host that always answers the same draft.

The fuzz stack and the Android e2e stack drive the API, and the API needs something at the other
end of TALDRO_AI_ENDPOINT. This is that something: forty lines with no dependencies beyond the
standard library, so the service image is a pinned python:3.13-alpine with this file mounted and
nothing to build, and the healthcheck is python itself rather than a curl that may not be there.

Not used by the Rust tests: those drive `ai::fake::FakeProvider` in process, and the two real HTTP
clients are proved against servers `api/tests/fake_provider.rs` starts itself.

POST /v1/chat/completions -> the canned draft, with token counts that are not round numbers so a
cost assertion cannot pass by accident.
POST /v1/chat/completions?fail=1 -> 500, for driving the 502 path from an e2e flow.
GET /healthz -> ok.
"""

import json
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
USAGE = {"prompt_tokens": 1234, "completion_tokens": 87, "total_tokens": 1321}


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
        self.rfile.read(length)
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
                        "message": {"role": "assistant", "content": json.dumps(DRAFT)},
                    }
                ],
                "usage": USAGE,
            },
        )

    def log_message(self, fmt, *args):
        print("fake-ai %s" % (fmt % args), flush=True)


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", 8080), Handler).serve_forever()
