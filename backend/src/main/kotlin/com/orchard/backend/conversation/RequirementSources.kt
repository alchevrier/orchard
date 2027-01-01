package com.orchard.backend.conversation

import com.orchard.backend.attention.RequirementPassage
import java.text.BreakIterator
import java.util.Locale
import kotlinx.serialization.Serializable

private val grapheme = Regex("\\X")
private const val TOKEN_ID = "T(0|[1-9][0-9]*)"
private const val TOKEN_RANGE = "$TOKEN_ID(:$TOKEN_ID)?"
private val tokenRange = Regex(TOKEN_RANGE)
internal const val REQUIREMENT_SPAN_PATTERN = "^(all|$TOKEN_RANGE)$"

internal data class RequirementSpan(val start: Int, val end: Int)

@Serializable
internal data class RequirementSourceView(val text: String, val tokens: Map<String, String>)

internal class RequirementSource(val passage: RequirementPassage) {
    val id = "R${passage.index}"
    val text = passage.text
    private val tokens = run {
        val edges = grapheme.findAll(text).mapTo(mutableSetOf(0)) { it.range.last + 1 }
        val words = BreakIterator.getWordInstance(Locale.ROOT)
        words.setText(text)
        generateSequence(words.first()) { words.next().takeUnless { it == BreakIterator.DONE } }
            .filter { it in edges }
            .zipWithNext(::RequirementSpan)
            .filterNot { quote(it).isBlank() }
            .toList()
    }

    fun forPrompt(): RequirementSourceView = RequirementSourceView(text,
        tokens.mapIndexed { index, token -> "T$index" to quote(token) }.toMap())

    fun resolve(reference: String): RequirementSpan? {
        if (reference == "all") return RequirementSpan(0, text.length)
        val match = tokenRange.matchEntire(reference) ?: return null
        val first = match.groupValues[1].toIntOrNull() ?: return null
        val last = if (match.groups[3] == null) first
            else match.groupValues[3].toIntOrNull()?.takeIf { it >= first } ?: return null
        val start = tokens.getOrNull(first) ?: return null
        val end = tokens.getOrNull(last) ?: return null
        return RequirementSpan(start.start, end.end)
    }

    fun quote(span: RequirementSpan): String = text.substring(span.start, span.end)
}

internal class RequirementSources(passages: List<RequirementPassage>) {
    val ordered = passages.map(::RequirementSource)
    val byId = ordered.associateBy { it.id }

    init {
        require(ordered.isNotEmpty() && passages.indices.all { it == passages[it].index }) {
            "Requirement source passages must be nonempty and ordered."
        }
    }
}
