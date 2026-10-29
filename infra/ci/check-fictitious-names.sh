#!/usr/bin/env bash
# Fictitious-names guard: rule 5 of docs/PLAN.md (CLAUDE.md, "Données fictives uniquement"; N5).
#
# Development, tests and staging hold fictitious data only: no real deceased name may reach the repository. This check
# is a safety net on the test data of the repository, not a proof: it reads source text and cannot follow a name
# through a variable. The authoritative check will be a database constraint in the non-production environments (dev,
# test, staging) that rejects a deceased_display without the marker, added with the announcement table in M2-16.
#
# RULE  A deceased name written in test data must
#         - start with the marker "Fictif" followed by a space, or be "Fictif" alone: "Fictif Testeur",
#           `Fictif ${runId}`, `${DECEASED_NAME_MARKER}${runId}` (the constant of e2e/support/db.ts, itself checked),
#           'Fictif ' || 'Un' (the marker is case-sensitive);
#         - or be an anonymous formula, in any case: "un frère de la communauté", "une sœur de la communauté"
#           (add the other languages to ANONYMOUS_FORMULAS below when their human translations arrive);
#         - or be blank or null (no name).
#       The marker also makes a leak visible: the e2e workflow fails when "Fictif" shows up in the backend logs.
#
# SCOPE  Test, seed, fixture and mock data only, by path relative to the repository root (SCOPE and EXCLUDED below):
#   tests        **/src/test/** (backend/src/test: Kotlin tests and test resources), **/src/testFixtures/**,
#                **/src/*Test/** (Kotlin Multiplatform: commonTest, androidUnitTest, androidInstrumentedTest...),
#                **/*.{spec,test}.{ts,tsx,js,jsx,mjs,cjs} (web-admin, web-public), **/__tests__/**
#   e2e          e2e/** (Playwright specs, support code and test data)
#   seeds        **/seed/**, **/seeds/**, **/*seed*.* (SQL, JSON, YAML, CSV seeds, seeders), wherever they live
#   fixtures     **/fixtures/**, **/__fixtures__/**, **/mocks/**, **/__mocks__/**, **/*.{fixture,fixtures,mock,mocks}.*
#                (infra/fixtures/ included)
#   staging      infra/staging/**, **/dumps/**, **/*.{dump,pgdump,backup}, **/*dump*.sql* (database dumps)
# Excluded, even inside these paths: Markdown (prose), internationalisation resources (**/i18n/**, **/locales/**,
# **/res/values*/**, **/composeResources/values*/**, messages*.properties, .xlf, .arb, .po: their keys are field names
# and their values UI labels, "deceasedDisplay": "Nom du défunt"), this script and its fixtures. Main code
# (backend/src/main, mobile/*/src/*Main, the apps of web-admin and web-public) is not checked: it holds field names
# next to validation messages, InvalidParameterException("deceasedDisplay", "requires consentName = true"), not names.
# Inside the scope, a file that cannot be read as UTF-8 text (binary, UTF-16, Latin-1) or that exceeds 5 MB fails the
# check: it could hold a name the check cannot see. Split a large dump; keep binary files (an image, a compressed dump)
# out of these paths. Visual snapshots (RTL rendering tests) live in mobile/androidApp/screenshots/, outside the
# scope; they must never be stored under a test folder, where binary files are rejected (M3-02).
#
# Deceased-name field: an identifier whose name, ignoring case, "_", "-" and "$", ends with deceased + display,
# displayname, name, fullname, firstname, lastname, givenname, familyname, surname or namemarker: deceased_display,
# deceasedDisplay, deceasedDisplayName, DECEASED_DISPLAY, expectedDeceasedName, setDeceasedDisplay, DeceasedDisplay (a
# value class), deceased-name (a test id). deceasedDisplayConsent, deceased_gender or deceased-name-error are other
# fields: not checked. A literal equal to a field name ("deceased_display", a column constant) is not a name.
#
# Forms recognised; X is the literal checked, and in X the value of a conditional is checked too: if (c) X else X,
# c ? X : X, a ?: X, a ?? X, when { c -> X }, CASE WHEN c THEN X ELSE X END.
#   Assignment     deceasedDisplay = X, deceasedDisplay: X, val deceasedName: String? = X, "deceasedDisplay": X,
#                  "deceasedDisplay" to X, body["deceasedDisplay"] = X, deceasedDisplay(X), DeceasedDisplay.of(X),
#                  .put("deceasedDisplay", X), .set(T.DECEASED_DISPLAY, X), append/param/add/addProperty/entry/Pair,
#                  Map.of(..., "deceasedDisplay", X), X as DeceasedName, form.get('deceasedDisplay')?.setValue(X)
#   Comparison     x.deceasedDisplay == X / === X / != X, X == x.deceasedDisplay, x.deceasedDisplay shouldBe X,
#                  assertEquals(X, x.deceasedDisplay) and the reverse order, assert.strictEqual/equal/deepEqual
#   Assertion      assertThat(x.deceasedDisplay).isEqualTo(X), assertThat(body["deceasedDisplay"]).isEqualTo(X),
#                  expect(x.deceasedDisplay, 'message').not.toBe(X), expect.soft(...), .describedAs(..).isEqualTo(X),
#                  assertThat(x.deceasedDisplay, equalTo(X)), jsonPath("$.deceasedDisplay").value(X), { value(X) },
#                  jsonPath("$.deceasedDisplay", equalTo(X)), containsEntry/hasFieldOrPropertyWithValue/toHaveProperty
#                  ("deceasedDisplay", X), extracting("deceasedDisplay").isEqualTo(X),
#                  assertThat(jdbc.queryForObject("select deceased_display from ...", ...)).isEqualTo(X)
#   Browser        the value given to a field located by a test id or selector that ends with a field name, or by a
#                  label, placeholder or accessible name that says "name of the deceased" (FR, NL, EN: nom/prénom +
#                  défunt(e), naam + overledene, name + deceased): getByLabel('Nom du défunt').fill(X),
#                  getByRole('textbox', { name: /défunt/ ... }), getByTestId('deceased-name').first().fill(X),
#                  locator('[data-testid="deceased-name"] input').pressSequentially(X), page.fill('#deceasedName', X),
#                  expect(page.getByLabel('Nom du défunt')).toHaveValue(X) / toHaveText(X), Compose
#                  onNodeWithTag("deceased-name") / onNodeWithText("Nom du défunt").performTextInput(X).
#                  In Arabic or Turkish, locate the field by its test id.
#   SQL            INSERT INTO t (..., deceased_display, ...) VALUES (..., X, ...), (...); INSERT ... SELECT ..., X, ...
#                  [UNION ALL SELECT ...]; SET / WHERE deceased_display = X; X AS deceased_display; COPY t (...,
#                  deceased_display, ...) FROM stdin (pg_dump text or CSV rows, until \.); SQL or JSON inside a string
#                  ("UPDATE ... SET deceased_display = 'X'", "{\"deceasedDisplay\":\"X\"}", $$ ... $$, '{...}'::jsonb)
#   YAML           deceased_display: plain text, "deceased_display": plain, 'X', "X", !!str X, multi-line plain
#                  scalars, block scalars (|, >-, ...), flow maps {deceased_display: X, commune: Y}
#   CSV, TSV       the column whose header is a field name
# Not seen: a name that reaches the field another way (a variable, a bound SQL parameter, a page text located by its
# own value, getByText('...'), an INSERT without column list). So keep every test name in a constant whose name is a
# field name (const deceasedName = `Fictif ${runId}`), which is checked. For a validation test, start the literal with
# the marker: "Fictif " + "x".repeat(200). Test translation stubs belong in an i18n file, not in a test.
# No line can be exempted inside the scope: the marker fits every test.
# Violations are reported by file and line, never with their value: a real name must not be copied into CI logs.
#
# Usage:
#   infra/ci/check-fictitious-names.sh               check the files of the scope (git tracked, or untracked and not
#                                                    ignored); exit 1 on a violation or an unreadable file
#   infra/ci/check-fictitious-names.sh PATH...       check these files (always), or the files of the scope in these
#                                                    directories
#   infra/ci/check-fictitious-names.sh --self-test   check the checker on infra/ci/fictitious-names-fixtures/, two
#                                                    trees laid out like the repository: pass/ must give no violation
#                                                    (and its files outside the scope must hold a form the check would
#                                                    report inside it), fail/ exactly one on each line that holds the
#                                                    unmarked test name and none elsewhere; generated unreadable and
#                                                    oversized files must fail inside the scope only
# Requires bash and python3 (3.9 or later, standard library only).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

