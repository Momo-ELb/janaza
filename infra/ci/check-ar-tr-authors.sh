#!/usr/bin/env bash
# Authors of the Arabic and Turkish texts of the content: ADR 0008, point 4 and amendment of 2026-10-29, point 4;
# M2-11 spec, section 7. Claude Code never writes Arabic or Turkish text: only human commits (the import of the human
# translations) add or change one.
#
# RULE  For each commit of the range whose message has a line "Co-Authored-By: Claude" (any case; a co-author at
#       @anthropic.com counts too), and for each content/**/*.yaml (or .yml) file the commit adds, modifies or renames,
#       the set of texts under an "ar" or "tr" key, after the commit, must be a subset of the same set before it (in the
#       parent; for a renamed file, under its old path). A text is the "text" value of the translation mapping
#       (ar: { status, text, fr_hash, ... }); a scalar or a list written directly under "ar" or "tr" counts too.
#   Allowed in such a commit: create { status: a_traduire }, change the status, fr_hash, reviewed_by or reviewed_at of
#   an AR or TR translation without touching its text, remove or move a text inside its file, change FR and NL.
#   Refused: add or change an AR or TR text, copy one into another file, or commit a content YAML file that cannot be
#   parsed (the check cannot prove it adds no text). A merge commit is compared with all its parents: a text that one
#   of them already had is not new; only what the merge itself writes is checked.
#   The trailer is the project's convention for the commits written with Claude Code, not a technical guarantee
#   (ADR 0008, consequences). Out of scope: files outside content/ (the UI translations.yaml files, ADR 0008, point 3).
#
# A violation is reported by commit and file, never with the text. It stays in the range until the history is
# rewritten: drop or rewrite the commit (rebase), then let a human commit, without the trailer, add the translation.
#
# Usage:
#   infra/ci/check-ar-tr-authors.sh BASE HEAD    commits of BASE..HEAD (content.yml: the base of the pull request, or
#                                                the previous head of the branch on a push)
#   infra/ci/check-ar-tr-authors.sh --all HEAD   every commit reachable from HEAD (manual run, first push)
#   infra/ci/check-ar-tr-authors.sh --self-test  replays the cases of the M2-11 spec, section 8.4, and more, in a
#                                                throwaway git repository, with every YAML parser available
# Exit codes: 0 no violation; 1 violation or unreadable YAML; 2 wrong usage, unknown commit, shallow clone, or no
# YAML parser.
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

# A line "Co-Authored-By: Claude ..." in the message, any case, or a co-author at anthropic.com.
TRAILER = re.compile(r"^[ \t]*co-authored-by[ \t]*:[ \t]*(claude\b|.*@anthropic\.com\b)", re.IGNORECASE | re.MULTILINE)
CONTENT_FILE = re.compile(r"^content/.+\.ya?ml$")
LANG_KEYS = ("ar", "tr")
MAX_NODES = 2_000_000  # an alias bomb is refused, not expanded
RULE = "ADR 0008, point 4"


class ParseError(Exception):
    """A YAML file that cannot be read. Carries no content: parser messages quote the faulty line."""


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


# ------------------------------------------------------------------------------------------------------------ texts

def scalars(value):
    if isinstance(value, Pairs):
        found = set()
        for k, v in value:
            found |= scalars(k) | scalars(v)
        return found
    if isinstance(value, list):
        found = set()
        for v in value:
            found |= scalars(v)
        return found
    return {value} if isinstance(value, str) and value != "" else set()


def lang_texts(docs):
    """Every text under an "ar" or "tr" key, anywhere in the documents."""
    found = set()
    stack = list(docs)
    while stack:
        value = stack.pop()
        if isinstance(value, Pairs):
            for k, v in value:
                if k in LANG_KEYS:
                    if isinstance(v, Pairs):
                        for tk, tv in v:
                            if tk == "text":
                                found |= scalars(tv)
                    else:
                        found |= scalars(v)
                stack.append(k)
                stack.append(v)
        elif isinstance(value, list):
            stack.extend(value)
    return found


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
        """Content YAML files the commit adds, modifies or renames, compared with one parent: {new path: old path or
        None for a new file}. Deleted files are left out: removing a text is allowed."""
        out = self.run("diff", "--name-status", "-z", "-M", "--no-ext-diff", "--no-textconv", parent, commit, "--",
                       "content/").stdout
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
            if status[0] == "D" or not CONTENT_FILE.match(new):
                continue
            result[new] = old if status[0] in "MRT" else None
        return result


# ------------------------------------------------------------------------------------------------------------ check

