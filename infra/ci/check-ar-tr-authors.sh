#!/usr/bin/env bash
# Authors of the Arabic and Turkish texts: ADR 0008, points 2 and 4, and amendment of 2026-10-29, point 4; M2-11 spec,
# section 7. Claude Code never writes Arabic or Turkish text: only human commits (the import of the human translations)
# add or change one.
#
# Each commit of the range whose message has a line "Co-Authored-By: Claude" (any case; a co-author at @anthropic.com
# counts too) is checked on the files it adds, modifies or renames under content/ and mobile/, against its parent (for
# a renamed file, under its old path). Four rules:
#
# TEXT       The Arabic and Turkish texts of these files, counted with their language, must not outnumber those of the
#            same files before the commit: no text is added or changed. A text may be removed, or moved between two
#            files the commit changes (the French text changed: a reviewed TR text of values-tr goes back to
#            translations.yaml as a draft), never copied nor duplicated. The texts are:
#            - content/**/*.yaml (or .yml) and mobile/**/translations.yaml (or .yml): every value under an "ar" or "tr"
#              key except its metadata (status, fr_hash, reviewed_by, reviewed_at, reviewer, date, and fr_sha256 of the
#              first mobile format): the "text" of the translation, a scalar or a list written directly under the key,
#              any other field;
#            - every XML file of a mobile/**/values-ar... or values-tr... directory (values-ar-rMA, values-b+tr+TR and
#              values-mcc...-ar too: Android and Compose Multiplatform read every XML file of a values directory): the
#              content of each <string> and <item> (plurals, string-array) as written, markup included, empty ones too,
#              and any other text node.
# REVIEWED   The same YAML files, content/ and mobile/ (ADR 0008, amendment of 2026-10-30): no AR or TR translation
#            becomes reviewed. Every entry whose status is neither a_traduire nor a_relire (a missing status included)
#            counts whole, with its status, reviewer (reviewed_by, reviewer), date (reviewed_at, date), fingerprint
#            (fr_hash) and, in content/, its text. Such entries may not outnumber those of the same files before the
#            commit: no status may become relu, no reviewer, date or fingerprint of a reviewed entry may change, and a
#            review may not pass to another text; a reviewed entry may be moved with its text (a key renamed, a step
#            moved), or go back to a_relire or a_traduire. Changing the text of a reviewed entry breaks TEXT and
#            REVIEWED both.
# SCRIPT     Every file under content/ and mobile/: no line with an Arabic-script code point, as is or as an escape
#            (\uXXXX, a UTF-16 surrogate pair, \UXXXXXXXX, \u{X}, &#xX;, &#N;), that the file did not already hold.
#            Lines are compared without their indentation: re-indenting, moving a line inside its file or renaming the
#            file is allowed. Wherever the line is: under fr, a label, a comment, code, a test. The blocks: U+0600-06FF,
#            0750-077F, 0870-08FF, FB50-FDFF, FE70-FEFE, 10E60-10E7F, 10EC0-10EFF, 1EC70-1ECBF, 1ED00-1ED4F and
#            1EE00-1EEFF (U+FEFF, the byte order mark, is not Arabic). A file name with such a code point counts too.
#            Turkish has no script of its own: TEXT is its only rule.
# UNREADABLE A file a rule cannot read is refused (the check cannot prove it adds no text): YAML or XML that cannot be
#            parsed, an XML file with a DOCTYPE, a text file (by its extension) that is neither UTF-8 nor UTF-16/32 with
#            a byte order mark. Binary files (images, fonts, jars) are skipped.
#
# A merge commit is compared with all its parents: what one of them already had is not new; only what the merge itself
# writes is checked. The trailer is the project's convention for the commits written with Claude Code, not a technical
# guarantee (ADR 0008, consequences).
# Not covered: Turkish text outside the TEXT files (a Turkish sentence under fr, in Kotlin code), Arabic built at run
# time (Char(0x627)) or percent-encoded in a URL, files outside content/ and mobile/ (web-admin and web-public: add
# them here when they arrive, ADR 0008 point 4).
#
# A violation is reported by commit, file and rule, never with the text (an Arabic-script code point of a file name is
# shown as "?"). It stays in the range until the history is rewritten: drop or rewrite the commit (rebase), then let a
# human commit, without the trailer, add the translation.
#
# Usage:
#   infra/ci/check-ar-tr-authors.sh BASE HEAD    commits of BASE..HEAD (content.yml, mobile.yml: the base of the pull
#                                                request, or the previous head of the branch on a push)
#   infra/ci/check-ar-tr-authors.sh --all HEAD   every commit reachable from HEAD (manual run, first push)
#   infra/ci/check-ar-tr-authors.sh --self-test  replays the cases of the M2-11 spec, section 8.4, and more, in a
#                                                throwaway git repository, with every YAML parser available
# Exit codes: 0 no violation; 1 violation or unreadable file; 2 wrong usage, unknown commit, shallow clone, or no YAML
# parser.
# Requires bash, git (2.32 or later), python3 (3.9 or later) and a YAML parser: PyYAML (Fedora python3-pyyaml, Debian
# and Ubuntu python3-yaml), else yq v4 (mikefarah, preinstalled on the GitHub ubuntu-latest runners).
# CHECK_AR_TR_PARSER=pyyaml or yq forces one.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

if ! command -v python3 >/dev/null 2>&1; then
    echo "check-ar-tr-authors: python3 is required." >&2
    exit 2
fi

# -I: isolated mode, no user site-packages nor PYTHON* variables (PyYAML comes from the system packages).
exec python3 -I - "$root" "$@" <<'PY'
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from collections import Counter

# A line "Co-Authored-By: Claude ..." in the message, any case, or a co-author at anthropic.com.
TRAILER = re.compile(r"^[ \t]*co-authored-by[ \t]*:[ \t]*(claude\b|.*@anthropic\.com\b)", re.IGNORECASE | re.MULTILINE)
ROOTS = ("content/", "mobile/")
CONTENT_YAML = re.compile(r"^content/.+\.ya?ml$")
TRANSLATIONS_YAML = re.compile(r"^mobile/(?:.+/)?translations\.ya?ml$")
# A values directory whose language is ar or tr: the language is the first qualifier after MCC and MNC, possibly in
# the BCP 47 form (b+tr+TR).
LANG_VALUES_XML = re.compile(r"^mobile/(?:.+/)?values-(?:mcc\d+-(?:mnc\d+-)?)?(?:b\+)?(?P<lang>ar|tr)(?:[-+_][^/]*)?/"
                             r"[^/]+\.xml$", re.IGNORECASE)
LANG_KEYS = ("ar", "tr")
METADATA_KEYS = ("status", "fr_hash", "fr_sha256", "reviewed_by", "reviewed_at", "reviewer", "date")
UNREVIEWED = ("a_traduire", "a_relire")
TEXT_SUFFIXES = (".yaml", ".yml", ".xml", ".json", ".kt", ".kts", ".java", ".swift", ".gradle", ".properties",
                 ".toml", ".pro", ".md", ".txt", ".csv", ".html", ".svg", ".js", ".ts")
ARABIC_RANGES = (
    (0x0600, 0x06FF),    # Arabic
    (0x0750, 0x077F),    # Arabic Supplement
    (0x0870, 0x08FF),    # Arabic Extended-B and Extended-A
    (0xFB50, 0xFDFF),    # Arabic Presentation Forms-A
    (0xFE70, 0xFEFE),    # Arabic Presentation Forms-B, without U+FEFF (byte order mark)
    (0x10E60, 0x10E7F),  # Rumi Numeral Symbols
    (0x10EC0, 0x10EFF),  # Arabic Extended-C
    (0x1EC70, 0x1ECBF),  # Indic Siyaq Numbers
    (0x1ED00, 0x1ED4F),  # Ottoman Siyaq Numbers
    (0x1EE00, 0x1EEFF),  # Arabic Mathematical Alphabetic Symbols
)
ARABIC = re.compile("[" + "".join(f"\\U{lo:08X}-\\U{hi:08X}" for lo, hi in ARABIC_RANGES) + "]")
ESCAPE = re.compile(r"\\u\{([0-9A-Fa-f]{1,6})\}|\\U([0-9A-Fa-f]{8})|\\u([0-9A-Fa-f]{4})(?:\\u([0-9A-Fa-f]{4}))?"
                    r"|&#[xX]([0-9A-Fa-f]{1,6});|&#([0-9]{1,7});")
MAX_NODES = 2_000_000  # an alias bomb is refused, not expanded
RULE = "ADR 0008, point 4"
MESSAGES = {
    "text": "adds or changes an Arabic or Turkish text",
    "reviewed": "marks an Arabic or Turkish translation as reviewed (status relu, or a new reviewer, date or "
                "fr_hash on a reviewed one)",
    "script": "adds a line, or a file name, with an Arabic-script character (or its escape)",
    "unreadable": "cannot be parsed or decoded, so the check cannot prove it adds no Arabic or Turkish text",
}


