#!/usr/bin/env python3
"""Generate the "What's new" entry for a release from its CHANGELOG section.

    scripts/whatsnew_from_changelog.py X.Y.Z               # from "## [X.Y.Z] - date"
    scripts/whatsnew_from_changelog.py X.Y.Z --unreleased  # from "## [Unreleased]", keyed X.Y.Z
    scripts/whatsnew_from_changelog.py --unreleased --dry-run   # preview only, writes nothing
    scripts/whatsnew_from_changelog.py X.Y.Z --silent      # release without a popup

Headlines are the bold-titled top-level bullets (``- **Title:** text``; ``*`` bullets work too)
under ``### Added`` and ``### Changed``, in that order, at most 6. Every Added/Changed bullet must
have a bold title: a plain bullet there is an error (add a ``**Title:**``, or mark it
``<!-- whatsnew: skip -->`` to leave it out on purpose), so nothing user-facing is dropped silently
and no title is guessed. A bullet containing ``<!-- whatsnew: skip -->`` is never picked; one
containing ``<!-- whatsnew: headline -->`` is always picked (from any subsection, e.g. a big fix
under ``### Fixed``) and goes first. ``### Fixed`` bullets may stay plain.

Writes, between ``whatsnew:begin X.Y.Z`` / ``whatsnew:end X.Y.Z`` markers (re-running replaces them,
including any hand edits):
  * the WhatsNewEntry in app/src/main/java/com/fearmikey/hearthremote/ui/whatsnew/WhatsNew.kt,
    newest version first, with an icon picked by keyword, and its icon imports;
  * the title/description strings in app/src/main/res/values/strings_whatsnew.xml, condensed from
    each bullet, under a TODO(whatsnew) review comment. Review and trim them, then delete that
    comment: WhatsNewEntriesTest and scripts/check-whatsnew.sh (run by build-release.sh) fail
    while it is there.

Deterministic, standard library only. Tests: scripts/tests/test_whatsnew_from_changelog.py.
"""
from __future__ import annotations

import argparse
import os
import re
import sys
from dataclasses import dataclass, field

MAX_ITEMS = 6
TITLE_MAX = 40
DESC_MAX = 120
MIN_CLAUSE_CUT = 60
KOTLIN_PATH = "app/src/main/java/com/fearmikey/hearthremote/ui/whatsnew/WhatsNew.kt"
STRINGS_PATH = "app/src/main/res/values/strings_whatsnew.xml"
DEFAULT_ICON = "AutoAwesome"
HEADLINE_SECTIONS = ("added", "changed")

# (keywords, Material icon in Icons.Filled, material-icons-extended). The title is matched first,
# then the description. Only icons without an AutoMirrored replacement (no deprecation warnings).
ICON_RULES: list[tuple[tuple[str, ...], str]] = [
    (("what's new", "popup"), "Celebration"),
    (("widget",), "Widgets"),
    (("tile", "quick settings", "shortcut"), "Dashboard"),
    (("notification", "lock screen", "lock-screen"), "NotificationsActive"),
    (("volume", "sound bar", "speaker"), "Speaker"),
    (("playing", "music", "artwork", "scrubber", "song"), "MusicNote"),
    (("favorite", "favourite"), "Star"),
    (("app icon", "apps", "launcher"), "Apps"),
    (("keyboard", "text entry", "typing"), "Keyboard"),
    (("switch", "switcher"), "SwapHoriz"),
    (("pair", "pairing", "pin"), "Pin"),
    (("touchpad", "d-pad", "remote", "button"), "SettingsRemote"),
    (("network", "wi-fi", "wifi", "vlan", "address"), "Lan"),
    (("theme", "color", "colors", "dark mode", "palette"), "Palette"),
    (("setup", "onboarding", "guide"), "Checklist"),
    (("haptic", "haptics", "vibration"), "Vibration"),
    (("setting", "settings"), "Settings"),
    (("tv", "apple tv"), "Tv"),
]
SLUG_STOPWORDS = {"a", "an", "the", "new", "now", "more", "better", "for", "on", "of", "and", "in", "to"}
MARKER_RE = re.compile(r"\s*<!--\s*whatsnew:\s*(skip|headline)\s*-->\s*", re.I)


