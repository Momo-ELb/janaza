#!/usr/bin/env bash
# Fictitious-names guard: rule 5 of docs/PLAN.md (CLAUDE.md, "Données fictives uniquement"; N5).
#
# Development, tests and staging hold fictitious data only: no real deceased name may reach the repository. This check
# enforces it on every deceased-name literal of the tree (test code, e2e data, seed SQL, fixtures, previews).
#
# RULE  A string literal given to a deceased-name field must
#         - start with the marker "Fictif" followed by a space, or be "Fictif" alone: "Fictif Testeur",
#           `Fictif ${runId}`, 'Fictif ' || 'Un' (the marker is case-sensitive);
#         - or be an anonymous formula, in any case: "un frère de la communauté", "une sœur de la communauté"
#           (add the other languages to ANONYMOUS_FORMULAS below when their human translations arrive);
#         - or be blank (no name).
#       The marker also makes a leak visible: the e2e workflow fails when "Fictif" shows up in the backend logs.
#
# Deceased-name field: an identifier whose name, ignoring case and underscores, ends with "deceaseddisplay" or
# "deceasedname": deceased_display, deceasedDisplay, DECEASED_DISPLAY, expectedDeceasedName, setDeceasedDisplay,
# DeceasedDisplay (a value class). deceasedDisplayConsent or deceased_gender are other fields: not checked.
#
# Forms recognised, in every text file (Kotlin, TypeScript, JSON, YAML, SQL...); X is the literal checked:
#   deceasedDisplay = X       deceasedDisplay: X        "deceasedDisplay": X      val deceasedName: String? = X
#   "deceasedDisplay" to X    .put("deceasedDisplay", X)                          deceasedDisplay(X), DeceasedDisplay.of(X)
#   {\"deceasedDisplay\":\"...\"} (JSON in a string)    deceased_display: plain text (YAML)
#   SET / WHERE deceased_display = X (SQL)              x.deceasedDisplay == X, === X
#   assertThat(x.deceasedDisplay).isEqualTo(X)          jsonPath("$.deceasedDisplay").value(X), { value(X) }
#   jsonPath("$.deceasedDisplay", equalTo(X))
#   expect(x.deceasedDisplay).toBe(X)                   getByTestId('deceasedName').fill(X)
#   x.deceasedDisplay shouldBe X                        assertEquals(X, x.deceasedDisplay)
#   INSERT INTO t (..., deceased_display, ...) VALUES (..., X, ...), (...)   (the value at the column's position)
# Not seen: a name that reaches the field another way (a variable, a bound SQL parameter, a UI label in a browser
# test, CSV). So keep every test name in a constant whose name ends with deceasedName or deceasedDisplay
# (const deceasedName = `Fictif ${runId}`), which is checked. For a validation test, start the literal with the
# marker: "Fictif " + "x".repeat(200). Name the columns of an INSERT.
#
# Scope: the files git tracks or would track (untracked files that are not ignored), except Markdown (prose: docs,
# specs, agents), this script and its fixtures. No line can be exempted: the marker fits every test.
# Violations are reported by file and line, never with their value: a real name must not be copied into CI logs.
#
# Usage:
#   infra/ci/check-fictitious-names.sh               check the repository (exit 1 on a violation)
#   infra/ci/check-fictitious-names.sh PATH...       check these files or directories only
#   infra/ci/check-fictitious-names.sh --self-test   check the checker on infra/ci/fictitious-names-fixtures/: pass/
#                                                    must give no violation, fail/ exactly one on each line that holds
#                                                    the unmarked test name, and none elsewhere
# Requires bash and python3 (standard library only).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

if ! command -v python3 >/dev/null 2>&1; then
    echo "check-fictitious-names: python3 is required." >&2
    exit 2
fi

# -I: isolated mode, no user site-packages nor PYTHON* variables. The program comes from the heredoc below.
exec python3 -I - "$root" "$@" <<'PY'
import bisect
import os
import re
import subprocess
import sys
import unicodedata

MARKER = "Fictif"
ANONYMOUS_FORMULAS = ("un frère de la communauté", "une sœur de la communauté")
SELF = "infra/ci/check-fictitious-names.sh"
FIXTURES = "infra/ci/fictitious-names-fixtures"
# Text of the fail fixtures that marks a line the checker must report.
UNMARKED_TEST_NAME = "Sans Marqueur"
SKIP_DIRS = {".git", "node_modules", "build", ".gradle", ".kotlin", "graphify-out", ".idea", "dist", ".angular",
             ".astro", "playwright-report", "test-results", "worktrees"}
MAX_BYTES = 5_000_000

FIELD_NAME = r"[A-Za-z0-9_]*?deceased_?(?:display|name)"
FIELD = r"(?<![A-Za-z0-9_])" + FIELD_NAME + r"(?![A-Za-z0-9_])"
ASSERTIONS = (r"(?:isEqualTo\w*|isNotEqualTo|contains\w*|startsWith|endsWith|value|of|toBe|toEqual|toStrictEqual"
              r"|toContain|toHaveText|toContainText|toHaveValue|fill|pressSequentially|shouldBe|shouldContain"
              r"|performTextInput|performTextReplacement|assertTextEquals|assertTextContains)")


