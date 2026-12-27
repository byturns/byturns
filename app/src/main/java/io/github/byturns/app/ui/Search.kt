package io.github.byturns.app.ui

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.Item
import java.text.Normalizer

/** @property line the line of the note to show: the first with one of the words in it, or the first of all. */
data class Found(val item: Item, val list: Checklist, val line: String?)

/** The words to look for. All have to be there, in the name or the note, in any order. */
fun searchWords(query: String): List<String> = query.folded().split(' ', '\t', '\n').filter { it.isNotEmpty() }.distinct()

fun search(query: String, lists: List<Checklist>, items: List<Item>): List<Found> {
    val words = searchWords(query)
    if (words.isEmpty()) return emptyList()
    val byList = items.groupBy { it.checklistId }
    return lists.flatMap { list ->
        byList[list.id].orEmpty().filter { item -> "${item.text}\n${item.note}".folded().let { all -> words.all { it in all } } }.map { item ->
            Found(item, list, item.note.lines().map { it.trim() }.firstOrNull { line -> line.folded().let { folded -> words.any { it in folded } } } ?: item.prompt)
        }
    }
}

/** Where the words are in [text], to mark them. */
fun matches(text: String, words: List<String>): List<IntRange> {
    val folded = text.folded()
    return words.flatMap { word -> generateSequence(folded.indexOf(word)) { folded.indexOf(word, it + word.length) }.takeWhile { it >= 0 }.map { it until it + word.length } }
}

/** Small letters without accents, one for each character, so that places in it are places in the text. */
private fun String.folded() = String(CharArray(length) { i ->
    if (this[i] == '’') '\'' else Normalizer.normalize(this[i].toString(), Normalizer.Form.NFD)[0].lowercaseChar()
})