class ParseError(Exception):
    """A file that cannot be read. Carries no content: parser messages quote the faulty line."""


class UsageError(Exception):
    pass


class Pairs(list):
    """A YAML mapping as its list of (key, value) pairs: a duplicated key keeps both values."""


# ---------------------------------------------------------------------------------------------------------- parsers

class PyYamlParser:
    name = "PyYAML"

    def __init__(self):
        import yaml
        self.yaml = yaml

    def load(self, data):
        yaml = self.yaml
        budget = [MAX_NODES]

        # The node graph, not constructed objects: every scalar stays the string written in the file (YAML 1.1
        # resolution would turn "yes" into True), and a duplicated key keeps both values.
        def convert(node):
            budget[0] -= 1
            if budget[0] < 0:
                raise ParseError()
            if isinstance(node, yaml.MappingNode):
                return Pairs((convert(k), convert(v)) for k, v in node.value)
            if isinstance(node, yaml.SequenceNode):
                return [convert(x) for x in node.value]
            return node.value

        try:
            return [convert(doc) for doc in yaml.compose_all(data, Loader=yaml.SafeLoader)]
        except ParseError:
            raise
        except Exception:  # YAMLError, decoding errors, RecursionError (a recursive alias)
            raise ParseError() from None


class YqParser:
    name = "yq"

    def __init__(self, exe):
        self.exe = exe

    @staticmethod
    def find():
        exe = shutil.which("yq")
        if not exe:
            return None
        try:
            out = subprocess.run([exe, "--version"], capture_output=True, text=True, timeout=30).stdout
        except (OSError, subprocess.SubprocessError):
            return None
        # mikefarah's yq v4 only: the Python yq (a jq wrapper) has another syntax.
        if "mikefarah" in out and re.search(r"version v?4\.", out):
            return YqParser(exe)
        return None

    def load(self, data):
        try:
            r = subprocess.run([self.exe, "-o=json", "-I=0", "explode(.)", "-"], input=data, capture_output=True,
                               timeout=60)
        except (OSError, subprocess.SubprocessError):
            raise ParseError() from None
        if r.returncode != 0:
            raise ParseError()
        try:
            text = r.stdout.decode("utf-8")
            decoder = json.JSONDecoder(object_pairs_hook=Pairs)
            docs, i = [], 0
            while True:
                while i < len(text) and text[i].isspace():
                    i += 1
                if i == len(text):
                    return docs
                doc, i = decoder.raw_decode(text, i)
                docs.append(normalize(doc))
        except ValueError:
            raise ParseError() from None


def normalize(value):
    """JSON from yq: numbers and booleans back to strings, as the other parser keeps them."""
    if isinstance(value, Pairs):
        return Pairs((k, normalize(v)) for k, v in value)
    if isinstance(value, list):
        return [normalize(v) for v in value]
    if value is None or isinstance(value, str):
        return value
    return json.dumps(value)


def available_parsers():
    parsers = []
    try:
        parsers.append(PyYamlParser())
    except ImportError:
        pass
    yq = YqParser.find()
    if yq:
        parsers.append(yq)
    forced = os.environ.get("CHECK_AR_TR_PARSER", "").strip().lower()
    if forced:
        parsers = [p for p in parsers if p.name.lower() == forced]
        if not parsers:
            raise UsageError(f"CHECK_AR_TR_PARSER={forced}: that YAML parser is not available (pyyaml or yq).")
    if not parsers:
        raise UsageError("no YAML parser: install PyYAML (python3-pyyaml on Fedora, python3-yaml on Debian and "
                         "Ubuntu) or yq v4 (mikefarah).")
    return parsers


# ------------------------------------------------------------------------------------------------------- YAML texts

def scalars(value):
    if isinstance(value, Pairs):
        return [s for k, v in value for s in scalars(k) + scalars(v)]
    if isinstance(value, list):
        return [s for v in value for s in scalars(v)]
    return [value] if isinstance(value, str) and value != "" else []


def lang_entries(docs):
    """(language, value) of every "ar" or "tr" key, at any depth."""
    stack = list(docs)
    while stack:
        value = stack.pop()
        if isinstance(value, Pairs):
            for k, v in value:
                if k in LANG_KEYS:
                    yield k, v
                stack.append(k)
                stack.append(v)
        elif isinstance(value, list):
            stack.extend(value)


def yaml_texts(docs):
    """Every AR and TR text, as (language, text): what an "ar" or "tr" key holds, except its metadata."""
    found = Counter()
    for lang, value in lang_entries(docs):
        if isinstance(value, Pairs):
            for k, v in value:
                if k == "text":
                    found.update((lang, s) for s in scalars(v))
                elif not (isinstance(k, str) and k in METADATA_KEYS):
                    found.update((lang, s) for s in scalars(k) + scalars(v))
        else:
            found.update((lang, s) for s in scalars(value))
    return found


def freeze(value):
    if isinstance(value, Pairs):
        return ("map",) + tuple(sorted(((freeze(k), freeze(v)) for k, v in value), key=repr))
    if isinstance(value, list):
        return ("seq",) + tuple(freeze(v) for v in value)
    return value


def yaml_reviews(docs):
    """Every AR and TR translation whose status is neither a_traduire nor a_relire, whole: status, reviewer, date,
    fingerprint and, in content/, the reviewed text, so that a review cannot pass from one text to another."""
    found = Counter()
    for lang, value in lang_entries(docs):
        if not isinstance(value, Pairs):
            continue  # a scalar or a list under the key is a text (yaml_texts), not a review
        statuses = [v for k, v in value if k == "status"]
        if statuses and all(isinstance(s, str) and s.strip() in UNREVIEWED for s in statuses):
            continue
        found[(lang, freeze(value))] += 1
    return found


# ---------------------------------------------------------------------------------------- XML texts, Arabic script

def decode(data):
    """The text of a file: UTF-8 (a byte order mark is dropped), or UTF-16/32 with a byte order mark. None otherwise."""
    try:
        if data.startswith((b"\xff\xfe\x00\x00", b"\x00\x00\xfe\xff")):
            return data.decode("utf-32")
        if data.startswith((b"\xff\xfe", b"\xfe\xff")):
            return data.decode("utf-16")
        return data.decode("utf-8-sig")
    except (UnicodeDecodeError, ValueError):
        return None


def local_name(tag):
    return tag.rsplit("}", 1)[-1] if isinstance(tag, str) else ""


def xml_texts(data, lang):
    """Each <string> and <item> as written inside it (text and markup), empty ones included, and any other text
    node."""
    text = decode(data)
    # No DOCTYPE: Android resources have none, and an entity could hide a text or expand without end.
    if text is None or re.search(r"<!(DOCTYPE|ENTITY)", text, re.IGNORECASE):
        raise ParseError()
    try:
        root = ET.fromstring(data)
    except (ET.ParseError, ValueError):
        raise ParseError() from None
    found = Counter()

    def node(part):
        if part and part.strip():
            found[(lang, part.strip())] += 1

    def walk(element):
        if local_name(element.tag) in ("string", "item"):
            inner = (element.text or "") + "".join(ET.tostring(child, encoding="unicode") for child in element)
            found[(lang, inner)] += 1
            return
        node(element.text)
        for child in element:
            walk(child)
            node(child.tail)

    walk(root)
    return found


def in_arabic_ranges(cp):
    return any(lo <= cp <= hi for lo, hi in ARABIC_RANGES)


def arabic_script(line):
    """True when the line holds an Arabic-script code point, as is or as an escape."""
    if ARABIC.search(line):
        return True
    for m in ESCAPE.finditer(line):
        braced, long_form, high, low, hex_ref, dec_ref = m.groups()
        if high:
            first = int(high, 16)
            second = int(low, 16) if low else None
            if second is not None and 0xD800 <= first <= 0xDBFF and 0xDC00 <= second <= 0xDFFF:
                points = [0x10000 + ((first - 0xD800) << 10) + (second - 0xDC00)]
            else:
                points = [first] if second is None else [first, second]
        else:
            points = [int(braced or long_form or hex_ref, 16) if (braced or long_form or hex_ref) else int(dec_ref)]
        if any(in_arabic_ranges(p) for p in points):
            return True
    return False


def script_lines(data, path):
    """The lines with an Arabic-script code point, without their indentation."""
    text = decode(data)
    if text is None:
        if path.lower().endswith(TEXT_SUFFIXES):
            raise ParseError()
        return Counter()  # a binary file
    return Counter(line.strip() for line in text.splitlines() if arabic_script(line))