class WhatsNewError(Exception):
    pass


@dataclass
class Bullet:
    section: str          # "Added", "Changed", ...
    title: str | None     # bold title without the colon, None for a plain bullet
    body: str             # text after the title, markdown kept
    marker: str | None    # "skip", "headline" or None


@dataclass
class Item:
    slug: str
    title: str
    description: str
    icon: str


@dataclass
class Entry:
    version: str
    items: list[Item] = field(default_factory=list)


# --- CHANGELOG ------------------------------------------------------------------------------

def changelog_section(text: str, version: str | None) -> list[str]:
    """Lines of "## [version]" (or "## [Unreleased]" when version is None), header excluded."""
    want = "unreleased" if version is None else version.lower()
    lines = text.splitlines()
    start = None
    for i, line in enumerate(lines):
        m = re.match(r"^##\s+\[([^\]]+)\]", line)
        if not m:
            continue
        if start is not None:
            return lines[start:i]
        if m.group(1).strip().lower() == want:
            start = i + 1
    if start is None:
        label = "[Unreleased]" if version is None else f"[{version}]"
        raise WhatsNewError(f"CHANGELOG.md has no '## {label}' section")
    return lines[start:]


def parse_bullets(section_lines: list[str]) -> list[Bullet]:
    bullets: list[Bullet] = []
    current_section = ""
    buf: list[str] | None = None

    def flush():
        nonlocal buf
        if buf is None:
            return
        text = " ".join(buf).strip()
        buf = None
        marker = None
        mm = MARKER_RE.search(text)
        if mm:
            marker = mm.group(1).lower()
            text = MARKER_RE.sub(" ", text).strip()
        tm = re.match(r"^\*\*(.+?)\*\*\s*(.*)$", text)
        if tm:
            title = tm.group(1).strip()
            body = tm.group(2).strip()
            if title.endswith(":"):
                title = title[:-1].strip()
            elif body.startswith(":"):
                body = body[1:].strip()
            bullets.append(Bullet(current_section, title, body, marker))
        else:
            bullets.append(Bullet(current_section, None, text, marker))

    for line in section_lines:
        h = re.match(r"^###\s+(.+?)\s*$", line)
        if h:
            flush()
            current_section = h.group(1).strip()
            continue
        b = re.match(r"^[*-]\s+(.*)$", line)
        if b:
            flush()
            buf = [b.group(1)]
            continue
        if buf is None:
            continue
        if not line.strip():
            flush()
        elif re.match(r"^\s+[*-]\s+", line):
            continue  # nested sub-bullet: detail, not headline material
        elif MARKER_RE.fullmatch(line):
            buf.append(line.strip())
        elif line.startswith((" ", "\t")):
            buf.append(line.strip())  # wrapped continuation
        else:
            flush()
    flush()
    return bullets


def untitled_bullets(bullets: list[Bullet]) -> list[Bullet]:
    """Added/Changed bullets without a bold title that aren't marked skip."""
    return [b for b in bullets if b.section.lower() in HEADLINE_SECTIONS and b.title is None and b.marker != "skip"]


def pick_headlines(bullets: list[Bullet]) -> list[Bullet]:
    untitled = untitled_bullets(bullets)
    if untitled:
        listing = "\n".join(f"  - ({b.section}) {b.body[:80]}{'…' if len(b.body) > 80 else ''}" for b in untitled)
        raise WhatsNewError(
            f"{len(untitled)} Added/Changed bullet(s) have no bold title. Start each with a short "
            f"'**Title:**' (Title Case, about 2-5 words), or add <!-- whatsnew: skip --> to leave it "
            f"out of the popup on purpose:\n{listing}"
        )
    forced = [b for b in bullets if b.marker == "headline"]
    for b in forced:
        if b.title is None:
            raise WhatsNewError(f"a 'whatsnew: headline' bullet needs a **Title:** ({b.body[:60]}...)")
    if len(forced) > MAX_ITEMS:
        raise WhatsNewError(f"{len(forced)} bullets are marked 'whatsnew: headline'; at most {MAX_ITEMS}")
    auto = [
        b for name in HEADLINE_SECTIONS for b in bullets
        if b.section.lower() == name and b.title and b.marker is None
    ]
    return (forced + auto)[:MAX_ITEMS]