if ! command -v python3 >/dev/null 2>&1; then
    echo "check-fictitious-names: python3 is required." >&2
    exit 2
fi

# -I: isolated mode, no user site-packages nor PYTHON* variables. The program comes from the heredoc below.
exec python3 -I - "$root" "$@" <<'PY'
import bisect
import csv
import io
import os
import re
import subprocess
import sys
import tempfile
import unicodedata

MARKER = "Fictif"
# Constant of e2e/support/db.ts that holds the marker; checked as a deceased-name field itself.
MARKER_CONSTANT = "DECEASED_NAME_MARKER"
ANONYMOUS_FORMULAS = ("un frère de la communauté", "une sœur de la communauté")
SELF = "infra/ci/check-fictitious-names.sh"
FIXTURES = "infra/ci/fictitious-names-fixtures"
# Text of the fail fixtures that marks a line the checker must report.
UNMARKED_TEST_NAME = "Sans Marqueur"
MAX_BYTES = 5_000_000

# Paths relative to the repository root ("**/" = any directories, "*" = within one path segment), case-insensitive.
SCOPE = (
    # Tests and their resources, in every module.
    "**/src/test/**",
    "**/src/testFixtures/**",
    "**/src/*Test/**",
    "**/*.{spec,test}.{ts,tsx,js,jsx,mjs,cjs}",
    "**/__tests__/**",
    # End-to-end tests: specs, support code and data.
    "e2e/**",
    # Seeds, wherever they live (a dev seed under backend/src/main/resources/db/seed included).
    "**/seed/**",
    "**/seeds/**",
    "**/*seed*.*",
    # Fixtures and mocks (infra/fixtures included).
    "**/fixtures/**",
    "**/__fixtures__/**",
    "**/mocks/**",
    "**/__mocks__/**",
    "**/*.{fixture,fixtures,mock,mocks}.*",
    # Staging data and database dumps.
    "infra/staging/**",
    "**/dumps/**",
    "**/*.{dump,pgdump,backup}",
    "**/*dump*.sql*",
)
EXCLUDED = (
    "**/*.md",
    SELF,
    FIXTURES + "/**",
    # Internationalisation resources: keys are field names, values are UI labels ("deceasedDisplay": "Nom du défunt").
    "**/i18n/**",
    "**/l10n/**",
    "**/locale/**",
    "**/locales/**",
    "**/translations/**",
    "**/res/values*/**",
    "**/composeResources/values*/**",
    "**/messages*.properties",
    "**/*.{xlf,xliff,arb,po,pot}",
)
SKIP_DIRS = {".git", "node_modules", "build", ".gradle", ".kotlin", "graphify-out", ".idea", "dist", ".angular",
             ".astro", "playwright-report", "test-results", "worktrees"}


def glob_regex(pattern):
    out, i = [], 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            out.append("(?:[^/]+/)*")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "{":
            j = pattern.index("}", i)
            out.append("(?:" + "|".join(re.escape(p) for p in pattern[i + 1:j].split(",")) + ")")
            i = j + 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return "(?:" + "".join(out) + ")"


SCOPE_RE = re.compile("|".join(map(glob_regex, SCOPE)), re.IGNORECASE)
EXCLUDED_RE = re.compile("|".join(map(glob_regex, EXCLUDED)), re.IGNORECASE)


def in_scope(rel):
    rel = rel.replace(os.sep, "/")
    return bool(SCOPE_RE.fullmatch(rel)) and not EXCLUDED_RE.fullmatch(rel)


# --- Names -------------------------------------------------------------------------------------------------------------

FIELD_SUFFIXES = tuple("deceased" + s for s in ("display", "displayname", "name", "fullname", "firstname", "lastname",
                                                  "givenname", "familyname", "surname", "namemarker"))
# A field name inside a selector or test id, at the end of its word: "[data-testid=deceased-name] input".
LOCATOR_FIELD = re.compile(r"(?<![\w-])[\w-]*?deceased[_-]?(?:display(?:[_-]?name)?"
                           r"|(?:(?:full|first|last|given|family|sur)[_-]?)?name)(?![\w-])", re.IGNORECASE)
KEY_PATH = re.compile(r"[\w$.\[\]*/@'\"=-]+")
LABEL_DECEASED = re.compile(r"\b(?:defunte?s?|overledenen?|deceased)\b")
LABEL_NAME = re.compile(r"\b(?:pre)?noms?\b|naam\b|\b(?:full|first|last|given|family|sur)?names?\b")
NAME_HINT = re.compile(r"deceased|d[ée]funt|overleden", re.IGNORECASE)
MARKER_REFERENCE = re.compile(r"\$\{?\s*(?:[\w$]+\.)*" + MARKER_CONSTANT + r"\b")
FORMULAS = {f.casefold() for f in ANONYMOUS_FORMULAS}
NULLS = {"null", "Null", "NULL", "~"}


def is_field_name(name):
    if not re.fullmatch(r"[\w$-]+", name):
        return False
    return re.sub(r"[_$-]", "", name).casefold().endswith(FIELD_SUFFIXES)