# -------------------------------------------------------------------------------------------------------------- git

class Git:
    def __init__(self, repo, env=None):
        self.repo = repo
        self.env = env

    def run(self, *args, check=True, data=None):
        r = subprocess.run(["git", "-C", self.repo, *args], input=data, capture_output=True, env=self.env)
        if check and r.returncode != 0:
            raise UsageError(f"git {args[0]} failed: {r.stderr.decode('utf-8', 'replace').strip()}")
        return r

    def out(self, *args):
        return self.run(*args).stdout.decode("utf-8", "replace")

    def commit_of(self, rev):
        if not rev or rev.startswith("-"):
            raise UsageError(f"not a commit: {rev!r}")
        r = self.run("rev-parse", "--verify", "--quiet", f"{rev}^{{commit}}", check=False)
        if r.returncode != 0:
            raise UsageError(f"unknown commit {rev}: is it fetched? actions/checkout needs fetch-depth: 0, and a "
                             "force-pushed base is no longer in the clone.")
        return r.stdout.decode().strip()

    def blob(self, commit, path):
        r = self.run("cat-file", "blob", f"{commit}:{path}", check=False)
        return r.stdout if r.returncode == 0 else None

    def changes(self, parent, commit):
        """Files under content/ and mobile/ that the commit adds, modifies or renames, compared with one parent:
        {new path: old path or None for a new file}. Deleted files are left out: removing a text is allowed."""
        out = self.run("diff", "--name-status", "-z", "-M", "--no-ext-diff", "--no-textconv", "--no-relative",
                       parent, commit, "--", *ROOTS).stdout
        tokens = [os.fsdecode(t) for t in out.split(b"\0")]
        result, i = {}, 0
        while i < len(tokens) and tokens[i]:
            status = tokens[i]
            if status[0] in "RC":
                old, new = tokens[i + 1], tokens[i + 2]
                i += 3
            else:
                old = new = tokens[i + 1]
                i += 2
            if status[0] == "D":
                continue
            result[new] = old if status[0] in "MRT" else None
        return result


# ------------------------------------------------------------------------------------------------------------ check

def rules_for(path, load):
    """(rule, extractor of the counted items of one version of the file) for each rule that applies to the path."""
    rules = []
    if CONTENT_YAML.match(path) or TRANSLATIONS_YAML.match(path):
        rules.append(("text", lambda data: yaml_texts(load(data))))
        rules.append(("reviewed", lambda data: yaml_reviews(load(data))))
    else:
        m = LANG_VALUES_XML.match(path)
        if m:
            lang = m.group("lang").lower()
            rules.append(("text", lambda data: xml_texts(data, lang)))
    rules.append(("script", lambda data: script_lines(data, path)))
    return rules


def check(git, revs, parser):
    """Returns (commits in the range, commits with the trailer, file versions compared, findings), the findings a
    sorted list of (commit, path, rule), rule one of the keys of MESSAGES."""
    if git.out("rev-parse", "--is-shallow-repository").strip() == "true":
        raise UsageError("shallow clone: the check reads every commit of the range and its parents. Fetch the whole "
                         "history (actions/checkout with fetch-depth: 0).")
    commits = git.out("rev-list", "--reverse", *revs).split()
    empty_tree = git.out("hash-object", "-t", "tree", os.devnull).strip()
    parsed = {}

    def load(data):
        if data not in parsed:
            try:
                parsed[data] = parser.load(data)
            except ParseError as e:
                parsed[data] = e
        if isinstance(parsed[data], ParseError):
            raise ParseError()
        return parsed[data]

    trailer_commits, compared, findings = 0, 0, set()
    for commit in commits:
        headers, _, message = git.out("cat-file", "commit", commit).partition("\n\n")
        if not TRAILER.search(message):
            continue
        trailer_commits += 1
        parents = [line.split()[1] for line in headers.splitlines() if line.startswith("parent ")] or [empty_tree]
        per_parent = [git.changes(p, commit) for p in parents]
        # A file equal to one parent's version only holds what that parent had.
        candidates = set(per_parent[0]).intersection(*per_parent[1:])
        # TEXT and REVIEWED count over all the files of the commit (a move between two of them is allowed); SCRIPT
        # file by file.
        totals = {"text": [Counter(), Counter()], "reviewed": [Counter(), Counter()]}
        per_file = []
        for path in sorted(candidates):
            compared += 1
            if ARABIC.search(path):
                findings.add((commit, path, "script"))
            data = git.blob(commit, path)
            olds = [git.blob(parent, changes[path]) for parent, changes in zip(parents, per_parent) if changes[path]]
            for rule, extract in rules_for(path, load):
                try:
                    if data is None:
                        raise ParseError()
                    after = extract(data)
                except ParseError:
                    findings.add((commit, path, "unreadable"))
                    continue
                before = Counter()
                for old in olds:
                    if old is None:
                        continue
                    try:
                        before |= extract(old)  # the most of each item that one parent had
                    except ParseError:
                        pass  # an unreadable earlier version has nothing to keep: stricter, never looser
                if rule == "script":
                    if after - before:
                        findings.add((commit, path, rule))
                else:
                    totals[rule][0].update(after)
                    totals[rule][1].update(before)
                    per_file.append((path, rule, after - before))
        for rule, (after, before) in totals.items():
            excess = after - before
            for path, file_rule, added in per_file:
                if file_rule == rule and any(item in excess for item in added):
                    findings.add((commit, path, rule))
    return len(commits), trailer_commits, compared, sorted(findings)


def shown(path):
    """The path as printed: no Arabic-script character, no control character."""
    return re.sub(r"[\x00-\x1f\x7f]", "?", ARABIC.sub("?", path))


def annotation(path, text):
    prop = path.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A").replace(":", "%3A").replace(",", "%2C")
    return f"::error file={prop}::{text.replace('%', '%25')}"


def report(results, parser, out):
    count, trailer_commits, compared, findings = results
    github = os.environ.get("GITHUB_ACTIONS") == "true"
    for commit, path, rule in findings:
        text = f"commit {commit[:12]} carries the trailer Co-Authored-By: Claude and {MESSAGES[rule]} ({RULE})"
        print(f"{shown(path)}: {text}", file=out)
        if github:
            print(annotation(shown(path), text), file=out)
    if findings:
        print(f"{len(findings)} finding(s) in {count} commit(s). Only a human commit (the import of the human "
              "translations) adds or changes an Arabic or Turkish text, or marks one as reviewed: rewrite the reported "
              "commit (rebase) so that it leaves them unchanged. Header of infra/ci/check-ar-tr-authors.sh.", file=out)
        return 1
    print(f"AR/TR authors: OK ({count} commit(s), {trailer_commits} with the trailer Co-Authored-By: Claude, "
          f"{compared} file version(s) compared under content/ and mobile/, parser {parser.name}).", file=out)
    return 0


def revisions(git, args):
    if len(args) == 2 and args[0] == "--all":
        return [git.commit_of(args[1])]
    if len(args) == 2 and not any(a.startswith("-") for a in args):
        return [f"{git.commit_of(args[0])}..{git.commit_of(args[1])}"]
    raise UsageError("usage: infra/ci/check-ar-tr-authors.sh BASE HEAD | --all HEAD | --self-test")


def run(git, args, parser, out, err):
    try:
        results = check(git, revisions(git, args), parser)
    except UsageError as e:
        print(f"check-ar-tr-authors: {e}", file=err)
        return 2
    return report(results, parser, out)


# -------------------------------------------------------------------------------------------------------- self-test

SECRET = "Fictif-Secret"  # in every AR and TR placeholder: must never reach the output
CHECKLIST = "content/checklists/bxl-inhumation.yaml"
HASH = "0123456789abcdef"
OTHER_HASH = "fedcba9876543210"

# Fictitious placeholders in French, never Arabic or Turkish (ADR 0008, point 2: not even in tests).
BASE_YAML = f"""\
region: BRUSSELS
steps:
  - id: etape-fictive
    title:
      fr: Fictif titre de l'étape
      nl: {{ status: a_traduire }}
      ar: {{ status: a_traduire }}
      tr:
        status: relu
        text: {SECRET}-TR-1 texte d'un relecteur humain
        fr_hash: {HASH}
        reviewed_by: traducteur natif TR, agence Fictif
        reviewed_at: 2026-10-28
"""
DIRECTORY_FILE = "content/directory/cemeteries/cimetiere-fictif.yaml"
DIRECTORY_YAML = "key: cimetiere-fictif\nname:\n  fr: Cimetière Fictif\n"
AR_TRANSLATION = "      ar: { status: a_traduire }\n"
TR_TRANSLATION = (f"      tr:\n        status: relu\n        text: {SECRET}-TR-1 texte d'un relecteur humain\n"
                  f"        fr_hash: {HASH}\n        reviewed_by: traducteur natif TR, agence Fictif\n"
                  f"        reviewed_at: 2026-10-28\n")

