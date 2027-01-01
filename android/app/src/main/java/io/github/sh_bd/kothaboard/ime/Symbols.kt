package io.github.sh_bd.kothaboard.ime

import io.github.sh_bd.kothaboard.core.Native

// The digits and punctuation of one language, as the Rust core defines them.
class Symbols(val digits: List<String>, val stop: String, val comma: String, val question: String, val currency: String) {
    // Marks the engine may write at the end of a sentence or phrase.
    val automatic = setOf(stop, comma, question, "!", ".", ",", "?", "।")

    companion object {
        fun of(language: String): Symbols {
            val (digits, stop, comma, question, currency) = Native.symbols(language)
            return Symbols(digits.map { it.toString() }, stop, comma, question, currency)
        }
    }
}
