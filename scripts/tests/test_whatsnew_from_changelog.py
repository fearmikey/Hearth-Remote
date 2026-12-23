"""Tests for scripts/whatsnew_from_changelog.py and scripts/check-whatsnew.sh.

Run: python3 -m unittest discover -s scripts/tests   (also run by WhatsNewScriptTest in the JVM tests)
"""
import io
import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

SCRIPTS = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
REPO = os.path.dirname(SCRIPTS)
sys.path.insert(0, SCRIPTS)

import whatsnew_from_changelog as wn  # noqa: E402

CHANGELOG = """# Changelog

## [Unreleased]

### Added
- **Volume Slider:** Drag to set the TV's volume on your Apple TV. Works with HDMI-CEC.

## [9.1.0] - 2030-01-02

### Added
- **Quick TV Switcher:** Tap the TV name on the remote to switch to another Apple TV (#12).
- **Favorite Apps:** Pin the apps you use most above the touchpad. They sync nowhere.
- **Hidden Thing:** Internal only. <!-- whatsnew: skip -->
- Plain bullet without a title, left out on purpose. <!-- whatsnew: skip -->
* **Lock Screen Remote:** A notification with play/pause and volume, also on the lock screen.
  It wraps onto a second line.
  - Nested detail that is not a headline.

### Changed
- **Clearer Volume Buttons:** On an Apple TV that can't change the volume (infrared only), the volume buttons are greyed out with a "Why?" explanation of the Apple TV setting to change, instead of silently doing nothing.
- **Mystery Feature:** Something brand-new happens.
- **Another One:** Yet another change.
- **Seventh Item:** Should be cut by the limit of six.

### Fixed
- **Faster Reconnect:** Reconnects right after unlocking the phone. <!-- whatsnew: headline -->
- A plain fix line is fine here.

## [9.0.0] - 2029-12-01

### Fixed
- Only fixes, nothing for the popup.
"""

UNTITLED = """## [Unreleased]

### Added
- **Titled One:** Has a title.
- Finds the Apple TVs on your Wi-Fi automatically.

### Changed
- Settings moved around.

### Fixed
- Plain fixes are allowed.
"""


class Repo:
    """A throwaway copy of the files the script touches."""

    def __init__(self):
        self.root = tempfile.mkdtemp(prefix="whatsnew-test-")
        for rel in (wn.KOTLIN_PATH, wn.STRINGS_PATH):
            dst = os.path.join(self.root, rel)
            os.makedirs(os.path.dirname(dst))
            shutil.copy(os.path.join(REPO, rel), dst)
        self.write("CHANGELOG.md", CHANGELOG)

    def read(self, rel):
        with open(os.path.join(self.root, rel), encoding="utf-8") as f:
            return f.read()

    def write(self, rel, text):
        with open(os.path.join(self.root, rel), "w", encoding="utf-8") as f:
            f.write(text)

    def strings(self):
        return self.read(wn.STRINGS_PATH)

    def kotlin(self):
        return self.read(wn.KOTLIN_PATH)

    def snapshot(self):
        return {f: self.read(f) for f in (wn.KOTLIN_PATH, wn.STRINGS_PATH)}

    def run(self, version, **kw):
        out = io.StringIO()
        rc = wn.run(self.root, version, kw.get("unreleased", False), kw.get("dry_run", False),
                    kw.get("silent", False), out=out)
        return rc, out.getvalue()

    def reviewed(self):
        """What the release agent does after reviewing: drop the TODO(whatsnew) comment."""
        text = "\n".join(l for l in self.strings().split("\n") if "TODO(whatsnew)" not in l)
        self.write(wn.STRINGS_PATH, text)

    def close(self):
        shutil.rmtree(self.root, ignore_errors=True)


