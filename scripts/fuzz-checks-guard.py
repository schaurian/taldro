"""Fail when a per-operation check holdout in scripts/schemathesis.toml would be inert.

Run by scripts/fuzz.sh before the fuzz run, through the same pinned Schemathesis:

    uvx --from schemathesis==X python scripts/fuzz-checks-guard.py CONFIG OPENAPI [CHECK FLAGS...]

CHECK FLAGS are the `--checks` / `--exclude-checks` / `--max-response-time` flags fuzz.sh passes
to `schemathesis run` (fuzz.sh keeps them in one array and hands the same array to both). They
are applied to the config exactly as the CLI applies them, and then, for every `[[operations]]`
stanza that sets `checks.<name>.enabled = false`, the effective check config of that operation
must have the check off in every phase.

Why this exists: `--checks all` on the command line marks every check as explicitly enabled, and
Schemathesis lets an explicit command-line choice win over a per-operation `enabled = false` in the
config file (the file's value is not "explicit"). The `print_item` holdout sat inert that way and
`ensure_resource_availability` failed main's api-fuzz on a documented 404 `printer` (run
50723766725). A Schemathesis upgrade that changes the merge would make it inert the same way.

As a control, a check held out for one operation must still be on for some other operation, so a
guard that passes because the check is off everywhere is caught too.
"""

import sys
import tomllib

import schemathesis
from schemathesis.config import SchemathesisConfig

PHASES = ("examples", "coverage", "fuzzing", "stateful")


def parse_flags(argv: list[str]) -> tuple[list[str] | None, list[str] | None, float | None]:
    included: list[str] | None = None
    excluded: list[str] | None = None
    max_response_time: float | None = None
    it = iter(argv)
    for flag in it:
        name, _, value = flag.partition("=")
        if not value:
            value = next(it)
        names = [n for n in value.split(",") if n]
        if name == "--max-response-time":
            max_response_time = float(value)
        elif name in ("--checks", "-c"):
            included = (included or []) + names
        elif name == "--exclude-checks":
            excluded = (excluded or []) + names
        else:
            sys.exit(f"fuzz-checks-guard: unexpected flag {flag!r}; pass only the check flags")
    return included, excluded, max_response_time


def main() -> int:
    config_path, openapi_path, *flags = sys.argv[1:]
    included, excluded, max_response_time = parse_flags(flags)

    config = SchemathesisConfig.from_path(config_path)
    config.projects.override.checks.update(
        included_check_names=included,
        excluded_check_names=excluded,
        max_response_time=max_response_time,
    )
    schema = schemathesis.openapi.from_path(openapi_path, config=config)

    with open(config_path, "rb") as f:
        stanzas = tomllib.load(f).get("operations", [])

    holdouts = [
        (stanza["include-operation-id"], check)
        for stanza in stanzas
        if "include-operation-id" in stanza
        for check, settings in stanza.get("checks", {}).items()
        if isinstance(settings, dict) and settings.get("enabled") is False
    ]
    if not holdouts:
        print("fuzz-checks-guard: no per-operation check holdouts to verify")
        return 0

    all_ops = [r.ok() for r in schema.get_all_operations()]

    def enabled(operation, phase: str, check: str) -> bool:
        checks = schema.config.checks_config_for(operation=operation, phase=phase)
        return checks.get_by_name(name=check).enabled

    failures = []
    for op_id, check in holdouts:
        operation = schema.find_operation_by_id(op_id)
        for phase in PHASES:
            if enabled(operation, phase, check):
                failures.append(f"{op_id}: `{check}` is still enabled in the {phase} phase")
        others_on = any(
            enabled(other, "stateful", check)
            for other in all_ops
            if other.definition.raw.get("operationId") != op_id
        )
        if not others_on:
            failures.append(f"`{check}` is off for every operation, not only {op_id}")

    for failure in failures:
        print(f"fuzz-checks-guard: {failure}", file=sys.stderr)
    if failures:
        print(
            "fuzz-checks-guard: a holdout in scripts/schemathesis.toml is inert; "
            "a check named with --checks on the command line overrides it",
            file=sys.stderr,
        )
        return 1
    print(f"fuzz-checks-guard: {len(holdouts)} check holdout(s) in effect in every phase")
    return 0


if __name__ == "__main__":
    sys.exit(main())