def literal(p):
    """A string literal; its content is in one of the groups p1 to p5."""
    return (r"(?:\"\"\"(?P<" + p + r"1>(?s:.*?))\"\"\""                    # Kotlin raw string
            r"|\\\"(?P<" + p + r"2>(?:[^\"\\\n]|\\[^\"\n])*)\\\""            # \"...\" inside another string
            r"|\"(?P<" + p + r"3>(?:[^\"\\\n]|\\.)*)\""                      # "..."
            r"|'(?P<" + p + r"4>(?:[^'\\\n]|\\.|'')*)'"                      # '...', SQL '' included
            r"|`(?P<" + p + r"5>(?:[^`\\]|\\.)*)`)")                         # `...` (TypeScript template)


FORWARD = re.compile(
    FIELD
    + r"(?P<q>\\?[\"'`])?"                                                   # end of a quoted key
    + r"(?:\s*:\s*[A-Za-z_][\w.]*(?:<[^<>\n]*>)?\??\s*=\s*"                # val deceasedName: String? = X
    + r"|\s*(?:={1,3}|!==?|:|\bto\b|\bshouldBe\b)\s*"                       # = X, : X, == X, to X, shouldBe X
    + r"|\s*\(\s*"                                                           # setDeceasedDisplay(X)
    + r"|(?(q)\s*,\s*(?:[A-Za-z_][\w.]*\s*\(\s*)?|(?!))"                     # "deceasedDisplay", X / equalTo(X)
    + r"|(?:\s*\))+\s*(?:\??\.|\{)\s*" + ASSERTIONS + r"\s*\(\s*"           # (x.deceasedDisplay).isEqualTo(X)
    + r"|\s*\??\.\s*(?:of|shouldBe|shouldContain)\s*\(\s*)"                 # DeceasedDisplay.of(X)
    + literal("f"),
    re.IGNORECASE,
)
REVERSE = re.compile(
    r"assert(?:Not)?Equals\s*\(\s*" + literal("r") + r"\s*,\s*[\w$.?!()]*?" + FIELD
    + r"|" + literal("e") + r"\s*(?:===?|!==?)\s*[\w$.?!]*?" + FIELD,
    re.IGNORECASE,
)
YAML_PLAIN = re.compile(
    r"^[ \t]*(?:-[ \t]+)?" + FIELD + r"[ \t]*:[ \t]+(?P<plain>[^\s#'\"`|>&*!{\[][^#\n]*?)[ \t]*(?:#.*)?$",
    re.IGNORECASE | re.MULTILINE,
)
INSERT = re.compile(r"\bINSERT\s+INTO\s+[\w.\"]+\s*\(", re.IGNORECASE)
VALUES = re.compile(r"\s*VALUES\s*\(", re.IGNORECASE)
NEXT_ROW = re.compile(r"\s*,\s*\(")
SQL_STRING = re.compile(r"E?'((?:[^']|'')*)'", re.IGNORECASE)
FIELD_ONLY = re.compile(FIELD_NAME, re.IGNORECASE)


def acceptable(value):
    v = unicodedata.normalize("NFC", value.strip())
    if not v or v == MARKER or v.startswith(MARKER + " "):
        return True
    return v.casefold() in {unicodedata.normalize("NFC", f).casefold() for f in ANONYMOUS_FORMULAS}


def group_value(match, prefix):
    for i in range(1, 6):
        v = match.group(prefix + str(i))
        if v is not None:
            return v, match.start(prefix + str(i))
    return None, None


def split_parenthesised(text, i):
    """Splits the list that starts just after the "(" at text[i - 1]: ([(item, offset)], index after ")"), or None."""
    items, depth, start, n = [], 0, i, len(text)
    limit = min(n, i + 100_000)
    while i < limit:
        c = text[i]
        if c == "'":  # SQL string, '' inside it
            i += 1
            while i < n and (text[i] != "'" or text.startswith("''", i)):
                i += 2 if text[i] == "'" else 1
            i += 1
            continue
        if c == '"':
            j = text.find('"', i + 1)
            if j < 0:
                return None
            i = j + 1
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            if depth == 0:
                items.append((text[start:i], start))
                return items, i + 1
            depth -= 1
        elif c == "," and depth == 0:
            items.append((text[start:i], start))
            start = i + 1
        i += 1
    return None


def insert_values(text):
    """Literals given to a deceased-name column by INSERT ... (columns) VALUES (...), (...): [(value, offset)]."""
    found = []
    for m in INSERT.finditer(text):
        columns = split_parenthesised(text, m.end())
        if columns is None:
            continue
        items, end = columns
        names = [item.strip().replace('\\"', "").strip('"` ') for item, _ in items]
        indexes = [k for k, name in enumerate(names) if FIELD_ONLY.fullmatch(name)]
        row = VALUES.match(text, end)
        while indexes and row:
            parsed = split_parenthesised(text, row.end())
            if parsed is None:
                break
            values, end = parsed
            for k in indexes:
                if k < len(values):
                    raw, offset = values[k]
                    stripped = raw.lstrip()
                    s = SQL_STRING.match(stripped)
                    if s:
                        found.append((s.group(1).replace("''", "'"), offset + len(raw) - len(stripped)))
            row = NEXT_ROW.match(text, end)
    return found


