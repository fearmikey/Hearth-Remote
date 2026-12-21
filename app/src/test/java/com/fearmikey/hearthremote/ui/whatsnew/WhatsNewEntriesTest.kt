package com.fearmikey.hearthremote.ui.whatsnew

import com.fearmikey.hearthremote.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Release guard plus resource checks: the running version has an entry (or is listed as silent),
 * every entry is well formed, and each of its strings exists in values/strings_whatsnew.xml.
 */
class WhatsNewEntriesTest {

    private val appDir = listOf(File("."), File("app")).first { File(it, "build.gradle.kts").isFile && File(it, "src/main").isDirectory }
    private val stringsFile = File(appDir, "src/main/res/values/strings_whatsnew.xml")
    private val kotlinFile = File(appDir, "src/main/java/com/fearmikey/hearthremote/ui/whatsnew/WhatsNew.kt")

    /** versionName from app/build.gradle.kts (the app has no BuildConfig). */
    private val versionName: String by lazy {
        Regex("""versionName\s*=\s*"([^"]+)"""").find(File(appDir, "build.gradle.kts").readText())!!.groupValues[1]
    }

    /** R.string id -> resource name. */
    private val stringNames: Map<Int, String> =
        R.string::class.java.fields.associate { it.getInt(null) to it.name }

    private val strings: Map<String, String> by lazy {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stringsFile)
        val nodes = doc.getElementsByTagName("string")
        (0 until nodes.length).associate { i ->
            val node = nodes.item(i)
            node.attributes.getNamedItem("name").nodeValue to node.textContent
        }
    }

    /**
     * The release guard: a build can't ship without "What's new" for its version. Fix it with
     * scripts/whatsnew_from_changelog.py <version> (or --silent); see AGENTS.md, RELEASE WORKFLOW.
     */
    @Test
    fun runningVersion_hasAnEntryOrIsSilent() {
        assertTrue(
            "No What's new entry for versionName $versionName and it isn't in WhatsNew.silent. " +
                "Run scripts/whatsnew_from_changelog.py $versionName (or add --silent for a release without a popup).",
            WhatsNew.entryFor(versionName) != null || WhatsNew.isSilent(versionName),
        )
    }

    @Test
    fun silentVersions_areValidAndHaveNoEntry() {
        assertTrue("0.1.0 (first release) stays silent", WhatsNew.isSilent("0.1.0"))
        WhatsNew.silent.forEach { version ->
            assertTrue("bad silent versionName $version", Regex("""\d+\.\d+\.\d+""").matches(version))
            assertTrue("$version is silent but also has an entry", WhatsNew.entryFor(version) == null)
        }
    }

    @Test
    fun entries_areWellFormed_andNewestFirst() {
        val versions = WhatsNew.entries.map { it.versionName }
        assertEquals("duplicate versionName", versions.size, versions.toSet().size)
        WhatsNew.entries.forEach { entry ->
            assertTrue("bad versionName ${entry.versionName}", Regex("""\d+\.\d+\.\d+""").matches(entry.versionName))
            assertTrue("${entry.versionName}: 1-6 items", entry.items.size in 1..6)
        }
        versions.zipWithNext().forEach { (newer, older) ->
            assertTrue("entries must be newest first: $newer before $older", WhatsNew.compareVersions(newer, older)!! > 0)
        }
    }

    /** scripts/whatsnew_from_changelog.py finds entries by these markers. */
    @Test
    fun everyEntry_hasScriptMarkers() {
        val source = kotlinFile.readText()
        val marked = Regex("""^\s*// whatsnew:begin (\S+)$""", RegexOption.MULTILINE).findAll(source).map { it.groupValues[1] }.toList()
        assertEquals(WhatsNew.entries.map { it.versionName }, marked)
        marked.forEach { assertTrue("$it has no end marker", source.contains("// whatsnew:end $it\n")) }
        assertTrue(source.contains("// whatsnew:silent"))
        assertTrue(source.contains("val entries: List<WhatsNewEntry> = listOf(\n"))
        assertTrue(source.contains("import androidx.compose.material.icons.Icons\n"))
    }

    @Test
    fun everyEntryString_resolves() {
        val shared = listOf(
            R.string.whats_new_title,
            R.string.whats_new_title_multi,
            R.string.whats_new_version_header,
            R.string.whats_new_earlier_versions,
            R.string.whats_new_got_it,
            R.string.whats_new_see_all,
            R.string.whats_new_settings_summary,
        )
        val ids = shared + WhatsNew.entries.flatMap { e -> e.items.flatMap { listOf(it.title, it.description) } }
        ids.forEach { id ->
            val name = stringNames[id] ?: error("id $id is not an R.string")
            val text = strings[name]
            assertNotNull("strings_whatsnew.xml is missing $name", text)
            assertTrue("blank $name", text!!.isNotBlank())
        }
        assertTrue(strings.getValue("whats_new_title").contains("%1\$s"))
        assertTrue(strings.getValue("whats_new_version_header").contains("%1\$s"))
        val earlier = strings.getValue("whats_new_earlier_versions")
        assertTrue(earlier.contains("%1\$s") && earlier.contains("%2\$s"))
    }

    /** whatsnew_from_changelog.py writes a TODO(whatsnew) review comment above new strings. */
    @Test
    fun noUnreviewedStrings() {
        assertFalse(
            "strings_whatsnew.xml still has the TODO(whatsnew) review comment: review the generated " +
                "strings (short titles, one-line descriptions), then delete the comment",
            stringsFile.readText().contains("TODO"),
        )
    }
}