# --- Condensing -----------------------------------------------------------------------------

def strip_markdown(text: str) -> str:
    text = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", text)
    text = text.replace("**", "").replace("`", "")
    text = re.sub(r"(?<!\w)_(.+?)_(?!\w)", r"\1", text)
    text = re.sub(r"\s*\((?:#\d+[^)]*)\)", "", text)
    return re.sub(r"\s+", " ", text).strip()


@dataclass
class Names:
    """How the CHANGELOG capitalizes words mid-sentence, to tell names from Title Case."""
    phrases: set[tuple[str, ...]]   # 2+ word capitalized runs seen mid-sentence ("Apple TV", "Control Center")
    capitalized: dict[str, int]     # word -> times seen capitalized mid-sentence
    lowercase: dict[str, int]       # word -> times seen in lowercase


def proper_words(text: str) -> Names:
    plain = strip_markdown(re.sub(r"\*\*.*?\*\*", " ", text))  # bold titles are Title Case
    phrases: set[tuple[str, ...]] = set()
    cap: dict[str, int] = {}
    low: dict[str, int] = {}
    for m in re.finditer(r"\b[a-z][\w'’-]*,? ((?:[A-Z][\w'’-]*)(?: [A-Z][\w'’-]*)*)", plain):
        run = m.group(1).split(" ")
        for w in run:
            cap[w] = cap.get(w, 0) + 1
        for i in range(len(run)):
            for j in range(i + 2, len(run) + 1):
                phrases.add(tuple(run[i:j]))
    for w in re.findall(r"\b[a-z][\w'’-]*", plain):
        low[w] = low.get(w, 0) + 1
    return Names(phrases, cap, low)


def sentence_case(title: str, names: Names) -> str:
    """Title Case -> Sentence case. Keeps acronyms and mixed case (TV, AirPlay), runs the
    CHANGELOG writes capitalized mid-sentence ("Apple TV"), and single words it capitalizes
    more often than not."""
    words = strip_markdown(title).split(" ")
    cores = [re.sub(r"[^\w'’-]", "", w) for w in words]
    keep = [True] + [False] * (len(words) - 1)
    i = 1
    while i < len(words):
        for j in range(len(words), i, -1):
            if j - i >= 2 and tuple(cores[i:j]) in names.phrases:
                keep[i:j] = [True] * (j - i)
                i = j
                break
        else:
            c = cores[i]
            keep[i] = names.capitalized.get(c, 0) > names.lowercase.get(c.lower(), 0)
            i += 1
    out = []
    for w, c, k in zip(words, cores, keep):
        simple_cap = len(c) > 1 and c[0].isupper() and c[1:] == c[1:].lower()
        out.append(w.lower() if simple_cap and not k else w)
    return " ".join(out)


def first_sentence(text: str) -> str:
    parts = re.split(r"(?<=[.!?])\s+(?=[A-Z\"“])", text, maxsplit=1)
    return parts[0].strip()


def smart_quotes(text: str) -> str:
    """Straight double quotes -> “ ” pairs (Android resources would need them escaped anyway)."""
    out, open_ = [], True
    for ch in text:
        if ch == '"':
            out.append("“" if open_ else "”")
            open_ = not open_
        else:
            out.append(ch)
    return "".join(out)


def cut_points(s: str, sep: str, limit: int) -> list[int]:
    """Positions of sep in s[40:limit] that aren't inside a "Settings › A, B › C" menu path."""
    points = []
    for m in re.finditer(re.escape(sep), s[:limit]):
        in_path = "›" in s[max(0, m.start() - 30): m.start()] and "›" in s[m.end(): m.end() + 30]
        if m.start() >= 40 and not in_path:
            points.append(m.start())
    return points