# The mobile files: the statuses of mobile/shared with an AR draft and a reviewed TR translation, whose text lives in
# values-tr/strings.xml; an empty values-ar/strings.xml; the statuses of mobile/androidApp.
SHARED_TR = "mobile/shared/translations.yaml"
APP_TR = "mobile/androidApp/translations.yaml"
RES = "mobile/shared/src/commonMain/composeResources"
VALUES_FR = f"{RES}/values/strings.xml"
VALUES_AR = f"{RES}/values-ar/strings.xml"
VALUES_TR = f"{RES}/values-tr/strings.xml"
KOTLIN = "mobile/shared/src/commonMain/kotlin/be/mazipro/janaza"
KOTLIN_HUMAN = "mobile/shared/src/commonTest/kotlin/FictifDigitsTest.kt"
AR_DRAFT = f"    ar:\n      status: a_relire\n      text: {SECRET}-AR-M1 brouillon d'un traducteur\n      fr_hash: {HASH}\n"
TR_REVIEWED = (f"    tr:\n      status: relu\n      reviewer: traducteur natif TR, agence Fictif\n      date: 2026-10-28\n"
               f"      fr_hash: {HASH}\n")
SHARED_TR_YAML = f"""\
# Fictif: statuses of the UI strings of mobile/shared
keys:
  entry_title:
    nl: {{status: a_traduire}}
{AR_DRAFT}{TR_REVIEWED}  entry_intro:
    nl: {{status: a_traduire}}
    ar: {{status: a_traduire}}
    tr: {{status: a_traduire}}
"""
APP_TR_YAML = "keys:\n  app_name:\n    nl: {status: a_traduire}\n    ar: {status: a_traduire}\n    tr: {status: a_traduire}\n"
TR_STRING = f'<string name="entry_title">{SECRET}-TR-M1 texte relu</string>'
TR_PLURALS = (f'<plurals name="steps"><item quantity="one">{SECRET}-TR-P1 étape</item>'
              f'<item quantity="other">{SECRET}-TR-P2 étapes</item></plurals>')


def resources(*lines):
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Fictif -->\n<resources>\n'
            + "".join(f"    {line}\n" for line in lines) + "</resources>\n")


VALUES_FR_XML = resources('<string name="entry_title">Fictif titre</string>',
                          '<string name="entry_intro">Fictif introduction</string>')

# Arabic-script code points of the SCRIPT cases, built at run time and written only into the throwaway repository:
# digits, punctuation and isolated marks, never a word.
AR_COMMA = chr(0x060C)      # Arabic
AR_DIGIT = chr(0x0660)      # Arabic
AR_MARK = chr(0x08F0)       # Arabic Extended-A
AR_PAREN = chr(0xFD3E)      # Arabic Presentation Forms-A
AR_FORM_B = chr(0xFE70)     # Arabic Presentation Forms-B
KOTLIN_HUMAN_TEXT = (f'// Fictif test of the digits\nclass FictifDigitsTest {{\n    val digits = "{AR_DIGIT}" // Fictif\n'
                     f'\n    fun fictif() = Unit\n}}\n')


def ar_text(n):
    return (f"      ar:\n        status: a_relire\n        text: {SECRET}-AR-{n} texte d'un traducteur\n"
            f"        fr_hash: {HASH}\n")


class Sandbox:
    def __init__(self, tmp):
        self.dir = os.path.join(tmp, "repo")
        os.makedirs(self.dir)
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        env.update(HOME=tmp, XDG_CONFIG_HOME=tmp, GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull, LC_ALL="C",
                   GIT_AUTHOR_NAME="Auteur Fictif", GIT_AUTHOR_EMAIL="auteur@example.invalid",
                   GIT_COMMITTER_NAME="Auteur Fictif", GIT_COMMITTER_EMAIL="auteur@example.invalid")
        self.git = Git(self.dir, env)
        self.git.run("init", "-q", "-b", "main")
        self.git.run("config", "commit.gpgsign", "false")

    def full(self, path):
        return os.path.join(self.dir, *path.split("/"))

    def write_bytes(self, path, data):
        os.makedirs(os.path.dirname(self.full(path)), exist_ok=True)
        with open(self.full(path), "wb") as f:
            f.write(data)

    def write(self, path, text):
        self.write_bytes(path, text.encode("utf-8"))

    def read(self, path):
        with open(self.full(path), encoding="utf-8") as f:
            return f.read()

    def edit(self, path, old, new):
        text = self.read(path)
        if text.count(old) != 1:
            raise AssertionError(f"self-test fixture: {old!r} not once in {path}")
        self.write(path, text.replace(old, new, 1))

    def move(self, old, new):
        os.makedirs(os.path.dirname(self.full(new)), exist_ok=True)
        self.git.run("mv", old, new)

    def commit(self, subject, trailer=None):
        self.git.run("add", "-A")
        args = ["commit", "-q", "--allow-empty", "-m", subject]
        if trailer:
            args += ["-m", trailer]
        self.git.run(*args)
        return self.git.out("rev-parse", "HEAD").strip()

    def start(self, branch, at):
        self.git.run("checkout", "-q", "-B", branch, at)


CLAUDE = "Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>"


