#!/usr/bin/env python3
"""Where a nightly mutation job takes up: the commit its last successful scheduled run tested.

    scripts/nightly-base.py WORKFLOW_FILE

Prints the head sha of the newest scheduled run of WORKFLOW_FILE on main that concluded
`success`, and exits non-zero (with the reason on stderr) when there is none or the API fails.

Why not `git log --since="24 hours ago"`: GitHub fires these schedules hours late, and by a
different amount each night (the 21:53 UTC Stryker cron started at 06:12, 09:59 and 11:11 UTC on
2026-12-09/10/11). A fixed wall-clock window measured from a late start leaves a gap behind it
every time the delay grows -- web commits of 2026-12-09 07:17-09:23 UTC fell into one and were
never mutated -- and a failed or cancelled night is never retried. Diffing from the last run that
succeeded closes both: nothing between two good nights is skipped, and a bad night's changes are
still there the next night.

Python and urllib for the reason scripts/nightly-issue.py gives: the runner ships no gh. Needs
GITHUB_TOKEN with `actions: read` and GITHUB_REPOSITORY.
"""

from __future__ import annotations

import json
import os
import sys
import urllib.parse
import urllib.request


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    workflow = sys.argv[1]
    base = os.environ.get("GITHUB_API_URL", "https://api.github.com")
    query = urllib.parse.urlencode(
        {"branch": "main", "event": "schedule", "status": "success", "per_page": 1}
    )
    url = f"{base}/repos/{os.environ['GITHUB_REPOSITORY']}/actions/workflows/{workflow}/runs?{query}"
    request = urllib.request.Request(url)
    request.add_header("Authorization", f"Bearer {os.environ['GITHUB_TOKEN']}")
    request.add_header("Accept", "application/vnd.github+json")
    request.add_header("X-GitHub-Api-Version", "2022-11-28")
    with urllib.request.urlopen(request, timeout=60) as response:
        runs = json.loads(response.read()).get("workflow_runs") or []
    if not runs:
        print(f"no successful scheduled run of {workflow} on main to take up from", file=sys.stderr)
        return 1
    run = runs[0]
    print(f"last successful scheduled run: {run['html_url']} at {run['head_sha']}", file=sys.stderr)
    print(run["head_sha"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