def is_key_field(content):
    """A key or JSON path whose last component is a field name: "deceasedDisplay", "$.data[0].deceasedDisplay"."""
    s = content.strip()
    if not KEY_PATH.fullmatch(s):
        return False
    parts = [p for p in re.split(r"[^\w$-]+", s) if p]
    return bool(parts) and is_field_name(parts[-1])


def is_name_label(text):
    t = "".join(c for c in unicodedata.normalize("NFD", text) if not unicodedata.combining(c)).casefold()
    return bool(LABEL_DECEASED.search(t) and LABEL_NAME.search(t))


def acceptable(value):
    v = unicodedata.normalize("NFC", value).strip()
    if not v or v == MARKER or v.startswith(MARKER + " ") or MARKER_REFERENCE.match(v) or is_field_name(v):
        return True
    return v.casefold() in FORMULAS


# --- Tokens ------------------------------------------------------------------------------------------------------------

C, SQL = "c", "sql"
HEAD = (r"(?P<nl>\n)", r"(?P<ws>[^\S\n]+|﻿)")
TAIL = (r"(?P<id>(?:[^\W\d]|\$)(?:\w|\$)*)", r"(?P<num>\d[\w.]*)",
        r"(?P<op>===|!==|\?\.|\?:|\?\?|::|->|=>|==|!=|<=|>=|&&|\|\||!!|\S)")
LEXERS = {
    C: re.compile("|".join(HEAD + (
        r"(?P<comment>//[^\n]*|/\*.*?(?:\*/|\Z))",
        r'(?P<raw>""".*?""")',
        r'(?P<dq>"(?:[^"\\\n]|\\.)*")',
        r"(?P<sq>'(?:[^'\\\n]|\\.)*')",
        r"(?P<bt>`(?:[^`\\]|\\.)*`)") + TAIL), re.DOTALL),
    SQL: re.compile("|".join(HEAD + (
        r"(?P<comment>--[^\n]*|/\*.*?(?:\*/|\Z))",
        r"(?P<dollar>\$\$.*?\$\$|\$(?P<tag>[A-Za-z_]\w*)\$.*?\$(?P=tag)\$)",
        r"(?P<esq>[Ee]'(?:[^'\\]|\\.|'')*')",
        r"(?P<sq>'(?:[^']|'')*')",
        r'(?P<dq>"(?:[^"]|"")*")') + TAIL), re.DOTALL),
}
REGEX_LITERAL = re.compile(r"/(?![/*])(?:[^/\\\n\[]|\\.|\[(?:[^\]\\\n]|\\.)*\])+/[A-Za-z]*")
REGEX_AFTER = {"(", ",", "=", ":", "[", "!", "&&", "||", "?", "{", "}", ";", "=>", "return"}
QUOTES = {"raw": (3, 3), "dq": (1, 1), "sq": (1, 1), "bt": (1, 1), "esq": (2, 1)}
ESCAPES = {"n": "\n", "t": "\t", "r": "\r", "b": "\b", "f": "\f", "0": "\0"}


class Tok:
    __slots__ = ("kind", "text", "start", "nl", "value", "vstart", "exact")

    def __init__(self, kind, text, start, nl, value=None, vstart=0, exact=True):
        self.kind, self.text, self.start, self.nl = kind, text, start, nl
        self.value, self.vstart, self.exact = value, vstart, exact


def unescape(s):
    def one(m):
        e = m.group(1)
        return chr(int(e[1:], 16)) if len(e) == 5 else ESCAPES.get(e, e)
    return re.sub(r"\\(u[0-9a-fA-F]{4}|.)", one, s, flags=re.DOTALL)


def tokenize(text, lang):
    lexer, toks, pos, nl = LEXERS[lang], [], 0, False
    while pos < len(text):
        if lang == C and text[pos] == "/" and (not toks or toks[-1].text in REGEX_AFTER):
            m = REGEX_LITERAL.match(text, pos)
            if m:
                toks.append(Tok("regex", m.group(), pos, nl, m.group(), pos))
                nl, pos = False, m.end()
                continue
        m = lexer.match(text, pos)
        kind, body = m.lastgroup, m.group()
        if kind in ("nl", "ws", "comment"):
            nl = nl or "\n" in body
        elif kind == "dollar":
            a, b = body.index("$", 1) + 1, body.rindex("$", 0, len(body) - 1)
            toks.append(Tok("str", body, pos, nl, body[a:b], pos + a, True))
            nl = False
        elif kind in QUOTES:
            a, b = QUOTES[kind]
            value = body[a:len(body) - b]
            if lang == SQL and kind in ("sq", "esq"):
                exact = "''" not in body and kind == "sq"
                value = value.replace("''", "'")
            else:
                exact = "\\" not in body
            toks.append(Tok("str", body, pos, nl, value, pos + a, exact))
            nl = False
        else:
            toks.append(Tok(kind, body, pos, nl))
            nl = False
        pos = m.end()
    return toks


def brackets(toks):
    pair, parent, stack = [-1] * len(toks), [-1] * len(toks), []
    closers = {")": "(", "]": "[", "}": "{"}
    for i, t in enumerate(toks):
        parent[i] = stack[-1] if stack else -1
        if t.kind != "op":
            continue
        if t.text in ("(", "[", "{"):
            stack.append(i)
        elif t.text in closers:
            for d in range(len(stack) - 1, -1, -1):
                if toks[stack[d]].text == closers[t.text]:
                    o = stack[d]
                    del stack[d:]
                    pair[o], pair[i] = i, o
                    parent[i] = stack[-1] if stack else -1
                    break
    return pair, parent


# --- Code: Kotlin, Java, TypeScript, JavaScript, JSON, SQL... ---------------------------------------------------------

SUBJECT_CALLS = {"expect", "assertThat", "expectThat"}
ACCESSORS = {"jsonPath", "get", "getString", "getValue", "path", "at", "findValue", "findPath", "extracting",
             "property", "getProperty", "prop", "field"}
LOCATORS = {"getByTestId", "findByTestId", "queryByTestId", "getAllByTestId", "locator", "$", "$$", "querySelector",
            "querySelectorAll", "css", "onNodeWithTag", "onAllNodesWithTag"}
LABEL_LOCATORS = {"getByLabel", "getByPlaceholder", "getByRole", "getByTitle", "getByLabelText", "getByPlaceholderText",
                  "findByLabelText", "queryByLabelText", "onNodeWithText", "onAllNodesWithText",
                  "onNodeWithContentDescription"}
VALUE_METHODS = {
    "isEqualTo", "isNotEqualTo", "isEqualToIgnoringCase", "isEqualToIgnoringWhitespace",
    "isEqualToNormalizingWhitespace", "contains", "startsWith", "endsWith", "includes", "value", "toBe", "toEqual",
    "toStrictEqual", "toContain", "toHaveText", "toContainText", "toHaveValue", "shouldBe", "shouldNotBe",
    "shouldContain", "shouldStartWith", "shouldEndWith", "shouldBeEqualTo", "fill", "type", "pressSequentially",
    "selectOption", "setValue", "patchValue", "setText", "sendKeys", "performTextInput", "performTextReplacement",
    "assertTextEquals", "assertTextContains", "of", "from", "valueOf", "parse"}