def build_cases(box, base):
    """Each case: (name, arguments of the script, expected findings as a set of (commit, path, rule)). Cases of the
    M2-11 spec, section 8.4, first."""
    cases = []

    def case(name, expected=(), args=None):
        head = box.git.out("rev-parse", "HEAD").strip()
        cases.append((name, args or [base, head], set(expected)))

    # ---- content/: TEXT
    box.start("ar-added-with-trailer", base)
    box.edit(CHECKLIST, AR_TRANSLATION, ar_text(1))
    c = box.commit("content(bxl): add an AR text", CLAUDE)
    case("trailer, AR text added: refused", {(c, CHECKLIST, "text")})
    case("--all from the same head: refused", {(c, CHECKLIST, "text")}, args=["--all", c])

    box.start("ar-added-without-trailer", base)
    box.edit(CHECKLIST, AR_TRANSLATION, ar_text(1))
    box.commit("content(bxl): import the AR translation")
    case("no trailer, AR text added: allowed")

    box.start("fr-nl-with-trailer", base)
    box.edit(CHECKLIST, "fr: Fictif titre de l'étape", "fr: Fictif nouveau titre")
    box.edit(CHECKLIST, "nl: { status: a_traduire }",
             f"nl: {{ status: a_relire, text: Fictif brouillon NL, fr_hash: {HASH} }}")
    box.commit("content(bxl): change the FR and NL texts", CLAUDE)
    case("trailer, FR and NL only: allowed")

    box.start("a-traduire-with-trailer", base)
    box.write(CHECKLIST, box.read(CHECKLIST) + "  - id: etape-fictive-2\n    title:\n      fr: Fictif autre étape\n"
              "      nl: { status: a_traduire }\n      ar: { status: a_traduire }\n      tr: { status: a_traduire }\n")
    box.commit("content(bxl): add a step to translate", CLAUDE)
    case("trailer, { status: a_traduire } created: allowed")

    box.start("tr-hash-with-trailer", base)
    box.edit(CHECKLIST, "status: relu", "status: a_relire")
    box.edit(CHECKLIST, f"fr_hash: {HASH}", "fr_hash: fedcba9876543210")
    box.edit(CHECKLIST, "        reviewed_by: traducteur natif TR, agence Fictif\n        reviewed_at: 2026-10-28\n", "")
    box.commit("content(bxl): the FR changed, the TR translation is to review", CLAUDE)
    case("trailer, status and fr_hash of a TR translation only: allowed")

    box.start("tr-changed-with-trailer", base)
    box.write(DIRECTORY_FILE, DIRECTORY_YAML + "# Fictif\n")
    box.commit("content(directory): human change before")
    box.edit(CHECKLIST, f"{SECRET}-TR-1 texte", f"{SECRET}-TR-1 texte retouché")
    c = box.commit("content(bxl): reword the TR text", CLAUDE)
    box.write(DIRECTORY_FILE, DIRECTORY_YAML)
    box.commit("content(directory): human change after")
    case("trailer, text of a reviewed TR translation changed: refused, that commit only",
         {(c, CHECKLIST, "text"), (c, CHECKLIST, "reviewed")})

    box.start("lowercase-trailer", base)
    box.edit(CHECKLIST, f"{SECRET}-TR-1 texte", f"{SECRET}-TR-2 texte")
    c = box.commit("content(bxl): reword", "co-authored-by: claude <noreply@anthropic.com>")
    case("trailer in lower case: refused", {(c, CHECKLIST, "text"), (c, CHECKLIST, "reviewed")})

    box.start("tr-removed-with-trailer", base)
    text = box.read(CHECKLIST)
    box.write(CHECKLIST, text[:text.index("      tr:\n")] + "      tr: { status: a_traduire }\n")
    box.commit("content(bxl): the TR text no longer applies", CLAUDE)
    case("trailer, TR text removed: allowed")

    box.start("renamed-with-trailer", base)
    box.move(CHECKLIST, "content/checklists/bxl-autre.yaml")
    box.edit("content/checklists/bxl-autre.yaml", "region: BRUSSELS", "region: BRUSSELS # Fictif")
    box.commit("content(bxl): rename the checklist", CLAUDE)
    case("trailer, file with a human TR text renamed: allowed")

    box.start("copied-with-trailer", base)
    box.write("content/checklists/wal-inhumation.yaml", box.read(CHECKLIST).replace("BRUSSELS", "WALLONIA"))
    c = box.commit("content(wal): start from the Brussels checklist", CLAUDE)
    case("trailer, reviewed human TR text copied into a new file: refused",
         {(c, "content/checklists/wal-inhumation.yaml", "text"), (c, "content/checklists/wal-inhumation.yaml", "reviewed")})

    box.start("moved-with-trailer", base)
    box.write("content/checklists/wal-inhumation.yaml", box.read(CHECKLIST).replace("BRUSSELS", "WALLONIA"))
    box.edit(CHECKLIST, TR_TRANSLATION, "      tr: { status: a_traduire }\n")
    box.commit("content(wal): move the step and its TR text to Wallonia", CLAUDE)
    case("trailer, human TR text moved to another file: allowed")

    box.start("tr-moved-to-ar-with-trailer", base)
    box.edit(CHECKLIST, TR_TRANSLATION, "      tr: { status: a_traduire }\n")
    box.edit(CHECKLIST, AR_TRANSLATION, f"      ar: {{ status: a_relire, text: {SECRET}-TR-1 texte d'un relecteur "
                                        f"humain, fr_hash: {HASH} }}\n")
    c = box.commit("content(bxl): wrong language", CLAUDE)
    case("trailer, TR text moved under ar: refused (texts are counted by language)", {(c, CHECKLIST, "text")})

    box.start("yml-with-trailer", base)
    box.write("content/schema/examples/fictif.yml", f"text:\n  fr: Fictif\n  tr: {{ text: {SECRET}-TR-3 }}\n")
    c = box.commit("content(schema): example", CLAUDE)
    case("trailer, TR text without a status in a .yml file: refused (a missing status counts as reviewed)",
         {(c, "content/schema/examples/fictif.yml", "text"), (c, "content/schema/examples/fictif.yml", "reviewed")})

    box.start("duplicate-key-with-trailer", base)
    box.edit(CHECKLIST, "      tr:\n", f"      tr: {{ status: a_relire, text: {SECRET}-TR-4, fr_hash: {HASH} }}\n      tr:\n")
    c = box.commit("content(bxl): duplicated key", CLAUDE)
    case("trailer, TR text hidden behind a duplicated key: refused", {(c, CHECKLIST, "text")})

    box.start("unreadable-with-trailer", base)
    box.write(CHECKLIST, box.read(CHECKLIST) + f"  - [{SECRET}-unclosed\n")
    c = box.commit("content(bxl): broken YAML", CLAUDE)
    case("trailer, YAML that cannot be parsed: refused", {(c, CHECKLIST, "unreadable")})

    box.start("scalar-with-trailer", base)
    box.edit(CHECKLIST, AR_TRANSLATION, f"      ar: {SECRET}-AR-8 texte écrit sans statut\n")
    c = box.commit("content(bxl): AR text written without its mapping", CLAUDE)
    case("trailer, AR text written directly under ar: refused", {(c, CHECKLIST, "text")})

    box.start("other-field-with-trailer", base)
    box.edit(CHECKLIST, AR_TRANSLATION, f"      ar: {{ status: a_traduire, brouillon: {SECRET}-AR-9 }}\n")
    c = box.commit("content(bxl): AR text in another field", CLAUDE)
    case("trailer, AR text in a field other than text: refused", {(c, CHECKLIST, "text")})

    # Merges: a text one parent already had is not new; what the merge itself writes is checked.
    box.start("human-translation", base)
    box.edit(CHECKLIST, AR_TRANSLATION, ar_text(6))
    human = box.commit("content(bxl): import the AR translation")
    box.start("merge-with-trailer", base)
    box.write(DIRECTORY_FILE, DIRECTORY_YAML + "# Fictif\n")
    box.commit("content(directory): change", CLAUDE)
    box.git.run("merge", "-q", "--no-ff", "-m", "Merge the human translation", "-m", CLAUDE, human)
    case("trailer on a merge that brings a human AR text: allowed")

    # The merged file differs from both parents: the AR text comes from the second one.
    box.start("merge-same-file-with-trailer", base)
    box.edit(CHECKLIST, "region: BRUSSELS", "region: BRUSSELS # Fictif")
    box.commit("content(bxl): change", CLAUDE)
    box.git.run("merge", "-q", "--no-ff", "-m", "Merge the human translation", "-m", CLAUDE, human)
    case("trailer on a merge that combines a human AR text and another change of its file: allowed")

    box.start("merge-writing-with-trailer", base)
    box.write(DIRECTORY_FILE, DIRECTORY_YAML + "# Fictif\n")
    box.commit("content(directory): change", CLAUDE)
    box.git.run("merge", "-q", "--no-ff", "--no-commit", human)
    box.edit(CHECKLIST, f"{SECRET}-AR-6 texte", f"{SECRET}-AR-7 texte")
    c = box.commit("Merge the human translation, reworded", CLAUDE)
    case("trailer on a merge that changes the AR text: refused", {(c, CHECKLIST, "text")})

    # Both parents hold the TR text once: the merge may keep it once, not twice.
    box.start("merge-duplicating-with-trailer", base)
    box.write(DIRECTORY_FILE, DIRECTORY_YAML + "# Fictif\n")
    box.commit("content(directory): change", CLAUDE)
    box.git.run("merge", "-q", "--no-ff", "--no-commit", human)
    box.write(CHECKLIST, box.read(CHECKLIST) + "  - id: etape-fictive-2\n    title:\n      fr: Fictif autre étape\n"
              "      nl: { status: a_traduire }\n      ar: { status: a_traduire }\n" + TR_TRANSLATION)
    c = box.commit("Merge the human translation, TR text duplicated", CLAUDE)
    case("trailer on a merge that duplicates a reviewed TR text both parents had: refused",
         {(c, CHECKLIST, "text"), (c, CHECKLIST, "reviewed")})

    # ---- content/: REVIEWED (ADR 0008, amendment of 2026-10-30): only a human records a review.
    box.start("content-ar-flipped", human)
    box.edit(CHECKLIST, "        status: a_relire\n", "        status: relu\n")
    box.edit(CHECKLIST, f"{SECRET}-AR-6 texte d'un traducteur\n        fr_hash: {HASH}\n",
             f"{SECRET}-AR-6 texte d'un traducteur\n        fr_hash: {HASH}\n"
             "        reviewed_by: traducteur natif AR, agence Fictif\n        reviewed_at: 2026-10-30\n")
    c = box.commit("content(bxl): the AR translation is reviewed", CLAUDE)
    case("content, trailer, human AR draft marked relu: refused", {(c, CHECKLIST, "reviewed")})

    box.start("content-ar-flipped-without-trailer", human)
    box.edit(CHECKLIST, "        status: a_relire\n", "        status: relu\n")
    box.edit(CHECKLIST, f"{SECRET}-AR-6 texte d'un traducteur\n        fr_hash: {HASH}\n",
             f"{SECRET}-AR-6 texte d'un traducteur\n        fr_hash: {HASH}\n"
             "        reviewed_by: traducteur natif AR, agence Fictif\n        reviewed_at: 2026-10-30\n")
    box.commit("content(bxl): record the AR review")
    case("content, no trailer, human AR draft marked relu: allowed")

    box.start("content-reviewer-changed", base)
    box.edit(CHECKLIST, "reviewed_by: traducteur natif TR, agence Fictif", "reviewed_by: traducteur natif TR, agence Fictif 2")
    c = box.commit("content(bxl): reviewer", CLAUDE)
    case("content, trailer, reviewer of a reviewed TR translation changed: refused", {(c, CHECKLIST, "reviewed")})

    box.start("content-reviewed-at-changed", base)
    box.edit(CHECKLIST, "reviewed_at: 2026-10-28", "reviewed_at: 2026-10-30")
    c = box.commit("content(bxl): review date", CLAUDE)
    case("content, trailer, date of a reviewed TR translation changed: refused", {(c, CHECKLIST, "reviewed")})

    box.start("content-hash-kept-relu", base)
    box.edit(CHECKLIST, "fr: Fictif titre de l'étape", "fr: Fictif nouveau titre")
    box.edit(CHECKLIST, f"fr_hash: {HASH}", "fr_hash: fedcba9876543210")
    c = box.commit("content(bxl): new FR title, fingerprint updated", CLAUDE)
    case("content, trailer, FR changed and fr_hash of a relu TR translation updated: refused",
         {(c, CHECKLIST, "reviewed")})

    box.start("content-relu-created", base)
    box.edit(CHECKLIST, AR_TRANSLATION, f"      ar:\n        status: relu\n        text: {SECRET}-AR-R1 texte\n"
                                        f"        fr_hash: {HASH}\n        reviewed_by: traducteur natif AR, agence Fictif\n"
                                        "        reviewed_at: 2026-10-30\n")
    c = box.commit("content(bxl): reviewed AR text", CLAUDE)
    case("content, trailer, reviewed AR translation written from a_traduire: refused",
         {(c, CHECKLIST, "text"), (c, CHECKLIST, "reviewed")})

    # Two steps with the same FR text: the review of the first may not pass to the human draft of the second.
    box.start("content-review-swapped", base)
    box.write(CHECKLIST, box.read(CHECKLIST) + "  - id: etape-fictive-2\n    title:\n      fr: Fictif titre de l'étape\n"
              "      nl: { status: a_traduire }\n      ar: { status: a_traduire }\n"
              f"      tr:\n        status: a_relire\n        text: {SECRET}-TR-Y brouillon humain\n        fr_hash: {HASH}\n")
    box.commit("content(bxl): import a TR draft")
    box.edit(CHECKLIST, f"        status: a_relire\n        text: {SECRET}-TR-Y brouillon humain\n        fr_hash: {HASH}\n",
             f"        status: relu\n        text: {SECRET}-TR-Y brouillon humain\n        fr_hash: {HASH}\n"
             "        reviewed_by: traducteur natif TR, agence Fictif\n        reviewed_at: 2026-10-28\n")
    box.edit(CHECKLIST, TR_TRANSLATION, f"      tr:\n        status: a_relire\n        text: {SECRET}-TR-1 texte d'un "
                                        f"relecteur humain\n        fr_hash: {HASH}\n")
    c = box.commit("content(bxl): swap the reviews", CLAUDE)
    case("content, trailer, review moved from one TR text to another with the same FR text: refused",
         {(c, CHECKLIST, "reviewed")})

    # ---- mobile/: TEXT in the XML resources of ar and tr
    box.start("mobile-tr-xml-changed", base)
    box.edit(VALUES_TR, f"{SECRET}-TR-M1 texte relu", f"{SECRET}-TR-M1 texte retouché")
    c = box.commit("feat(mobile): reword the TR string", CLAUDE)
    case("mobile, trailer, TR string of values-tr changed: refused", {(c, VALUES_TR, "text")})

    box.start("mobile-tr-xml-changed-without-trailer", base)
    box.edit(VALUES_TR, f"{SECRET}-TR-M1 texte relu", f"{SECRET}-TR-M1 texte retouché")
    box.commit("feat(mobile): import the TR strings")
    case("mobile, no trailer, TR string of values-tr changed: allowed")

    box.start("mobile-ar-xml-added", base)
    box.write(VALUES_AR, resources(f'<string name="entry_intro">{SECRET}-AR-M2 texte</string>'))
    c = box.commit("feat(mobile): AR string", CLAUDE)
    case("mobile, trailer, string added to values-ar: refused", {(c, VALUES_AR, "text")})

    for path in (f"{RES}/values-ar-rMA/strings.xml", "mobile/androidApp/src/main/res/values-b+tr+TR/strings.xml",
                 "mobile/androidApp/src/main/res/values-mcc206-tr/strings.xml", f"{RES}/values-tr/announcements.xml"):
        box.start("mobile-qualifier-" + re.sub(r"[^a-z0-9]", "-", path.lower()), base)
        box.write(path, resources(f'<string name="entry_intro">{SECRET}-M3 texte</string>'))
        c = box.commit("feat(mobile): string with a qualifier", CLAUDE)
        case(f"mobile, trailer, string added to {path.split('/', 1)[1]}: refused", {(c, path, "text")})

    box.start("mobile-tr-plurals-changed", base)
    box.edit(VALUES_TR, f"{SECRET}-TR-P2 étapes", f"{SECRET}-TR-P3 étapes")
    c = box.commit("feat(mobile): plural", CLAUDE)
    case("mobile, trailer, plurals item of values-tr changed: refused", {(c, VALUES_TR, "text")})

    box.start("mobile-tr-array-added", base)
    box.edit(VALUES_TR, "</resources>", f'    <string-array name="lieux"><item>{SECRET}-TR-A1</item></string-array>\n'
                                        "</resources>")
    c = box.commit("feat(mobile): array", CLAUDE)
    case("mobile, trailer, string-array item added to values-tr: refused", {(c, VALUES_TR, "text")})

    box.start("mobile-tr-markup-changed", base)
    box.edit(VALUES_TR, f"{SECRET}-TR-M1 texte relu", f"{SECRET}-TR-M1 <b>texte</b> relu")
    c = box.commit("feat(mobile): bold", CLAUDE)
    case("mobile, trailer, markup added inside a TR string: refused", {(c, VALUES_TR, "text")})

    box.start("mobile-tr-empty-added", base)
    box.edit(VALUES_TR, "</resources>", '    <string name="entry_intro"></string>\n</resources>')
    c = box.commit("feat(mobile): empty string", CLAUDE)
    case("mobile, trailer, empty string added to values-tr: refused", {(c, VALUES_TR, "text")})

    box.start("mobile-tr-duplicated", base)
    box.edit(VALUES_TR, "</resources>", f'    {TR_STRING.replace("entry_title", "entry_intro")}\n</resources>')
    c = box.commit("feat(mobile): same TR text for another key", CLAUDE)
    case("mobile, trailer, TR text duplicated under another key: refused", {(c, VALUES_TR, "text")})

    box.start("mobile-tr-removed", base)
    box.edit(VALUES_TR, f"    {TR_STRING}\n", "")
    box.edit(VALUES_TR, "<!-- Fictif -->", "<!-- Fictif, relu seulement -->")
    box.edit(SHARED_TR, TR_REVIEWED, "    tr: {status: a_traduire}\n")
    box.commit("feat(mobile): the TR string no longer applies", CLAUDE)
    case("mobile, trailer, TR string removed and comment changed: allowed")

    box.start("mobile-nl-added", base)
    box.write(f"{RES}/values-nl/strings.xml", resources('<string name="entry_title">Fictif titel</string>'))
    box.commit("feat(mobile): NL string", CLAUDE)
    case("mobile, trailer, string added to values-nl: allowed")

    box.start("mobile-tr-xml-broken", base)
    box.edit(VALUES_TR, "</resources>", f"<string>{SECRET}-unclosed\n</resources>")
    c = box.commit("feat(mobile): broken XML", CLAUDE)
    case("mobile, trailer, values-tr XML that cannot be parsed: refused", {(c, VALUES_TR, "unreadable")})

    box.start("mobile-tr-xml-doctype", base)
    box.write(VALUES_TR, '<?xml version="1.0" encoding="utf-8"?>\n'
                         f'<!DOCTYPE resources [<!ENTITY t "{SECRET}-TR-E1">]>\n'
                         f'<resources>\n    {TR_STRING}\n    <string name="entry_intro">&t;</string>\n</resources>\n')
    c = box.commit("feat(mobile): entity", CLAUDE)
    case("mobile, trailer, values-tr XML with a DOCTYPE: refused", {(c, VALUES_TR, "unreadable")})

    # ---- mobile/: TEXT and REVIEWED in translations.yaml
    box.start("mobile-ar-draft-changed", base)
    box.edit(SHARED_TR, f"{SECRET}-AR-M1 brouillon", f"{SECRET}-AR-M9 brouillon")
    c = box.commit("feat(mobile): reword the AR draft", CLAUDE)
    case("mobile, trailer, AR draft of translations.yaml changed: refused", {(c, SHARED_TR, "text")})

    box.start("mobile-app-tr-draft-added", base)
    box.edit(APP_TR, "tr: {status: a_traduire}", f"tr: {{status: a_relire, text: {SECRET}-TR-M3, fr_hash: {HASH}}}")
    c = box.commit("feat(mobile): TR draft", CLAUDE)
    case("mobile, trailer, TR draft added to androidApp/translations.yaml: refused", {(c, APP_TR, "text")})

    box.start("mobile-tr-other-field", base)
    box.edit(SHARED_TR, "    tr: {status: a_traduire}\n", f"    tr: {{status: a_traduire, brouillon: {SECRET}-TR-M4}}\n")
    c = box.commit("feat(mobile): TR text in another field", CLAUDE)
    case("mobile, trailer, TR text in a field other than text: refused", {(c, SHARED_TR, "text")})

    box.start("mobile-ar-flipped", base)
    box.edit(SHARED_TR, "status: a_relire", "status: relu")
    c = box.commit("feat(mobile): AR reviewed", CLAUDE)
    case("mobile, trailer, AR draft marked relu: refused", {(c, SHARED_TR, "reviewed")})

    box.start("mobile-ar-published", base)
    box.edit(SHARED_TR, AR_DRAFT, "    ar:\n      status: relu\n      reviewer: traducteur natif AR, agence Fictif\n"
                                  f"      date: 2026-10-29\n      fr_hash: {HASH}\n")
    box.write(VALUES_AR, resources(f'<string name="entry_title">{SECRET}-AR-M1 brouillon d\'un traducteur</string>'))
    c = box.commit("feat(mobile): publish the AR draft", CLAUDE)
    case("mobile, trailer, AR draft marked relu and moved to values-ar: refused", {(c, SHARED_TR, "reviewed")})

    box.start("mobile-tr-reviewer-changed", base)
    box.edit(SHARED_TR, "reviewer: traducteur natif TR, agence Fictif", "reviewer: traducteur natif TR, agence Fictif 2")
    c = box.commit("feat(mobile): reviewer", CLAUDE)
    case("mobile, trailer, reviewer of a reviewed TR translation changed: refused", {(c, SHARED_TR, "reviewed")})

    box.start("mobile-tr-hash-kept-relu", base)
    box.edit(SHARED_TR, f"date: 2026-10-28\n      fr_hash: {HASH}", f"date: 2026-10-28\n      fr_hash: {OTHER_HASH}")
    box.edit(VALUES_FR, "Fictif titre", "Fictif nouveau titre")
    c = box.commit("feat(mobile): new FR title", CLAUDE)
    case("mobile, trailer, FR changed and fr_hash of a relu TR translation updated: refused",
         {(c, SHARED_TR, "reviewed")})

    box.start("mobile-tr-back-to-draft", base)
    box.edit(SHARED_TR, TR_REVIEWED, f"    tr:\n      status: a_relire\n      text: {SECRET}-TR-M1 texte relu\n"
                                     f"      fr_hash: {OTHER_HASH}\n")
    box.edit(VALUES_TR, f"    {TR_STRING}\n", "")
    box.edit(VALUES_FR, "Fictif titre", "Fictif nouveau titre")
    box.commit("feat(mobile): new FR title, the TR translation is to review", CLAUDE)
    case("mobile, trailer, FR changed and the TR text moved back to a draft: allowed")

    box.start("mobile-tr-back-to-draft-copied", base)
    box.edit(SHARED_TR, TR_REVIEWED, f"    tr:\n      status: a_relire\n      text: {SECRET}-TR-M1 texte relu\n"
                                     f"      fr_hash: {OTHER_HASH}\n")
    box.edit(VALUES_FR, "Fictif titre", "Fictif nouveau titre")
    c = box.commit("feat(mobile): new FR title, TR text copied", CLAUDE)
    case("mobile, trailer, TR text copied (kept in values-tr) into a draft: refused", {(c, SHARED_TR, "text")})

    box.start("mobile-key-renamed", base)
    box.edit(SHARED_TR, "  entry_title:", "  entry_heading:")
    box.edit(VALUES_TR, 'name="entry_title"', 'name="entry_heading"')
    box.edit(VALUES_FR, 'name="entry_title"', 'name="entry_heading"')
    box.commit("refactor(mobile): rename a key", CLAUDE)
    case("mobile, trailer, key renamed with its TR string and statuses: allowed")

    box.start("mobile-key-added", base)
    box.edit(SHARED_TR, "  entry_intro:", "  entry_outro:\n    nl: {status: a_relire, text: Fictif brouillon NL, "
                                          f"fr_hash: {HASH}}}\n    ar: {{status: a_traduire}}\n"
                                          "    tr: {status: a_traduire}\n  entry_intro:")
    box.edit(VALUES_FR, "</resources>", '    <string name="entry_outro">Fictif fin</string>\n</resources>')
    box.commit("feat(mobile): new key to translate", CLAUDE)
    case("mobile, trailer, new key with an NL draft and AR and TR a_traduire: allowed")

    # ---- SCRIPT: Arabic-script code points, wherever they are
    box.start("script-under-fr", base)
    box.edit(CHECKLIST, "fr: Fictif titre de l'étape", f"fr: Fictif titre{AR_COMMA} de l'étape")
    c = box.commit("content(bxl): FR title", CLAUDE)
    case("script, trailer, Arabic-script character under fr: refused", {(c, CHECKLIST, "script")})

    box.start("script-under-fr-without-trailer", base)
    box.edit(CHECKLIST, "fr: Fictif titre de l'étape", f"fr: Fictif titre{AR_COMMA} de l'étape")
    box.commit("content(bxl): FR title")
    case("script, no trailer, Arabic-script character under fr: allowed")

    box.start("script-label", base)
    box.write(DIRECTORY_FILE, DIRECTORY_YAML + f"source:\n  label: Fictif registre {AR_DIGIT}\n")
    c = box.commit("content(directory): source", CLAUDE)
    case("script, trailer, Arabic-script digit in a label: refused", {(c, DIRECTORY_FILE, "script")})

    box.start("script-yaml-comment", base)
    box.write(CHECKLIST, box.read(CHECKLIST) + f"# Fictif {AR_MARK}\n")
    c = box.commit("content(bxl): comment", CLAUDE)
    case("script, trailer, Arabic-script mark in a YAML comment: refused", {(c, CHECKLIST, "script")})

    box.start("script-yaml-escape", base)
    box.edit(CHECKLIST, "fr: Fictif titre de l'étape", 'fr: "Fictif titre \\U0001EE00"')
    c = box.commit("content(bxl): escaped", CLAUDE)
    case("script, trailer, \\U escape of an Arabic-script code point in YAML: refused", {(c, CHECKLIST, "script")})

    box.start("script-translations-comment", base)
    box.edit(SHARED_TR, "# Fictif:", f"# Fictif{AR_FORM_B}:")
    c = box.commit("feat(mobile): comment", CLAUDE)
    case("script, trailer, Arabic-script character in a comment of translations.yaml: refused",
         {(c, SHARED_TR, "script")})

    box.start("script-kotlin", base)
    box.write(f"{KOTLIN}/Fictif.kt", f'package be.mazipro.janaza\n\nval fictif = "{AR_PAREN}"\n')
    box.write(f"{KOTLIN}/Fictif2.kt", 'package be.mazipro.janaza\n\nval fictif2 = "\\u060c"\n')
    box.write(f"{KOTLIN}/Fictif3.kt", 'package be.mazipro.janaza\n\nval fictif3 = "\\uD83B\\uDE00"\n')
    box.write("mobile/iosApp/Fictif.swift", 'let fictif = "\\u{6F0}"\n')
    c = box.commit("feat(mobile): constants", CLAUDE)
    case("script, trailer, Arabic-script character, \\u escape, surrogate pair and \\u{} escape in code: refused",
         {(c, f"{KOTLIN}/Fictif.kt", "script"), (c, f"{KOTLIN}/Fictif2.kt", "script"),
          (c, f"{KOTLIN}/Fictif3.kt", "script"), (c, "mobile/iosApp/Fictif.swift", "script")})

    box.start("script-xml-reference", base)
    box.edit(VALUES_FR, "Fictif introduction", "Fictif introduction&#x60C;")
    box.write(f"{RES}/values/extra.xml", resources('<string name="extra">Fictif &#1632;</string>'))
    c = box.commit("feat(mobile): FR strings", CLAUDE)
    case("script, trailer, XML character references in the French strings: refused",
         {(c, VALUES_FR, "script"), (c, f"{RES}/values/extra.xml", "script")})

    box.start("script-utf16", base)
    box.write_bytes(f"{RES}/values/utf16.xml",
                    resources(f'<string name="utf16">Fictif {AR_DIGIT}</string>')
                    .replace('encoding="utf-8"', 'encoding="utf-16"').encode("utf-16"))
    c = box.commit("feat(mobile): UTF-16 strings", CLAUDE)
    case("script, trailer, Arabic-script character in a UTF-16 file: refused", {(c, f"{RES}/values/utf16.xml", "script")})

    box.start("script-file-name", base)
    box.write(f"{KOTLIN}/Fictif{AR_DIGIT}.kt", "package be.mazipro.janaza\n")
    c = box.commit("feat(mobile): file name", CLAUDE)
    case("script, trailer, Arabic-script character in a file name: refused", {(c, f"{KOTLIN}/Fictif{AR_DIGIT}.kt", "script")})

    box.start("script-moved-reindented", base)
    box.move(KOTLIN_HUMAN, "mobile/shared/src/commonTest/kotlin/digits/FictifDigitsTest.kt")
    box.edit("mobile/shared/src/commonTest/kotlin/digits/FictifDigitsTest.kt", "    val digits", "        val digits")
    box.commit("test(mobile): move the human test", CLAUDE)
    case("script, trailer, human line with an Arabic-script digit re-indented and its file renamed: allowed")

    box.start("script-copied", base)
    box.write(f"{KOTLIN}/Copie.kt", "package be.mazipro.janaza\n\n" + KOTLIN_HUMAN_TEXT.split("\n")[2] + "\n")
    c = box.commit("feat(mobile): copy the digits", CLAUDE)
    case("script, trailer, human line with an Arabic-script digit copied into another file: refused",
         {(c, f"{KOTLIN}/Copie.kt", "script")})

    box.start("script-outside-scope", base)
    box.write("docs/fictif.md", f"Fictif {AR_COMMA}\n")
    box.commit("docs: note", CLAUDE)
    case("script, trailer, Arabic-script character outside content/ and mobile/: not this check's scope")

    box.start("script-binary", base)
    box.write_bytes("mobile/androidApp/screenshots/fictif.png",
                    b"\x89PNG\r\n\x1a\n\x00\x00Fictif " + AR_COMMA.encode("utf-8") + b"\xff\x00")
    box.commit("test(mobile): screenshot", CLAUDE)
    case("script, trailer, binary file: skipped")

    box.start("script-undecodable-text", base)
    box.write_bytes(f"{KOTLIN}/Broken.kt", b'package be.mazipro.janaza\n\nval s = "\xff\xfe"\n')
    c = box.commit("feat(mobile): bytes", CLAUDE)
    case("script, trailer, Kotlin file that is not UTF-8: refused", {(c, f"{KOTLIN}/Broken.kt", "unreadable")})

    box.start("script-byte-order-mark", base)
    box.write(f"{KOTLIN}/Bom.kt", "\ufeffpackage be.mazipro.janaza\n\n// Fictif\ufeffmilieu\n")
    box.commit("feat(mobile): byte order mark", CLAUDE)
    case("script, trailer, byte order mark (U+FEFF): allowed")

    box.start("script-human-line", base)
    box.edit(KOTLIN_HUMAN, "    fun fictif() = Unit\n", f'    fun fictif() = Unit\n    val more = "{AR_DIGIT}{AR_DIGIT}"\n')
    human_line = box.commit("test(mobile): more digits")
    box.start("script-merge-with-trailer", base)
    box.edit(KOTLIN_HUMAN, "// Fictif test of the digits", "// Fictif test of the Latin digits")
    box.commit("test(mobile): comment", CLAUDE)
    box.git.run("merge", "-q", "--no-ff", "-m", "Merge the human test", "-m", CLAUDE, human_line)
    case("script, trailer on a merge that brings a human line with Arabic-script digits into a changed file: allowed")
    return cases