def check(git, revs, parser):
    """Returns (commits in the range, commits with the trailer, files compared, violations, unreadable), the last two
    as sorted lists of (commit, path)."""
    if git.out("rev-parse", "--is-shallow-repository").strip() == "true":
        raise UsageError("shallow clone: the check reads every commit of the range and its parents. Fetch the whole "
                         "history (actions/checkout with fetch-depth: 0).")
    commits = git.out("rev-list", "--reverse", *revs).split()
    empty_tree = git.out("hash-object", "-t", "tree", os.devnull).strip()
    trailer_commits, compared, violations, unreadable = 0, 0, [], []
    for commit in commits:
        headers, _, message = git.out("cat-file", "commit", commit).partition("\n\n")
        if not TRAILER.search(message):
            continue
        trailer_commits += 1
        parents = [line.split()[1] for line in headers.splitlines() if line.startswith("parent ")] or [empty_tree]
        per_parent = [git.changes(p, commit) for p in parents]
        # A file equal to one parent's version only holds texts that parent had.
        candidates = set(per_parent[0]).intersection(*per_parent[1:])
        for path in sorted(candidates):
            compared += 1
            data = git.blob(commit, path)
            try:
                if data is None:
                    raise ParseError()
                after = lang_texts(parser.load(data))
            except ParseError:
                unreadable.append((commit, path))
                continue
            before = set()
            for parent, changes in zip(parents, per_parent):
                old = changes[path]
                old_data = git.blob(parent, old) if old else None
                if old_data is None:
                    continue
                try:
                    before |= lang_texts(parser.load(old_data))
                except ParseError:
                    pass  # an unreadable earlier version has no text to keep: stricter, never looser
            if after - before:
                violations.append((commit, path))
    return len(commits), trailer_commits, compared, violations, unreadable