PASSTHROUGH = {
    "field": {"trim", "trimStart", "trimEnd", "strip", "toString", "orEmpty", "get", "getValue", "orElseThrow", "value",
              "lowercase", "uppercase", "toLowerCase", "toUpperCase", "normalize"},
    "locator": {"first", "last", "nth", "locator", "filter", "getByRole", "getByText", "getByLabel", "getByTestId",
                "getByPlaceholder", "and", "or", "inputValue", "textContent", "innerText", "assertExists",
                "assertIsDisplayed", "assertIsEnabled", "performClick", "performScrollTo", "performTextClearance",
                "onChild", "onFirst", "onLast"},
    "subject": {"not", "resolves", "rejects", "soft", "describedAs", "as", "withFailMessage", "overridingErrorMessage",
                "isNotNull", "isNotBlank", "isNotEmpty", "and"},
}
# Calls whose first argument names the field and whose second is its value. The first argument of SELECTOR_CALLS is a
# selector (page.fill('#deceasedName', X)).
KV_CALLS = {"put", "putIfAbsent", "set", "add", "addProperty", "append", "param", "queryParam", "formParam", "entry",
            "Pair", "containsEntry", "toHaveProperty", "hasFieldOrPropertyWithValue", "jsonPath", "body",
            "setProperty", "setAttribute", "fill", "type", "selectOption"}
SELECTOR_CALLS = {"fill", "type", "selectOption"}
EQUALITY_CALLS = {"assertEquals", "assertNotEquals", "assertSame", "assertNotSame", "equal", "strictEqual",
                  "deepEqual", "deepStrictEqual", "notEqual", "notStrictEqual"}
MATCHERS = {"equalTo", "is", "containsString", "startsWith", "endsWith", "equalToIgnoringCase", "eq"}
ASSIGN = {"=", "==", "===", "!=", "!==", "to", "shouldBe", "shouldNotBe", "shouldContain", "shouldStartWith",
          "shouldEndWith", "shouldBeEqualTo"}
REVERSE = {"==", "===", "!=", "!==", "shouldBe"}
CONTINUE_BEFORE = {"?", ":", "?:", "??", ".", "?.", "||", "&&", "+", "!!"}
CONTINUE_AFTER = {"=", ":", "?", "?:", "??", "||", "&&", "+", "-", "->", "=>", "(", "[", "{", ",", "if", "return"}
SELECT_ONE_FIELD = re.compile(r"\s*select\s+(?:[\w\"]+\.)?\"?([\w$]+)\"?\s+from\b", re.IGNORECASE)
NESTED_SQL = re.compile(r"\s*(?:insert|update|select|with|copy|delete|merge|values)\b", re.IGNORECASE)
SELECT_END = {"from", "where", "union", "intersect", "except", "group", "order", "limit", "returning", "on", "into"}


