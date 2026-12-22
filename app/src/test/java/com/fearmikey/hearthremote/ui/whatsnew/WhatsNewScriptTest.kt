package com.fearmikey.hearthremote.ui.whatsnew

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs the Python unit tests of scripts/whatsnew_from_changelog.py and scripts/check-whatsnew.sh
 * (scripts/tests), so the release tooling is tested by `testDebugUnitTest` too.
 * Skipped where python3 isn't installed.
 */
class WhatsNewScriptTest {

    private val repoRoot = listOf(File(".."), File(".")).map { it.canonicalFile }
        .first { File(it, "scripts/whatsnew_from_changelog.py").isFile }

    private fun hasPython(): Boolean = runCatching {
        ProcessBuilder("python3", "--version").redirectErrorStream(true).start().waitFor(30, TimeUnit.SECONDS)
    }.getOrDefault(false)

    @Test
    fun scriptUnitTests_pass() {
        assumeTrue("python3 not available", hasPython())
        val process = ProcessBuilder("python3", "-B", "-m", "unittest", "discover", "-s", "scripts/tests")
            .directory(repoRoot)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        val finished = process.waitFor(120, TimeUnit.SECONDS)
        assertEquals("python3 -m unittest discover -s scripts/tests failed:\n$output", 0, if (finished) process.exitValue() else -1)
    }
}