def range_errors():
    """The detection, code point by code point, at both ends of every block and just outside it, in every form."""
    errors = []

    def forms(cp):
        out = [("as is", chr(cp)), ("\\U", f"\\U{cp:08X}"), ("\\u{}", f"\\u{{{cp:x}}}"), ("&#x;", f"&#x{cp:X};"),
               ("&#;", f"&#{cp};")]
        if cp <= 0xFFFF:
            out.append(("\\u", f"\\u{cp:04x}"))
        else:
            high, low = 0xD800 + ((cp - 0x10000) >> 10), 0xDC00 + ((cp - 0x10000) & 0x3FF)
            out.append(("surrogates", f"\\u{high:04X}\\u{low:04x}"))
        return out

    for lo, hi in ARABIC_RANGES:
        for cp in (lo, hi):
            for form, line in forms(cp):
                if not arabic_script(f"Fictif {line} Fictif"):
                    errors.append(f"U+{cp:04X} ({form}) not detected")
        for cp in (lo - 1, hi + 1):
            if not in_arabic_ranges(cp):
                for form, line in forms(cp):
                    if arabic_script(f"Fictif {line} Fictif"):
                        errors.append(f"U+{cp:04X} ({form}) detected, outside the Arabic blocks")
    # The blocks of the review, inside those of the check.
    for lo, hi in ((0x0600, 0x06FF), (0x0750, 0x077F), (0x08A0, 0x08FF), (0xFB50, 0xFDFF), (0xFE70, 0xFEFE)):
        if not all(in_arabic_ranges(cp) for cp in range(lo, hi + 1)):
            errors.append(f"U+{lo:04X}-{hi:04X} not wholly covered")
    for text in ("\ufeff", "\\ufeff", "Fictif \\u0041 &#65; &#x41; \\uD83B", "Ä é ç ğ ş ı İ"):
        if arabic_script(text):
            errors.append(f"false positive on {text.encode('unicode_escape').decode()}")
    return errors