class Code:
    def __init__(self, text, lang, depth=0):
        self.lang, self.depth = lang, depth
        self.toks = tokenize(text, lang)
        self.pair, self.parent = brackets(self.toks)
        self.found = set()

    # Helpers

    def call_name(self, o):
        return self.toks[o - 1].text if o > 0 and self.toks[o - 1].kind == "id" else None

    def args(self, o):
        """Token ranges (start, end) of the arguments of the bracket that opens at o."""
        end, toks = self.pair[o], self.toks
        if end < 0:
            return []
        out, s, i = [], o + 1, o + 1
        while i < end:
            if toks[i].kind == "op" and toks[i].text in ("(", "[", "{") and self.pair[i] > i:
                i = self.pair[i] + 1
                continue
            if toks[i].kind == "op" and toks[i].text == ",":
                out.append((s, i))
                s = i + 1
            i += 1
        if end > s or out:
            out.append((s, end))
        return out

    def closes_if(self, j):
        o = self.pair[j]
        return self.toks[j].text == ")" and o > 0 and self.toks[o - 1].text == "if"

    def is_subject(self, o):
        name = self.call_name(o)
        if name in SUBJECT_CALLS:
            return True
        return name == "soft" and o > 2 and self.toks[o - 2].text == "." and self.toks[o - 3].text == "expect"

    def report(self, i):
        t = self.toks[i]
        if t.kind == "str" and not acceptable(t.value):
            self.found.add(t.start)

    # Expressions

    def continues(self, i):
        t, p = self.toks[i], self.toks[i - 1]
        return (t.text in CONTINUE_BEFORE or t.text.lower() in ("else", "then") or p.text in CONTINUE_AFTER
                or p.text.lower() in ("else", "then") or self.closes_if(i - 1))

    def expression(self, s, e=None):
        """Literal tokens in value position in the expression that starts at token s, and the index where it ends.
        A literal is in value position at the start, or as a branch: if (c) X else X, c ? X : X, a ?: X, a ?? X,
        c -> X, THEN X ELSE X."""
        toks, n = self.toks, len(self.toks) if e is None else e
        values, depth, pending, colons = [], 0, {}, set()
        i = s
        while i < n:
            t = toks[i]
            if i > s and depth == 0 and t.nl and self.lang != SQL and not self.continues(i):
                break
            if t.kind == "op":
                if t.text in ("(", "[", "{"):
                    depth += 1
                elif t.text in (")", "]", "}"):
                    if depth == 0:
                        break
                    depth -= 1
                elif t.text in (",", ";") and depth == 0:
                    break
                elif t.text == "?":
                    pending[depth] = pending.get(depth, 0) + 1
                elif t.text == ":" and pending.get(depth):
                    pending[depth] -= 1
                    colons.add(i)
            elif t.kind == "str" and self.value_position(i, s, colons):
                values.append(i)
            i += 1
        return values, i

    def value_position(self, i, s, colons):
        if i == s:
            return True
        p = self.toks[i - 1]
        if p.kind == "op" and p.text in ("?", "?:", "??", "->", "=>"):
            return True
        if p.kind == "id" and p.text.lower() in ("else", "then"):
            return True
        if i - 1 in colons or self.closes_if(i - 1):
            return True
        if p.text == "{" and i - 2 >= s:
            q = self.toks[i - 2]
            return self.closes_if(i - 2) or q.text.lower() == "else" or q.text == "->"
        return False

    def check_expr(self, s, e=None):
        for i in self.expression(s, e)[0]:
            self.report(i)

    def check_arg(self, s, e):
        toks = self.toks
        if e - s > 1 and toks[s].kind == "id" and toks[s].text in MATCHERS and toks[s + 1].text == "(":
            self.check_first_arg(s + 1)
        else:
            self.check_expr(s, e)

    def check_first_arg(self, o):
        a = self.args(o)
        if a:
            self.check_arg(*a[0])

    def after_colon(self, k):
        """Start of the value after ':': after '=' in `name: Type? = value`, else k."""
        toks, j, angle = self.toks, k, 0
        while j < len(toks):
            t = toks[j]
            if j > k and t.nl and angle == 0:
                break
            if t.text == "=" and j > k:
                return j + 1
            if t.kind == "id" or t.text in (".", "?", "|", "&", "[", "]", "::"):
                j += 1
            elif t.text in ("<", ">"):
                angle += 1 if t.text == "<" else -1
                j += 1
            elif t.text == "," and angle > 0:
                j += 1
            else:
                break
        return k

    def ends_with_ref(self, s, e):
        toks, j = self.toks, e - 1
        while j >= s and toks[j].kind == "op" and toks[j].text in ("!!", "!"):
            j -= 1
        if j < s:
            return False
        t = toks[j]
        if t.kind == "id":
            return is_field_name(t.text)
        if t.text == "]" and self.pair[j] == j - 2 and toks[j - 1].kind == "str":
            return is_key_field(toks[j - 1].value)
        if t.text == ")" and self.pair[j] > s:
            o = self.pair[j]
            a = self.args(o)
            if self.call_name(o) in ACCESSORS:
                return bool(a) and a[0][1] - a[0][0] == 1 and toks[a[0][0]].kind == "str" and is_key_field(
                    toks[a[0][0]].value)
        return False

    # Chains: what follows a reference to the field

    def chain(self, p, phase, ref_start):
        toks, n, just_ref = self.toks, len(self.toks), True
        while p < n:
            t = toks[p]
            x = t.text
            if t.kind == "op" and x in ("!!", "!"):
                p += 1
                continue
            if phase == "field" and x in ASSIGN and t.kind in ("op", "id"):
                self.check_expr(p + 1)
                return
            if phase == "field" and just_ref and x == ":" and t.kind == "op" and self.toks[ref_start].kind == "id" \
                    and (ref_start == 0 or self.toks[ref_start - 1].text not in (".", "?.", "?")):
                self.check_expr(self.after_colon(p + 1))
                return
            if x in (".", "?.") and p + 1 < n and toks[p + 1].kind == "id":
                name, call = toks[p + 1].text, p + 2 < n and toks[p + 2].text == "("
                if call and name in VALUE_METHODS:
                    self.check_first_arg(p + 2)
                    return
                if name not in PASSTHROUGH[phase]:
                    return
                if call:
                    if self.pair[p + 2] < 0:
                        return
                    p = self.pair[p + 2] + 1
                else:
                    p += 2
                just_ref = False
                continue
            if x == "{" and phase != "subject":
                if p + 2 < n and toks[p + 1].text == "value" and toks[p + 2].text == "(":
                    self.check_first_arg(p + 2)
                return
            if x in (")", ",") and phase != "subject":
                o = self.pair[p] if x == ")" else self.parent[p]
                if o < 0 or toks[o].text != "(" or not self.is_subject(o):
                    return
                if any(toks[j].text == "," and self.parent[j] == o for j in range(o + 1, ref_start)):
                    return
                if x == ",":
                    a = self.args(o)
                    if self.call_name(o) == "assertThat" and len(a) > 1:
                        self.check_arg(*a[1])
                        return
                    if self.pair[o] < 0:
                        return
                    p = self.pair[o]
                p += 1
                phase, just_ref = "subject", False
                continue
            return

    def locates_name(self, o, name):
        toks = self.toks
        for j in range(o + 1, max(self.pair[o], o + 1)):
            t = toks[j]
            if t.kind in ("str", "regex"):
                if LOCATOR_FIELD.search(t.value) or (name in LABEL_LOCATORS and is_name_label(t.value)):
                    return True
            elif t.kind == "id" and is_field_name(t.text):
                return True
        return False

    def names_field(self, s, e, selector):
        t = self.toks[s]
        if e - s == 1 and t.kind == "str":
            return is_key_field(t.value) or (selector and bool(LOCATOR_FIELD.search(t.value) or is_name_label(t.value)))
        return self.toks[e - 1].kind == "id" and is_field_name(self.toks[e - 1].text)

    # Rules

    def analyze(self):
        toks = self.toks
        for i, t in enumerate(toks):
            if t.kind == "id":
                if is_field_name(t.text):
                    self.identifier(i)
                if t.text.lower() == "insert":
                    self.insert(i)
                if i + 1 < len(toks) and toks[i + 1].text == "(" and toks[i + 1].kind == "op":
                    self.call(i + 1)
            elif t.kind == "str":
                self.string(i)
                self.nested(i)
        return self.found

    def identifier(self, i):
        toks = self.toks
        if i + 1 < len(toks) and toks[i + 1].text == "(" and toks[i + 1].kind == "op":
            self.check_first_arg(i + 1)  # deceasedDisplay(X), setDeceasedDisplay(X), DeceasedDisplay(X)
        else:
            self.chain(i + 1, "field", i)

    def string(self, i):
        toks, n, t = self.toks, len(self.toks), self.toks[i]
        # X == x.deceasedDisplay, X shouldBe x.deceasedDisplay, 'X' = deceased_display (SQL)
        if i + 1 < n and (toks[i + 1].text in REVERSE or (self.lang == SQL and toks[i + 1].text == "=")):
            end = self.expression(i + 2)[1]
            if end > i + 2 and self.ends_with_ref(i + 2, end):
                self.report(i)
        # X AS deceased_display, 'X'::text AS deceased_display, 'X' as DeceasedName
        j = i + 3 if i + 2 < n and toks[i + 1].text == "::" else i + 1
        if j + 1 < n and toks[j].text.lower() == "as" and (
                (toks[j + 1].kind == "id" and is_field_name(toks[j + 1].text))
                or (toks[j + 1].kind == "str" and is_key_field(toks[j + 1].value))):
            self.report(i)
        o = self.parent[i]
        m = SELECT_ONE_FIELD.match(t.value)
        if m and is_field_name(m.group(1)):
            if o >= 0 and toks[o].text == "(" and self.call_name(o) and self.pair[o] > 0:
                self.chain(self.pair[o] + 1, "field", o - 1)
            return
        if not is_key_field(t.value):
            return
        if i > 0 and toks[i - 1].text == "[" and i + 1 < n and toks[i + 1].text == "]":
            self.chain(i + 2, "field", i)  # body["deceasedDisplay"]
            return
        if o >= 0 and toks[o].text == "(" and self.call_name(o) in ACCESSORS and self.args(o)[:1] == [(i, i + 1)]:
            self.chain(self.pair[o] + 1, "field", i)  # jsonPath("$.deceasedDisplay"), form.get('deceasedDisplay')
            return
        if i > 0 and toks[i - 1].text.lower() in ("case", "?"):
            return
        if i + 1 < n and toks[i + 1].kind in ("op", "id") and (
                toks[i + 1].text in (":", "to") or (self.lang == SQL and toks[i + 1].text == "=")):
            self.check_expr(i + 2)  # "deceasedDisplay": X, "deceasedDisplay" to X, SET "deceased_display" = X

    def call(self, o):
        toks, name, a = self.toks, self.toks[o - 1].text, self.args(o)
        if (name in LOCATORS or name in LABEL_LOCATORS) and self.pair[o] > 0 and self.locates_name(o, name):
            self.chain(self.pair[o] + 1, "locator", o - 1)
        if name in KV_CALLS and len(a) >= 2 and self.names_field(*a[0], name in SELECTOR_CALLS):
            self.check_arg(*a[1])
        if name == "of" and o > 2 and toks[o - 2].text == "." and toks[o - 3].text in ("Map", "ImmutableMap"):
            for k in range(0, len(a) - 1, 2):
                if self.names_field(*a[k], False):
                    self.check_arg(*a[k + 1])
        if name in EQUALITY_CALLS and len(a) >= 2:
            if self.ends_with_ref(*a[1]):
                self.check_arg(*a[0])
            if self.ends_with_ref(*a[0]):
                self.check_arg(*a[1])
        if name in SUBJECT_CALLS and len(a) == 1 and a[0][1] - a[0][0] == 1 and toks[a[0][0]].kind == "str":
            self.reverse_subject(o, a[0][0])

    def reverse_subject(self, o, lit):
        """assertThat(X).isEqualTo(x.deceasedDisplay), expect(X).toBe(x.deceasedDisplay)."""
        toks, n, p = self.toks, len(self.toks), self.pair[o] + 1
        while 0 < p < n - 1 and toks[p].text in (".", "?.") and toks[p + 1].kind == "id":
            name = toks[p + 1].text
            call = p + 2 < n and toks[p + 2].text == "("
            if call and name in VALUE_METHODS:
                a = self.args(p + 2)
                if a and self.ends_with_ref(*a[0]):
                    self.report(lit)
                return
            if name not in PASSTHROUGH["subject"]:
                return
            p = self.pair[p + 2] + 1 if call else p + 2

    def insert(self, i):
        """INSERT INTO t (..., deceased_display, ...) VALUES (...), (...) or SELECT ... [UNION [ALL] SELECT ...]."""
        toks, n = self.toks, len(self.toks)
        j = i + 1
        if j >= n or toks[j].text.lower() != "into":
            return
        j += 1
        while j < n and (toks[j].kind in ("id", "str") or toks[j].text == ".") and toks[j].text.lower() not in (
                "values", "select", "default", "overriding"):
            j += 1
        if j >= n or toks[j].text != "(" or self.pair[j] < 0:
            return
        names = [(toks[s].value if toks[s].kind == "str" else toks[s].text) if e - s == 1 else "" for s, e in
                 self.args(j)]
        columns = [k for k, name in enumerate(names) if is_field_name(name)]
        if not columns:
            return
        j = self.pair[j] + 1
        if j < n and toks[j].text.lower() == "overriding":
            j += 3
        if j < n and toks[j].text.lower() == "values":
            j += 1
            while j < n and toks[j].text == "(" and self.pair[j] > 0:
                row = self.args(j)
                for k in columns:
                    if k < len(row):
                        self.check_expr(*row[k])
                j = self.pair[j] + 1
                if j < n and toks[j].text == ",":
                    j += 1
                else:
                    break
            return
        if j < n and toks[j].text == "(":
            j += 1
        while j < n and toks[j].text.lower() == "select":
            items, j = self.select_list(j + 1)
            for k in columns:
                if k < len(items):
                    self.check_expr(*items[k])
            j = self.next_select(j)

    def select_list(self, j):
        toks, n = self.toks, len(self.toks)
        if j < n and toks[j].text.lower() in ("distinct", "all"):
            j += 1
        items, s = [], j
        while j < n:
            t = toks[j]
            if t.kind == "op" and t.text in ("(", "[") and self.pair[j] > j:
                j = self.pair[j] + 1
                continue
            if (t.kind == "id" and t.text.lower() in SELECT_END) or t.text in (";", ")"):
                break
            if t.text == ",":
                items.append((s, j))
                s = j + 1
            j += 1
        items.append((s, j))
        return items, j

    def next_select(self, j):
        toks, n = self.toks, len(self.toks)
        while j < n:
            t = toks[j]
            if t.kind == "op" and t.text in ("(", "[") and self.pair[j] > j:
                j = self.pair[j] + 1
                continue
            if t.text == ";" or (t.kind == "op" and t.text == ")"):
                return n
            if t.kind == "id" and t.text.lower() == "union":
                j += 1
                if j < n and toks[j].text.lower() in ("all", "distinct"):
                    j += 1
                if j < n and toks[j].text == "(":
                    j += 1
                return j
            j += 1
        return n

    def nested(self, i):
        """SQL or JSON inside a string: "UPDATE ... SET deceased_display = 'X'", "{\"deceasedDisplay\":\"X\"}"."""
        t = self.toks[i]
        if self.depth >= 2 or not NAME_HINT.search(t.value):
            return
        if NESTED_SQL.match(t.value) or t.text.startswith("$"):
            lang = SQL
        elif t.value.lstrip()[:1] in ("{", "["):
            lang = C
        else:
            return
        inner = t.value if t.exact else unescape(t.value)
        sub = Code(inner, lang, self.depth + 1)
        for off in sub.analyze() | copy_violations(inner):
            self.found.add(t.vstart + off if t.exact else t.start)


