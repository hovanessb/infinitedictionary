package com.hb.infinitedictionary

/** The chain of words followed from one entry to the next, so you can work back through it. */
data class Trail(val words: List<String> = emptyList()) {
    val current: String? get() = words.lastOrNull()

    /** A fresh lookup from search starts a new trail. */
    fun start(word: String) = Trail(listOf(word))

    fun follow(word: String) = if (word == current) this else Trail(words + word)

    fun back() = Trail(words.dropLast(1))

    fun jumpTo(index: Int) = Trail(words.take(index + 1))
}