def condense(text: str, limit: int = DESC_MAX) -> str:
    """One line from a bullet: its first sentence without parentheses, cut at a clause if too long."""
    s = strip_markdown(text)
    s = re.sub(r"\s*\([^()]*\)", "", s)
    s = smart_quotes(first_sentence(s))
    if len(s) > limit:
        # A colon usually ends the complete statement; otherwise cut at the last clause break.
        colon = cut_points(s, ": ", limit)
        cut = colon[0] if colon else max(
            [p for sep in (", ", "; ", " – ", " — ") for p in cut_points(s, sep, limit)], default=-1)
        # A clause cut that keeps too little reads like a complete (but wrong) sentence: cut at a
        # word with "…" instead, so the reviewer sees it was shortened.
        if cut > 0 and (colon or cut >= MIN_CLAUSE_CUT):
            s = s[:cut]
        else:
            idx = s.rfind(" ", 0, limit - 1)
            s = s[: idx if idx > 0 else limit - 1].rstrip(",;:") + "…"
    s = s.rstrip()
    if not s.endswith((".", "!", "?", "…")):
        s += "."
    return s[0].upper() + s[1:] if s else s


def pick_icon(title: str, body: str) -> str:
    for text in (title.lower(), body.lower()):
        for keywords, icon in ICON_RULES:
            for kw in keywords:
                if re.search(r"(?<![\w])" + re.escape(kw) + r"s?(?![\w])", text):
                    return icon
    return DEFAULT_ICON


def version_key(version: str) -> str:
    parts = version.split(".")
    if all(p.isdigit() for p in parts):
        return "".join(parts) if all(len(p) == 1 for p in parts) else "_".join(parts)
    return re.sub(r"[^a-z0-9]", "", version.lower()) or "next"


def make_slug(title: str, used: set[str]) -> str:
    words = [re.sub(r"[^a-z0-9]", "", w.lower().replace("'", "").replace("’", "")) for w in title.split()]
    words = [w for w in words if w]
    meaningful = [w for w in words if w not in SLUG_STOPWORDS] or words or ["item"]
    slug = meaningful[0][:12]
    i = 1
    while slug in used:
        if i < len(meaningful):
            slug = (meaningful[0][:12] + "_" + meaningful[i][:8])
        else:
            slug = f"{meaningful[0][:12]}{i + 1}"
        i += 1
    used.add(slug)
    return slug


def build_entry(changelog: str, version: str, unreleased: bool) -> Entry:
    bullets = parse_bullets(changelog_section(changelog, None if unreleased else version))
    names = proper_words(changelog)
    picked = pick_headlines(bullets)
    if not picked:
        raise WhatsNewError(
            "no headline bullets (bold '- **Title:** text' items under Added/Changed). "
            "Mark one with <!-- whatsnew: headline -->, or release silently with --silent."
        )
    used: set[str] = set()
    entry = Entry(version)
    for b in picked:
        title = sentence_case(b.title or "", names)
        if len(title) > TITLE_MAX:
            print(f"warning: title longer than {TITLE_MAX} characters, shorten it: {title}", file=sys.stderr)
        entry.items.append(Item(
            slug=make_slug(title, used),
            title=title,
            description=condense(b.body),
            icon=pick_icon(b.title or "", strip_markdown(b.body)),
        ))
    return entry


# --- Android string resources ---------------------------------------------------------------

def android_escape(text: str) -> str:
    text = text.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    text = text.replace("'", "\\'").replace('"', '\\"')
    if text.startswith(("@", "?")):
        text = "\\" + text
    return text


def string_keys(entry: Entry, item: Item) -> tuple[str, str]:
    base = f"whats_new_{version_key(entry.version)}_{item.slug}"
    return base + "_title", base + "_desc"


def entry_strings(entry: Entry) -> list[tuple[str, str]]:
    out = []
    for item in entry.items:
        t, d = string_keys(entry, item)
        out += [(t, android_escape(item.title)), (d, android_escape(item.description))]
    return out