# --- COPY ... FROM stdin (pg_dump), YAML, CSV --------------------------------------------------------------------------

COPY_HINT = re.compile(r"\bcopy\b.*\bfrom\s+stdin\b", re.IGNORECASE)
COPY = re.compile(r"^[ \t]*COPY\s+(?:ONLY\s+)?[\w.\"]+\s*\((?P<cols>[^)]*)\)\s*FROM\s+stdin\b(?P<opts>[^;\n]*);?[ \t]*$",
                  re.IGNORECASE | re.MULTILINE)
COPY_ESCAPES = {"b": "\b", "f": "\f", "n": "\n", "r": "\r", "t": "\t", "v": "\v", "\\": "\\"}


def copy_violations(text):
    found = set()
    if not COPY_HINT.search(text):
        return found
    for m in COPY.finditer(text):
        columns = [k for k, c in enumerate(m.group("cols").split(",")) if is_field_name(c.strip().strip('"'))]
        if not columns:
            continue
        opts = m.group("opts")
        as_csv = re.search(r"\bcsv\b", opts, re.IGNORECASE)
        d = re.search(r"\bdelimiter\s+(?:as\s+)?E?'(.)'", opts, re.IGNORECASE)
        delimiter = d.group(1) if d else ("," if as_csv else "\t")
        skip_header = bool(re.search(r"\bheader\b", opts, re.IGNORECASE))
        pos = m.end() + 1
        while pos < len(text):
            end = text.find("\n", pos)
            end = len(text) if end < 0 else end
            line = text[pos:end].rstrip("\r")
            if line == "\\.":
                break
            if skip_header:
                skip_header = False
            else:
                if as_csv:
                    fields = next(csv.reader([line], delimiter=delimiter), [])
                else:
                    fields = [None if f == "\\N" else re.sub(r"\\(.)", lambda e: COPY_ESCAPES.get(e.group(1), e.group(1)), f)
                              for f in line.split(delimiter)]
                if any(k < len(fields) and fields[k] is not None and not acceptable(fields[k]) for k in columns):
                    found.add(pos)
            pos = end + 1
    return found


