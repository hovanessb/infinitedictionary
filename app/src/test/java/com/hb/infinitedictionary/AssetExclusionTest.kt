package com.hb.infinitedictionary

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fails the build if any bundled file mentions the excluded subject. Terms: tools/excluded_terms.txt */
class AssetExclusionTest {
    private val pattern = File("../tools/excluded_terms.txt").readLines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .joinToString("|") { "(?:$it)" }
        .toRegex(RegexOption.IGNORE_CASE)

    @Test fun bundledFilesDoNotMentionTheExcludedSubject() {
        val files = File("src/main").walk().filter { it.isFile && it.extension in setOf("db", "txt", "json", "xml", "kt") }.toList()
        assertTrue("no files found", files.isNotEmpty())
        val hits = files.filter { file ->
            // ISO-8859-1 maps every byte to a character, so binary files such as the database are scanned too.
            pattern.containsMatchIn(file.readText(Charsets.ISO_8859_1))
        }
        assertTrue("excluded subject found in: $hits", hits.isEmpty())
    }
}