def block_re(version: str, xml: bool) -> re.Pattern:
    v = re.escape(version)
    if xml:
        return re.compile(rf"[ \t]*<!-- whatsnew:begin {v} -->\n.*?[ \t]*<!-- whatsnew:end {v} -->\n", re.S)
    return re.compile(rf"[ \t]*// whatsnew:begin {v}\n.*?[ \t]*// whatsnew:end {v}\n", re.S)


def version_tuple(v: str) -> tuple:
    try:
        return tuple(int(p) for p in v.split("."))
    except ValueError:
        return (float("inf"),)  # placeholder versions sort as newest


def insert_sorted(text: str, version: str, block: str, xml: bool, fallback) -> str:
    """Removes any old block for version, then inserts block before the first older version's block.
    fallback(text) gives the position to use when there is no block left (computed after the removal)."""
    text = block_re(version, xml).sub("", text)
    fallback_pos = fallback(text)
    begin = r"<!-- whatsnew:begin (\S+) -->" if xml else r"// whatsnew:begin (\S+)"
    for m in re.finditer(r"^[ \t]*" + begin, text, re.M):
        if version_tuple(m.group(1)) < version_tuple(version):
            return text[: m.start()] + block + text[m.start():]
    pos = fallback_pos if fallback_pos >= 0 else len(text)
    # Fallback: after the last existing block, else at fallback_pos.
    ends = list(re.finditer(r"^[ \t]*" + (r"<!-- whatsnew:end \S+ -->\n" if xml else r"// whatsnew:end \S+\n"), text, re.M))
    if ends:
        pos = ends[-1].end()
    return text[:pos] + block + text[pos:]


def review_note(version: str) -> str:
    return (f"TODO(whatsnew): review the {version} strings below (titles about 40 characters, "
            f"one-line descriptions in plain user words), then delete this comment.")


def strings_block(version: str, pairs: list[tuple[str, str]]) -> str:
    lines = [f"    <!-- whatsnew:begin {version} -->\n", f"    <!-- {review_note(version)} -->\n"]
    lines += [f'    <string name="{k}">{v}</string>\n' for k, v in pairs]
    lines.append(f"    <!-- whatsnew:end {version} -->\n")
    return "".join(lines)


def update_strings_file(text: str, version: str, pairs: list[tuple[str, str]]) -> str:
    return insert_sorted(text, version, strings_block(version, pairs), xml=True,
                         fallback=lambda t: t.rfind("</resources>"))


# --- Kotlin ---------------------------------------------------------------------------------

def kotlin_block(entry: Entry) -> str:
    rows = []
    for item in entry.items:
        t, d = string_keys(entry, item)
        rows.append(f"                WhatsNewItem(Icons.Filled.{item.icon}, R.string.{t}, R.string.{d}),\n")
    return (
        f"        // whatsnew:begin {entry.version}\n"
        f"        WhatsNewEntry(\n"
        f"            versionName = \"{entry.version}\",\n"
        f"            items = listOf(\n"
        + "".join(rows)
        + f"            ),\n"
        f"        ),\n"
        f"        // whatsnew:end {entry.version}\n"
    )


def fix_icon_imports(text: str) -> str:
    used = sorted(set(re.findall(r"Icons\.Filled\.(\w+)", text)))
    text = re.sub(r"^import androidx\.compose\.material\.icons\.filled\.\w+\n", "", text, flags=re.M)
    anchor = "import androidx.compose.material.icons.Icons\n"
    if anchor not in text:
        raise WhatsNewError(f"{KOTLIN_PATH}: missing '{anchor.strip()}'")
    imports = "".join(f"import androidx.compose.material.icons.filled.{n}\n" for n in used)
    return text.replace(anchor, anchor + imports, 1)


def entries_list_start(text: str) -> int:
    m = re.search(r"val entries: List<WhatsNewEntry> = listOf\(\n", text)
    if not m:
        raise WhatsNewError(f"{KOTLIN_PATH}: can't find 'val entries: List<WhatsNewEntry> = listOf('")
    return m.end()