YAML_KEY = r"(?:\"(?P<k1>[^\"\\\n]*)\"|'(?P<k2>[^'\n]*)'|(?P<k3>[^\s:#,\[\]{}\"'][^\s:,\[\]{}]*))"
YAML_BLOCK_KEY = re.compile(r"(?P<indent>[ \t]*(?:-[ \t]+)*)" + YAML_KEY + r"[ \t]*:(?=[ \t]|$)")
YAML_FLOW_KEY = re.compile(r"(?<=[{,])[ \t]*" + YAML_KEY + r"[ \t]*:(?=[ \t]|$|[\"'])")
YAML_BLOCK_SCALAR = re.compile(r"[|>][-+]?[1-9]?[-+]?[ \t]*(?:#.*)?$")


def yaml_key(m):
    return next(m.group(k) for k in ("k1", "k2", "k3") if m.group(k) is not None)


def indent_of(line):
    return len(line) - len(line.lstrip(" \t"))


def yaml_quoted(lines, starts, i, col):
    """Content and offset of the quoted scalar that starts at lines[i][col], possibly over several lines."""
    q, text, k = lines[i][col], "\n".join(lines[i:]), col + 1
    out = []
    while k < len(text):
        c = text[k]
        if q == "'" and text.startswith("''", k):
            out.append("'")
            k += 2
        elif q == '"' and c == "\\":
            out.append(text[k:k + 2])
            k += 2
        elif c == q:
            break
        else:
            out.append(c)
            k += 1
    return " ".join("".join(out).split()), starts[i] + col + 1


def yaml_plain(s):
    return re.split(r"[ \t]#", s, maxsplit=1)[0].strip()


def yaml_violations(text):
    lines = text.split("\n")
    starts = [0]
    for line in lines[:-1]:
        starts.append(starts[-1] + len(line) + 1)
    found, i, block_indent = set(), 0, None

    def check(value, offset):
        if value not in NULLS and not acceptable(value):
            found.add(offset)

    while i < len(lines):
        line = lines[i]
        if block_indent is not None:
            if not line.strip() or indent_of(line) > block_indent:
                i += 1
                continue
            block_indent = None
        m = YAML_BLOCK_KEY.match(line)
        if m and not line.lstrip().startswith("#"):
            key_col = len(m.group("indent"))
            rest = line[m.end():]
            s = rest.lstrip(" \t")
            col = m.end() + len(rest) - len(s)
            while s[:1] in ("!", "&"):
                parts = s.split(None, 1)
                tail = parts[1] if len(parts) > 1 else ""
                col += len(s) - len(tail)
                s = tail
            if YAML_BLOCK_SCALAR.match(s):
                block_indent = key_col
                if is_field_name(yaml_key(m)):
                    content = [(j, lines[j]) for j in range(i + 1, len(lines))]
                    body = []
                    for j, ln in content:
                        if ln.strip() and indent_of(ln) <= key_col:
                            break
                        body.append((j, ln))
                    nonblank = [(j, ln) for j, ln in body if ln.strip()]
                    if nonblank:
                        j, ln = nonblank[0]
                        check(" ".join(x.strip() for _, x in nonblank), starts[j] + indent_of(ln))
            elif is_field_name(yaml_key(m)):
                if s[:1] in ('"', "'"):
                    check(*yaml_quoted(lines, starts, i, col))
                elif not s or s.startswith("#"):
                    j = i + 1
                    while j < len(lines) and (not lines[j].strip() or lines[j].lstrip().startswith("#")):
                        j += 1
                    if j < len(lines) and indent_of(lines[j]) > key_col:
                        nxt = lines[j].lstrip(" \t")
                        if not (nxt.startswith(("- ", "-\t")) or nxt == "-" or YAML_BLOCK_KEY.match(lines[j])):
                            if nxt[:1] in ('"', "'"):
                                check(*yaml_quoted(lines, starts, j, indent_of(lines[j])))
                            elif nxt[:1] not in ("{", "[", "*", "|", ">"):
                                check(yaml_plain(nxt), starts[j] + indent_of(lines[j]))
                elif s[:1] not in ("{", "[", "*"):
                    check(yaml_plain(s), starts[i] + col)
        for f in YAML_FLOW_KEY.finditer(line):
            before = line[:f.start()]
            if before.count("{") <= before.count("}") or not is_field_name(yaml_key(f)):
                continue
            rest = line[f.end():]
            s = rest.lstrip(" \t")
            col = f.end() + len(rest) - len(s)
            if s[:1] in ('"', "'"):
                check(*yaml_quoted(lines, starts, i, col))
            elif s[:1] not in ("{", "[", "*", ",", "}", ""):
                check(yaml_plain(re.split(r"[,}\]]", s, maxsplit=1)[0]), starts[i] + col)
        i += 1
    return found


def table_violations(text, ext):
    """CSV or TSV: the values of the columns whose header is a field name."""
    header = text.split("\n", 1)[0]
    delimiter = "\t" if ext == ".tsv" else max((",", ";", "\t"), key=header.count)
    reader = csv.reader(io.StringIO(text, newline=""), delimiter=delimiter)
    columns = [k for k, h in enumerate(next(reader, [])) if is_field_name(h.strip())]
    starts = [0] + [m.end() for m in re.finditer("\n", text)]
    found, line = set(), reader.line_num
    for row in reader:
        first = line + 1
        line = reader.line_num
        if any(k < len(row) and row[k].strip() not in NULLS and not acceptable(row[k]) for k in columns):
            found.add(starts[min(first, len(starts)) - 1])
    return found


# --- Files -------------------------------------------------------------------------------------------------------------

SQL_EXTENSIONS = (".sql", ".dump", ".pgdump", ".psql")


def violations(text, path):
    """Offsets (in the NFC form of text, which keeps its lines) of the deceased names that break the rule."""
    text = unicodedata.normalize("NFC", text)
    if not NAME_HINT.search(text):
        return [], text
    ext = os.path.splitext(path)[1].lower()
    if ext in (".yaml", ".yml"):
        found = yaml_violations(text)
    elif ext in (".csv", ".tsv"):
        found = table_violations(text, ext)
    else:
        found = Code(text, SQL if ext in SQL_EXTENSIONS else C).analyze()
    return sorted(found | copy_violations(text)), text