def self_test():
    errors, runs = range_errors(), 0
    parsers = available_parsers()
    with tempfile.TemporaryDirectory(prefix="check-ar-tr-authors-") as tmp:
        box = Sandbox(tmp)
        box.write(CHECKLIST, BASE_YAML)
        box.write(DIRECTORY_FILE, DIRECTORY_YAML)
        box.write(SHARED_TR, SHARED_TR_YAML)
        box.write(APP_TR, APP_TR_YAML)
        box.write(VALUES_FR, VALUES_FR_XML)
        box.write(VALUES_AR, resources())
        box.write(VALUES_TR, resources(TR_STRING, TR_PLURALS))
        box.write(KOTLIN_HUMAN, KOTLIN_HUMAN_TEXT)
        base = box.commit("content: human base with reviewed TR texts")
        cases = build_cases(box, base)

        shallow = os.path.join(tmp, "shallow")
        subprocess.run(["git", "clone", "-q", "--depth", "1", "--branch", "ar-added-with-trailer",
                        f"file://{box.dir}", shallow], check=True, env=box.git.env, capture_output=True)
        usage_errors = [
            (box.git, ["0" * 40, "HEAD"], "unknown commit"),
            (box.git, ["--base", "HEAD"], "usage:"),
            (box.git, ["HEAD"], "usage:"),
            (box.git, ["--all"], "usage:"),
            (Git(shallow, box.git.env), ["--all", "HEAD"], "shallow clone"),
        ]

        for parser in parsers:
            for name, args, expected in cases:
                runs += 1
                label = f"[{parser.name}] {name}"
                findings = check(box.git, revisions(box.git, args), parser)[3]
                if set(findings) != expected:
                    errors.append(f"{label}: findings {sorted((c[:7], p, r) for c, p, r in findings)}, expected "
                                  f"{sorted((c[:7], p, r) for c, p, r in expected)}"
                                  .encode("ascii", "backslashreplace").decode())
                out = io.StringIO()
                code = run(box.git, args, parser, out, out)
                if code != (1 if expected else 0):
                    errors.append(f"{label}: exit code {code}")
                if SECRET in out.getvalue() or arabic_script(out.getvalue()):
                    errors.append(f"{label}: a text or an Arabic-script character reached the output")

            # Exit 2, with the reason, and nothing checked.
            for git, args, reason in usage_errors:
                runs += 1
                err = io.StringIO()
                code = run(git, args, parser, io.StringIO(), err)
                if code != 2 or reason not in err.getvalue():
                    errors.append(f"[{parser.name}] arguments {args}: exit code {code}, expected 2 and {reason!r}")

    for e in errors:
        print("FAIL " + e)
    if errors:
        return 1
    print(f"Self-test passed: {len(cases)} cases and {len(usage_errors)} usage errors with "
          f"{', '.join(p.name for p in parsers)} ({runs} runs), the Arabic blocks at both ends in 6 forms, no text in "
          "the output.")
    return 0


def main(argv):
    root, args = argv[1], argv[2:]
    try:
        if args == ["--self-test"]:
            return self_test()
        if args in (["-h"], ["--help"]):
            print("Usage: infra/ci/check-ar-tr-authors.sh BASE HEAD | --all HEAD | --self-test")
            return 0
        parser = available_parsers()[0]
    except UsageError as e:
        print(f"check-ar-tr-authors: {e}", file=sys.stderr)
        return 2
    return run(Git(root), args, parser, sys.stdout, sys.stderr)


sys.exit(main(sys.argv))
PY