class ParsingTest(unittest.TestCase):

    def entry(self, version="9.1.0", unreleased=False):
        return wn.build_entry(CHANGELOG, version, unreleased)

    def test_picksBoldAddedThenChanged_markersOverride_capsAtSix(self):
        titles = [i.title for i in self.entry().items]
        self.assertEqual(
            ["Faster reconnect", "Quick TV switcher", "Favorite apps", "Lock screen remote",
             "Clearer volume buttons", "Mystery feature"],
            titles,
        )

    def test_dashAndStarBullets_bothParse(self):
        bullets = wn.parse_bullets(wn.changelog_section(CHANGELOG, "9.1.0"))
        titles = [b.title for b in bullets]
        self.assertIn("Quick TV Switcher", titles)   # "- **Title:**"
        self.assertIn("Lock Screen Remote", titles)  # "* **Title:**"

    def test_skipMarker_fixed_andNested_areNotPicked(self):
        text = " ".join(i.title + " " + i.description for i in self.entry().items)
        for absent in ("Hidden", "Plain bullet", "plain fix", "Nested", "Seventh"):
            self.assertNotIn(absent, text)

    def test_plainAddedOrChangedBullet_isAnError_listingEach(self):
        with self.assertRaises(wn.WhatsNewError) as ctx:
            wn.build_entry(UNTITLED, "9.2.0", True)
        msg = str(ctx.exception)
        self.assertIn("2 Added/Changed bullet(s) have no bold title", msg)
        self.assertIn("(Added) Finds the Apple TVs", msg)
        self.assertIn("(Changed) Settings moved around.", msg)
        self.assertNotIn("Plain fixes", msg)
        # Marking them skip (or titling them) fixes it.
        fixed = UNTITLED.replace("automatically.", "automatically. <!-- whatsnew: skip -->") \
            .replace("- Settings moved around.", "- **Reorganized Settings:** Settings moved around.")
        self.assertEqual(["Titled one", "Reorganized settings"],
                         [i.title for i in wn.build_entry(fixed, "9.2.0", True).items])

    def test_descriptions_areOneCondensedLine(self):
        items = {i.slug: i for i in self.entry().items}
        self.assertEqual("Tap the TV name on the remote to switch to another Apple TV.", items["quick"].description)
        self.assertEqual("Pin the apps you use most above the touchpad.", items["favorite"].description)
        # Too long, and its only clause break is early: cut at a word with "…", parentheses dropped.
        clearer = items["clearer"].description
        self.assertTrue(clearer.startswith("On an Apple TV that can't change the volume, the volume buttons"), clearer)
        self.assertTrue(clearer.endswith("…"), clearer)
        self.assertNotIn("infrared", clearer)
        self.assertEqual("Reconnects right after unlocking the phone.", items["faster"].description)
        for item in items.values():
            self.assertLessEqual(len(item.description), wn.DESC_MAX + 1)
            self.assertTrue(item.description.endswith((".", "…")))

    def test_icons_byKeyword_withDefault(self):
        icons = {i.slug: i.icon for i in self.entry().items}
        self.assertEqual("SwapHoriz", icons["quick"])
        self.assertEqual("Star", icons["favorite"])
        self.assertEqual("NotificationsActive", icons["lock"])
        self.assertEqual("Speaker", icons["clearer"])
        self.assertEqual(wn.DEFAULT_ICON, icons["mystery"])

    def test_unreleasedSection(self):
        entry = self.entry("9.2.0", unreleased=True)
        self.assertEqual(["Volume slider"], [i.title for i in entry.items])
        self.assertEqual("Drag to set the TV's volume on your Apple TV.", entry.items[0].description)
        self.assertEqual("Speaker", entry.items[0].icon)

    def test_versionWithoutHeadlines_orMissing_fails(self):
        with self.assertRaisesRegex(wn.WhatsNewError, "no headline bullets"):
            self.entry("9.0.0")
        with self.assertRaisesRegex(wn.WhatsNewError, r"no '## \[8.0.0\]'"):
            self.entry("8.0.0")

    def test_sentenceCase_keepsNamesAndAcronyms(self):
        names = wn.proper_words("Works with your Apple TV and AirPlay. we use the remote.")
        self.assertEqual("Apple TV remote", wn.sentence_case("Apple TV Remote", names))
        self.assertEqual("Now playing over AirPlay", wn.sentence_case("Now Playing over AirPlay", names))

    def test_versionKey_andEscaping(self):
        self.assertEqual("020", wn.version_key("0.2.0"))
        self.assertEqual("0_10_0", wn.version_key("0.10.0"))
        self.assertEqual("It\\'s &amp; \\\"x\\\" &lt;b&gt;", wn.android_escape("It's & \"x\" <b>"))
        self.assertEqual("\\@home", wn.android_escape("@home"))