def silent_re() -> re.Pattern:
    return re.compile(r"(val silent: Set<String> = setOf\(\n)(.*?)(\n[ \t]*\))", re.S)


def set_silent(text: str, version: str, silent: bool) -> str:
    m = silent_re().search(text)
    if not m:
        raise WhatsNewError(f"{KOTLIN_PATH}: can't find 'val silent: Set<String> = setOf('")
    body = m.group(2)
    line = f'        "{version}",'
    lines = [l for l in body.split("\n") if l.strip() != line.strip()]
    if silent:
        lines.append(line)
    return text[: m.start(2)] + "\n".join(lines) + text[m.end(2):]


def update_kotlin(text: str, entry: Entry) -> str:
    text = insert_sorted(text, entry.version, kotlin_block(entry), xml=False, fallback=entries_list_start)
    text = set_silent(text, entry.version, False)
    return fix_icon_imports(text)


def make_silent_kotlin(text: str, version: str) -> str:
    text = block_re(version, xml=False).sub("", text)
    return fix_icon_imports(set_silent(text, version, True))


# --- Main -----------------------------------------------------------------------------------

def read(path: str) -> str:
    with open(path, encoding="utf-8") as f:
        return f.read()


def write(path: str, text: str) -> None:
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def run(root: str, version: str | None, unreleased: bool, dry_run: bool, silent: bool, out=sys.stdout) -> int:
    if version is None:
        if not (unreleased and dry_run):
            raise WhatsNewError("give the version (X.Y.Z); only --unreleased --dry-run may omit it")
        version = "next"
    elif not re.fullmatch(r"\d+\.\d+\.\d+", version):
        raise WhatsNewError(f"version must look like 0.2.0, got '{version}'")

    kt_path = os.path.join(root, KOTLIN_PATH)
    xml_path = os.path.join(root, STRINGS_PATH)
    if not os.path.isfile(xml_path):
        raise WhatsNewError(f"{STRINGS_PATH} not found")
    kotlin = read(kt_path)
    xml = read(xml_path)

    if silent:
        changes = {kt_path: make_silent_kotlin(kotlin, version), xml_path: block_re(version, xml=True).sub("", xml)}
        summary = f"{version} is listed in WhatsNew.silent (no popup); any entry for it was removed."
    else:
        entry = build_entry(read(os.path.join(root, "CHANGELOG.md")), version, unreleased)
        pairs = entry_strings(entry)
        if dry_run:
            print(f"# What's new {version} from CHANGELOG [{'Unreleased' if unreleased else version}]\n", file=out)
            print(f"## {KOTLIN_PATH}\n", file=out)
            print(kotlin_block(entry), file=out)
            print(f"## {STRINGS_PATH}\n", file=out)
            print(strings_block(version, pairs), file=out)
            print("(dry run: nothing written)", file=out)
            return 0
        changes = {kt_path: update_kotlin(kotlin, entry), xml_path: update_strings_file(xml, version, pairs)}
        summary = (f"Wrote the {version} entry ({len(entry.items)} items). Review and trim the strings in "
                   f"{STRINGS_PATH}, then delete the TODO(whatsnew) comment.")

    if dry_run:
        print("(dry run: nothing written)", file=out)
        return 0
    for path in sorted(changes):
        if read(path) != changes[path]:
            write(path, changes[path])
            print(f"updated {os.path.relpath(path, root)}", file=out)
    print(summary, file=out)
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("version", nargs="?", help="release versionName, e.g. 0.2.0")
    ap.add_argument("--unreleased", action="store_true", help="read the [Unreleased] section instead of [X.Y.Z]")
    ap.add_argument("--dry-run", action="store_true", help="print what would be written, change nothing")
    ap.add_argument("--silent", action="store_true", help="list the version in WhatsNew.silent instead (no popup)")
    ap.add_argument("--root", default=os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")),
                    help="repository root (default: this script's parent directory)")
    args = ap.parse_args(argv)
    try:
        return run(args.root, args.version, args.unreleased, args.dry_run, args.silent)
    except WhatsNewError as e:
        print(f"error: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