def read_text(path):
    """(text, None), or (None, problem) when the file cannot be checked, or (None, None) when it is gone."""
    try:
        if os.path.getsize(path) > MAX_BYTES:
            return None, f"larger than {MAX_BYTES // 1_000_000} MB"
        with open(path, "rb") as f:
            data = f.read()
    except FileNotFoundError:
        return None, None
    except OSError:
        return None, "cannot be read"
    if b"\0" in data:
        return None, "binary or UTF-16 (NUL bytes)"
    try:
        return data.decode("utf-8"), None
    except UnicodeDecodeError:
        return None, "not UTF-8 text"


def walk(directory):
    for current, dirs, files in os.walk(directory):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for name in sorted(files):
            yield os.path.join(current, name)


def tree(base):
    return [(os.path.relpath(p, base).replace(os.sep, "/"), p) for p in walk(base)]


def repo_files(root):
    try:
        out = subprocess.run(
            ["git", "-C", root, "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
            check=True, capture_output=True,
        ).stdout.decode("utf-8", errors="surrogateescape")
        paths = sorted(set(p for p in out.split("\0") if p))
    except (OSError, subprocess.CalledProcessError):
        paths = [os.path.relpath(p, root) for p in walk(root)]
    return [(rel.replace(os.sep, "/"), os.path.join(root, rel)) for rel in paths]


def scan(files):
    """([(shown path, line)] of the violations, [(shown path, problem)] of the files that cannot be checked)."""
    found, problems = [], []
    for shown, path in files:
        text, problem = read_text(path)
        if problem:
            problems.append((shown, problem))
        if text is None:
            continue
        offsets, text = violations(text, path)
        if offsets:
            starts = [0] + [m.end() for m in re.finditer("\n", text)]
            found.extend((shown, bisect.bisect_right(starts, off)) for off in offsets)
    return found, problems


def report(found, problems):
    github = os.environ.get("GITHUB_ACTIONS") == "true"
    message = (f'deceased name not obviously fictitious (rule 5): start it with "{MARKER} " '
               "or use the anonymous formula")
    for path, line in found:
        print(f"{path}:{line}: {message}")
        if github:
            print(f"::error file={path},line={line}::{message}")
    for path, problem in problems:
        text = (f"cannot be checked for deceased names: {problem}. Test data must be UTF-8 text under "
                f"{MAX_BYTES // 1_000_000} MB (rule 5)")
        print(f"{path}: {text}")
        if github:
            print(f"::error file={path}::{text}")


def self_test(root):
    base = os.path.join(root, FIXTURES)
    errors = []

    passing = tree(os.path.join(base, "pass"))
    scoped = [f for f in passing if in_scope(f[0])]
    found, problems = scan(scoped)
    if not scoped:
        errors.append("pass/ holds no file inside the scope")
    errors += [f"pass/{p}:{line}: violation reported in a pass fixture" for p, line in found]
    errors += [f"pass/{p}: {problem}" for p, problem in problems]
    outside = [f for f in passing if not in_scope(f[0])]
    for shown, path in outside:
        if not scan([(shown, path)])[0]:
            errors.append(f"pass/{shown}: outside the scope, it must hold a form the check reports inside it, to show "
                          "that the scope excludes it")

    failing = tree(os.path.join(base, "fail"))
    expected = set()
    for shown, path in failing:
        if not in_scope(shown):
            errors.append(f"fail/{shown}: outside the scope, the check never reads it")
        lines = (read_text(path)[0] or "").split("\n")
        marked = {k + 1 for k, line in enumerate(lines) if UNMARKED_TEST_NAME in line}
        if not marked:
            errors.append(f"fail/{shown}: a fail fixture must hold at least one line with the unmarked test name")
        expected |= {(shown, k) for k in marked}
    found, problems = scan(failing)
    got = set(found)
    errors += [f"fail/{p}:{line}: violation not detected" for p, line in sorted(expected - got)]
    errors += [f"fail/{p}:{line}: violation reported on a line that has none" for p, line in sorted(got - expected)]
    errors += [f"fail/{p}: {problem}" for p, problem in problems]

    # Files that cannot be checked, generated rather than committed.
    samples = {
        "e2e/data/announcements-utf16.json": '{"deceasedDisplay": "Fictif Seize"}'.encode("utf-16"),
        "backend/src/main/resources/db/seed/V902__latin1.sql":
            "INSERT INTO announcement (deceased_display) VALUES ('Fictif Hélène');".encode("latin-1"),
        "backend/src/test/resources/announcement.bin": b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR",
        "infra/staging/oversized-dump.sql": b"-- " + b"x" * MAX_BYTES + b"\n",
        # Outside the scope: never read.
        "backend/src/main/resources/static/logo.png": b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR",
    }
    with tempfile.TemporaryDirectory() as tmp:
        for rel, data in samples.items():
            path = os.path.join(tmp, *rel.split("/"))
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "wb") as f:
                f.write(data)
        found, problems = scan([f for f in tree(tmp) if in_scope(f[0])])
    want, got_problems = {rel for rel in samples if in_scope(rel)}, {p for p, _ in problems}
    errors += [f"generated {p}: not reported as impossible to check" for p in sorted(want - got_problems)]
    errors += [f"generated {p}: reported although outside the scope" for p in sorted(got_problems - want)]
    errors += [f"generated {p}:{line}: unexpected violation" for p, line in found]

    for e in errors:
        print("FAIL " + e)
    if errors:
        return 1
    print(f"Self-test passed: {len(scoped)} pass fixtures without violation and {len(outside)} outside the scope, "
          f"{len(expected)} violations found in {len(failing)} fail fixtures and none elsewhere, "
          f"{len(want)} unreadable or oversized files rejected.")
    return 0


def main(argv):
    root, args = argv[1], argv[2:]
    if args == ["--self-test"]:
        return self_test(root)
    if any(a.startswith("-") for a in args):
        print("Usage: infra/ci/check-fictitious-names.sh [--self-test | PATH...]", file=sys.stderr)
        return 2
    if args:
        files = []
        for a in args:
            if not os.path.isdir(a):
                files.append((a, a))
                continue
            for p in walk(a):
                rel = os.path.relpath(os.path.abspath(p), root)
                if rel.startswith(".."):
                    rel = os.path.relpath(p, a)
                if in_scope(rel):
                    files.append((p, p))
    else:
        files = [f for f in repo_files(root) if in_scope(f[0])]
    found, problems = scan(files)
    report(found, problems)
    sys.stdout.flush()
    if found or problems:
        print(f"{len(found)} deceased name(s) not obviously fictitious and {len(problems)} file(s) that cannot be "
              f"checked, in {len(files)} files checked (header of infra/ci/check-fictitious-names.sh).",
              file=sys.stderr)
        return 1
    print(f"Fictitious names: OK ({len(files)} files checked{'' if args else ', those of the scope'}).")
    return 0


sys.exit(main(sys.argv))
PY