def report(results, parser, out):
    count, trailer_commits, compared, violations, unreadable = results
    github = os.environ.get("GITHUB_ACTIONS") == "true"
    for commit, path in violations:
        text = (f"commit {commit[:12]} adds or changes an Arabic or Turkish text and carries the trailer "
                f"Co-Authored-By: Claude ({RULE})")
        print(f"{path}: {text}", file=out)
        if github:
            print(f"::error file={path}::{text}", file=out)
    for commit, path in unreadable:
        text = (f"commit {commit[:12]} carries the trailer Co-Authored-By: Claude and this YAML file cannot be "
                f"parsed: the check cannot prove it adds no Arabic or Turkish text ({RULE})")
        print(f"{path}: {text}", file=out)
        if github:
            print(f"::error file={path}::{text}", file=out)
    if violations or unreadable:
        print(f"{len(violations)} file(s) with an Arabic or Turkish text written in a commit with the trailer "
              f"Co-Authored-By: Claude, {len(unreadable)} unreadable, in {count} commit(s). Only a human commit "
              "(the import of the human translations) adds or changes these texts: rewrite the reported commit "
              "(rebase) so that it leaves them unchanged. Header of infra/ci/check-ar-tr-authors.sh.", file=out)
        return 1
    print(f"AR/TR authors: OK ({count} commit(s), {trailer_commits} with the trailer Co-Authored-By: Claude, "
          f"{compared} content file version(s) compared, parser {parser.name}).", file=out)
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

    def write(self, path, text):
        full = os.path.join(self.dir, *path.split("/"))
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "w", encoding="utf-8") as f:
            f.write(text)

    def read(self, path):
        with open(os.path.join(self.dir, *path.split("/")), encoding="utf-8") as f:
            return f.read()

    def edit(self, path, old, new):
        text = self.read(path)
        if old not in text:
            raise AssertionError(f"self-test fixture: {old!r} not in {path}")
        self.write(path, text.replace(old, new, 1))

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
    """Each case: (name, arguments of the script, expected violations, expected unreadable), the expectations as sets
    of (commit, path). Cases of the M2-11 spec, section 8.4, first."""
    cases = []

    def case(name, expected=(), unreadable=(), args=None):
        head = box.git.out("rev-parse", "HEAD").strip()
        cases.append((name, args or [base, head], set(expected), set(unreadable)))

    box.start("ar-added-with-trailer", base)
    box.edit(CHECKLIST, AR_TRANSLATION, ar_text(1))
    c = box.commit("content(bxl): add an AR text", CLAUDE)
    case("trailer, AR text added: refused", {(c, CHECKLIST)})
    case("--all from the same head: refused", {(c, CHECKLIST)}, args=["--all", c])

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
    case("trailer, existing TR text changed: refused, that commit only", {(c, CHECKLIST)})

    box.start("lowercase-trailer", base)
    box.edit(CHECKLIST, f"{SECRET}-TR-1 texte", f"{SECRET}-TR-2 texte")
    c = box.commit("content(bxl): reword", "co-authored-by: claude <noreply@anthropic.com>")
    case("trailer in lower case: refused", {(c, CHECKLIST)})

    box.start("tr-removed-with-trailer", base)
    text = box.read(CHECKLIST)
    box.write(CHECKLIST, text[:text.index("      tr:\n")] + "      tr: { status: a_traduire }\n")
    box.commit("content(bxl): the TR text no longer applies", CLAUDE)
    case("trailer, TR text removed: allowed")

    box.start("renamed-with-trailer", base)
    box.git.run("mv", CHECKLIST, "content/checklists/bxl-autre.yaml")
    box.edit("content/checklists/bxl-autre.yaml", "region: BRUSSELS", "region: BRUSSELS # Fictif")
    box.commit("content(bxl): rename the checklist", CLAUDE)
    case("trailer, file with a human TR text renamed: allowed")

    box.start("copied-with-trailer", base)
    box.write("content/checklists/wal-inhumation.yaml", box.read(CHECKLIST).replace("BRUSSELS", "WALLONIA"))
    c = box.commit("content(wal): start from the Brussels checklist", CLAUDE)
    case("trailer, human TR text copied into a new file: refused", {(c, "content/checklists/wal-inhumation.yaml")})

    box.start("yml-with-trailer", base)
    box.write("content/schema/examples/fictif.yml", f"text:\n  fr: Fictif\n  tr: {{ text: {SECRET}-TR-3 }}\n")
    c = box.commit("content(schema): example", CLAUDE)
    case("trailer, TR text in a .yml file: refused", {(c, "content/schema/examples/fictif.yml")})

    box.start("duplicate-key-with-trailer", base)
    box.edit(CHECKLIST, "      tr:\n", f"      tr: {{ status: a_relire, text: {SECRET}-TR-4, fr_hash: {HASH} }}\n      tr:\n")
    c = box.commit("content(bxl): duplicated key", CLAUDE)
    case("trailer, TR text hidden behind a duplicated key: refused", {(c, CHECKLIST)})

    box.start("unreadable-with-trailer", base)
    box.write(CHECKLIST, box.read(CHECKLIST) + f"  - [{SECRET}-unclosed\n")
    c = box.commit("content(bxl): broken YAML", CLAUDE)
    case("trailer, YAML that cannot be parsed: refused", unreadable={(c, CHECKLIST)})

    box.start("scalar-with-trailer", base)
    box.edit(CHECKLIST, AR_TRANSLATION, f"      ar: {SECRET}-AR-8 texte écrit sans statut\n")
    c = box.commit("content(bxl): AR text written without its mapping", CLAUDE)
    case("trailer, AR text written directly under ar: refused", {(c, CHECKLIST)})

    box.start("outside-content-with-trailer", base)
    box.write("mobile/shared/translations.yaml", f"key:\n  ar: {{ status: a_relire, text: {SECRET}-AR-5 }}\n")
    box.commit("feat(mobile): strings", CLAUDE)
    case("trailer, AR text outside content/: not this check's scope")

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
    case("trailer on a merge that changes the AR text: refused", {(c, CHECKLIST)})
    return cases


def self_test():
    errors, runs = [], 0
    parsers = available_parsers()
    with tempfile.TemporaryDirectory(prefix="check-ar-tr-authors-") as tmp:
        box = Sandbox(tmp)
        box.write(CHECKLIST, BASE_YAML)
        box.write(DIRECTORY_FILE, DIRECTORY_YAML)
        base = box.commit("content: human base with a reviewed TR text")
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
            for name, args, expected, expected_unreadable in cases:
                runs += 1
                label = f"[{parser.name}] {name}"
                _, _, _, violations, unreadable = check(box.git, revisions(box.git, args), parser)
                if set(violations) != expected:
                    errors.append(f"{label}: violations {sorted(violations)}, expected {sorted(expected)}")
                if set(unreadable) != expected_unreadable:
                    errors.append(f"{label}: unreadable {sorted(unreadable)}, expected {sorted(expected_unreadable)}")
                out = io.StringIO()
                code = run(box.git, args, parser, out, out)
                if code != (1 if expected or expected_unreadable else 0):
                    errors.append(f"{label}: exit code {code}")
                if SECRET in out.getvalue():
                    errors.append(f"{label}: a text reached the output")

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
          f"{', '.join(p.name for p in parsers)} ({runs} runs), no text in the output.")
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
