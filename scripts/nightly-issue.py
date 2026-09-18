#!/usr/bin/env python3
"""One open issue per nightly job: opened when it fails, closed when it goes green again.

    scripts/nightly-issue.py failing --title TITLE --body-file FILE
    scripts/nightly-issue.py green   --title TITLE --comment TEXT

`failing` creates the issue when no open one with that exact title exists, and otherwise replaces
the body of the one that does -- so a job that has been failing for a week is one issue with
today's detail in it, not seven. `green` comments on the open issue and closes it, and does
nothing at all when there is none.

Python and urllib rather than the gh CLI: the ARC runner image (ghcr.io/actions/actions-runner)
ships python3 and curl and does not ship gh, and release.yml already depends on that python3.

Needs GITHUB_TOKEN with `issues: write` and GITHUB_REPOSITORY; GITHUB_API_URL is honoured for
GitHub Enterprise and defaults to the public API.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

LABEL = "nightly"


def api(method: str, path: str, body: dict | None = None) -> object:
    base = os.environ.get("GITHUB_API_URL", "https://api.github.com")
    token = os.environ["GITHUB_TOKEN"]
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base + path, data=data, method=method)
    request.add_header("Authorization", f"Bearer {token}")
    request.add_header("Accept", "application/vnd.github+json")
    request.add_header("X-GitHub-Api-Version", "2022-11-28")
    # GitHub serves list endpoints through a cache, and this script reads a list moments after
    # writing to it: two `failing` runs three seconds apart each got a page that predated the issue
    # the first one had just opened, so the second opened a SECOND issue and the `green` after it
    # closed neither (schaurian/taldro#231 and #232, by hand). Both halves of the fix are here
    # because either alone is a guess about which cache answered.
    request.add_header("Cache-Control", "no-cache")
    if data is not None:
        request.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.loads(response.read() or b"null")


def repo() -> str:
    return os.environ["GITHUB_REPOSITORY"]


def find_open(title: str) -> list[dict]:
    """Every open issue with this exact title, oldest first, by listing rather than by search.

    The search API is eventually consistent -- an issue this script created minutes ago may not be
    in the index yet -- and a list endpoint has a cache in front of it, which `api` above defeats.
    A list, not one issue: the caller has to be able to put things right if duplicates ever exist,
    because "ONE open issue per nightly job" is the whole point of this script.
    """
    found, page = [], 1
    while True:
        query = urllib.parse.urlencode(
            {"state": "open", "per_page": 100, "page": page, "_": int(time.time() * 1000)}
        )
        issues = api("GET", f"/repos/{repo()}/issues?{query}")
        if not issues:
            return sorted(found, key=lambda issue: issue["number"])
        for issue in issues:
            # /issues returns pull requests too, and a PR cannot be the nightly's issue.
            if "pull_request" not in issue and issue["title"] == title:
                found.append(issue)
        page += 1


def ensure_label() -> None:
    """Best-effort: the label is created once and 422 means it is already there."""
    try:
        api("POST", f"/repos/{repo()}/labels", {"name": LABEL, "color": "5319e7",
                                                "description": "Filed by a scheduled job"})
    except urllib.error.HTTPError as error:
        if error.code not in (403, 422):
            raise


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("state", choices=["failing", "green"])
    parser.add_argument("--title", required=True)
    parser.add_argument("--body-file")
    parser.add_argument("--comment")
    args = parser.parse_args()

    issues = find_open(args.title)
    if args.state == "failing":
        body = open(args.body_file, encoding="utf-8").read() if args.body_file else ""
        if not issues:
            ensure_label()
            created = api("POST", f"/repos/{repo()}/issues",
                          {"title": args.title, "body": body, "labels": [LABEL]})
            print(f"opened {created['html_url']}")
            return 0
        keeper, duplicates = issues[0], issues[1:]
        api("PATCH", f"/repos/{repo()}/issues/{keeper['number']}", {"body": body})
        print(f"updated {keeper['html_url']}")
        # Belt and braces: if a duplicate ever exists, this is where it goes away rather than
        # accumulating one more every night.
        for issue in duplicates:
            api("POST", f"/repos/{repo()}/issues/{issue['number']}/comments",
                {"body": f"Duplicate of #{keeper['number']}, closed by the nightly job."})
            api("PATCH", f"/repos/{repo()}/issues/{issue['number']}", {"state": "closed"})
            print(f"closed duplicate {issue['html_url']}")
        return 0

    if not issues:
        print(f"nothing open titled {args.title!r}")
        return 0
    for issue in issues:
        if args.comment:
            api("POST", f"/repos/{repo()}/issues/{issue['number']}/comments", {"body": args.comment})
        api("PATCH", f"/repos/{repo()}/issues/{issue['number']}", {"state": "closed"})
        print(f"closed {issue['html_url']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
