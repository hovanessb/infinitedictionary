package com.hb.infinitedictionary

import java.text.Normalizer

private val combiningMarks = Regex("\\p{Mn}+")
private val whitespace = Regex("[\\p{Z}\\s]+")
private val notLetterOrDigit = Regex("[^\\p{L}\\p{N}]+")

/** Must match normalize() in tools/build_dictionary.py. */
fun normalize(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(combiningMarks, "")
        .lowercase()
        .replace(whitespace, " ")
        .trim()

/** A safe FTS4 query. Lower case matters: upper-case OR, AND and NEAR are FTS operators. */
fun meaningQuery(text: String): String? =
    normalize(text).replace(notLetterOrDigit, " ").trim().takeIf { it.length >= 3 }