def violations(text, path):
    """Offsets of the deceased-name literals of text that break the rule."""
    if "deceased" not in text.lower():
        return []
    literals = []
    for m in FORWARD.finditer(text):
        literals.append(group_value(m, "f"))
    for m in REVERSE.finditer(text):
        v, off = group_value(m, "r")
        literals.append((v, off) if v is not None else group_value(m, "e"))
    if path.endswith((".yaml", ".yml")):
        for m in YAML_PLAIN.finditer(text):
            if m.group("plain").strip() not in ("null", "Null", "NULL", "~"):
                literals.append((m.group("plain"), m.start("plain")))
    literals.extend(insert_values(text))
    return sorted({off for v, off in literals if v is not None and not acceptable(v)})


def read_text(path):
    try:
        if os.path.getsize(path) > MAX_BYTES:
            return None
        with open(path, "rb") as f:
            data = f.read()
    except OSError:
        return None
    if b"\0" in data[:8192]:
        return None
    return data.decode("utf-8", errors="replace")


def walk(directory):
    for current, dirs, files in os.walk(directory):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for name in sorted(files):
            yield os.path.join(current, name)


def repo_files(root):
    try:
        out = subprocess.run(
            ["git", "-C", root, "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
            check=True, capture_output=True,
        ).stdout.decode("utf-8", errors="surrogateescape")
        paths = sorted(set(p for p in out.split("\0") if p))
    except (OSError, subprocess.CalledProcessError):
        paths = [os.path.relpath(p, root) for p in walk(root)]
    for rel in paths:
        rel = rel.replace(os.sep, "/")
        if rel.endswith(".md") or rel == SELF or rel.startswith(FIXTURES + "/"):
            continue
        yield rel, os.path.join(root, rel)


def scan(files):
    """[(shown path, line)] of every violation."""
    found = []
    for shown, path in files:
        text = read_text(path)
        if text is None:
            continue
        offsets = violations(text, path)
        if offsets:
            starts = [0] + [m.end() for m in re.finditer("\n", text)]
            found.extend((shown, bisect.bisect_right(starts, off)) for off in offsets)
    return found


def report(found):
    github = os.environ.get("GITHUB_ACTIONS") == "true"
    message = (f'deceased name literal without the "{MARKER} " marker (rule 5): start it with "{MARKER} " '
               "or use the anonymous formula")
    for path, line in found:
        print(f"{path}:{line}: {message}")
        if github:
            print(f"::error file={path},line={line}::{message}")


def self_test(root):
    base = os.path.join(root, FIXTURES)
    ok = True

    def files(kind):
        d = os.path.join(base, kind)
        return [(os.path.relpath(p, base), p) for p in walk(d)]

    passing = files("pass")
    found = scan(passing)
    if not passing or found:
        ok = False
        print(f"FAIL pass fixtures: expected no violation in {len(passing)} files, got:")
        report(found)

    failing = files("fail")
    expected = set()
    for shown, path in failing:
        lines = (read_text(path) or "").split("\n")
        marked = {k + 1 for k, line in enumerate(lines) if UNMARKED_TEST_NAME in line}
        if not marked:
            ok = False
            print(f"FAIL {shown}: a fail fixture must hold at least one line with the unmarked test name")
        expected |= {(shown, k) for k in marked}
    got = set(scan(failing))
    for shown, line in sorted(expected - got):
        ok = False
        print(f"FAIL {shown}:{line}: violation not detected")
    for shown, line in sorted(got - expected):
        ok = False
        print(f"FAIL {shown}:{line}: violation reported on a line that has none")

    if ok:
        print(f"Self-test passed: {len(passing)} pass fixtures without violation, "
              f"{len(expected)} violations found in {len(failing)} fail fixtures, none elsewhere.")
    return 0 if ok else 1


def main(argv):
    root, args = argv[1], argv[2:]
    if args == ["--self-test"]:
        return self_test(root)
    if args and any(a.startswith("-") for a in args):
        print("Usage: infra/ci/check-fictitious-names.sh [--self-test | PATH...]", file=sys.stderr)
        return 2
    if args:
        files = []
        for a in args:
            files.extend(((p, p) for p in walk(a)) if os.path.isdir(a) else [(a, a)])
    else:
        files = list(repo_files(root))
    found = scan(files)
    report(found)
    if found:
        print(f"{len(found)} deceased name(s) not obviously fictitious in {len(files)} files checked "
              "(header of infra/ci/check-fictitious-names.sh).", file=sys.stderr)
        return 1
    print(f"Fictitious names: OK ({len(files)} files checked).")
    return 0


sys.exit(main(sys.argv))
PY