class WriteTest(unittest.TestCase):

    def setUp(self):
        self.repo = Repo()

    def tearDown(self):
        self.repo.close()

    def test_writesEntry_withImportsStrings_andReviewMarker(self):
        rc, _ = self.repo.run("9.1.0")
        self.assertEqual(0, rc)
        kt = self.repo.kotlin()
        self.assertIn("// whatsnew:begin 9.1.0", kt)
        self.assertIn('versionName = "9.1.0"', kt)
        self.assertIn("WhatsNewItem(Icons.Filled.SwapHoriz, R.string.whats_new_910_quick_title, "
                      "R.string.whats_new_910_quick_desc),", kt)
        self.assertIn("import androidx.compose.material.icons.filled.SwapHoriz\n", kt)
        self.assertEqual(1, kt.count("import androidx.compose.material.icons.filled.Speaker\n"))
        xml = self.repo.strings()
        self.assertIn('<string name="whats_new_910_quick_title">Quick TV switcher</string>', xml)
        self.assertIn("TODO(whatsnew): review the 9.1.0 strings", xml)
        self.assertIn('“Why?”', xml)
        self.assertLess(xml.index("whatsnew:begin 9.1.0"), xml.index("</resources>"))
        # The shared dialog strings stay.
        self.assertIn('name="whats_new_got_it"', xml)

    def test_rerun_isIdempotent(self):
        self.repo.run("9.1.0")
        first = self.repo.snapshot()
        self.repo.run("9.1.0")
        self.assertEqual(first, self.repo.snapshot())

    def test_versionsAreKeptNewestFirst(self):
        self.repo.write("CHANGELOG.md", CHANGELOG.replace(
            "## [9.0.0] - 2029-12-01\n\n### Fixed",
            "## [9.0.0] - 2029-12-01\n\n### Added\n- **Old Feature:** An older one.\n\n### Fixed"))
        self.repo.run("9.0.0")
        self.repo.run("9.1.0")
        self.repo.run("10.0.0", unreleased=True)
        kt, xml = self.repo.kotlin(), self.repo.strings()
        for text, fmt in ((kt, "// whatsnew:begin {}"), (xml, "<!-- whatsnew:begin {} -->")):
            order = [text.index(fmt.format(v)) for v in ("10.0.0", "9.1.0", "9.0.0")]
            self.assertEqual(sorted(order), order)

    def test_dryRun_writesNothing(self):
        before = self.repo.snapshot()
        rc, out = self.repo.run(None, unreleased=True, dry_run=True)
        self.assertEqual(0, rc)
        self.assertEqual(before, self.repo.snapshot())
        self.assertIn("whats_new_next_volume_title", out)
        self.assertIn("(dry run: nothing written)", out)

    def test_versionRequiredOutsideDryRun(self):
        with self.assertRaises(wn.WhatsNewError):
            self.repo.run(None, unreleased=True)
        with self.assertRaises(wn.WhatsNewError):
            self.repo.run("0.2")

    def test_silent_listsVersion_andRemovesItsEntry(self):
        self.repo.run("9.1.0")
        self.repo.run("9.1.0", silent=True)
        kt = self.repo.kotlin()
        self.assertNotIn("whatsnew:begin 9.1.0", kt)
        self.assertNotIn("whats_new_910_", kt)
        # Its icon import goes too, unless a real (copied) entry still uses that icon.
        self.assertEqual("Icons.Filled.SwapHoriz" in kt,
                         "import androidx.compose.material.icons.filled.SwapHoriz\n" in kt)
        self.assertIn('        "9.1.0",\n', kt)
        self.assertNotIn("9.1.0", self.repo.strings())
        # Idempotent, and generating an entry again takes it off the silent list.
        self.repo.run("9.1.0", silent=True)
        self.assertEqual(1, self.repo.kotlin().count('"9.1.0",'))
        self.repo.run("9.1.0")
        self.assertNotIn('        "9.1.0",\n', self.repo.kotlin())
        # 0.1.0 (the first release) stays silent throughout.
        self.assertIn('        "0.1.0",\n', self.repo.kotlin())


class CheckScriptTest(unittest.TestCase):

    def setUp(self):
        self.repo = Repo()

    def tearDown(self):
        self.repo.close()

    def check(self, version):
        return subprocess.run(["bash", os.path.join(SCRIPTS, "check-whatsnew.sh"), version, self.repo.root],
                              capture_output=True, text=True)

    def test_failsWithoutEntry_passesWhenSilent(self):
        result = self.check("9.1.0")
        self.assertEqual(1, result.returncode)
        self.assertIn("no \"What's new\" entry for 9.1.0", result.stderr)
        self.repo.run("9.1.0", silent=True)
        self.assertEqual(0, self.check("9.1.0").returncode)

    def test_failsUntilTheReviewMarkerIsDeleted(self):
        self.repo.run("9.1.0")
        result = self.check("9.1.0")
        self.assertEqual(1, result.returncode)
        self.assertIn("TODO(whatsnew)", result.stderr)
        self.repo.reviewed()
        self.assertEqual(0, self.check("9.1.0").returncode)

    def test_firstReleaseIsSilent_unknownVersionFails(self):
        self.assertEqual(0, self.check("0.1.0").returncode)
        # A version that will never be released, so the test doesn't break when a real one ships.
        self.assertEqual(1, self.check("0.0.1").returncode)
        self.assertEqual(2, self.check("v1.0").returncode)


class RealChangelogTest(unittest.TestCase):

    def test_everySectionGeneratesDeterministically_orFailsCleanly(self):
        with open(os.path.join(REPO, "CHANGELOG.md"), encoding="utf-8") as f:
            text = f.read()
        versions = re.findall(r"^## \[(\d+\.\d+\.\d+)\]", text, re.M)[:5]
        self.assertTrue(versions)
        for v in versions:
            try:
                a = wn.build_entry(text, v, False)
            except wn.WhatsNewError:
                continue  # fix-only release, or written before bold titles (0.1.0)
            b = wn.build_entry(text, v, False)
            self.assertEqual(a, b)
            self.assertLessEqual(len(a.items), wn.MAX_ITEMS)

    def test_unreleasedBulletsHaveTitles(self):
        """Keeps master's [Unreleased] ready for the release agent: every Added/Changed bullet titled."""
        with open(os.path.join(REPO, "CHANGELOG.md"), encoding="utf-8") as f:
            text = f.read()
        bullets = wn.parse_bullets(wn.changelog_section(text, None))
        self.assertEqual([], [b.body[:60] for b in wn.untitled_bullets(bullets)])


if __name__ == "__main__":
    unittest.main()
