package io.github.byturns.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R

/** Looks in the names and notes of every item, as the user types. */
@Composable
fun SearchScreen(model: AppViewModel, nav: Navigator) {
    val lists = model.checklists.collectAsStateWithLifecycle().value ?: return
    val items = model.items.collectAsStateWithLifecycle().value ?: return
    var query by rememberSaveable { mutableStateOf("") }
    // Opened to type in, but not when coming back from an item.
    var typed by rememberSaveable { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { if (!typed) { typed = true; field.requestFocus() } }
    val words = remember(query) { searchWords(query) }
    val found = remember(query, lists, items) { search(query, lists, items) }
    Scaffold(topBar = { BackBar(stringResource(R.string.search), nav::back) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = sideMargin + 6.dp, vertical = 4.dp).focusRequester(field),
                label = { Text(stringResource(R.string.search_hint)) }, singleLine = true,
                trailingIcon = { if (query.isNotEmpty()) IconButton({ query = ""; field.requestFocus() }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear)) } },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
            if (words.isNotEmpty() && found.isEmpty()) Text(
                stringResource(R.string.nothing_found, query.trim()), Modifier.padding(horizontal = sideMargin + 6.dp, vertical = 20.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val mark = SpanStyle(MaterialTheme.colorScheme.onSecondaryContainer, background = MaterialTheme.colorScheme.secondaryContainer, fontWeight = FontWeight.SemiBold)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding) {
                items(found, { it.item.id }) { (item, list, line) ->
                    LookLine(item.text.marked(words, mark), buildAnnotatedString {
                        append(list.name)
                        if (line != null) { append(" · "); append(line.around(words).marked(words, mark)) }
                    }, list) { nav.open("editItem/${item.id}") }
                }
            }
        }
    }
}

private fun String.marked(words: List<String>, style: SpanStyle): AnnotatedString = buildAnnotatedString {
    append(this@marked)
    for (range in matches(this@marked, words)) addStyle(style, range.first, range.last + 1)
}

/** Starts a long line near the first match, which could be cut off otherwise. */
private fun String.around(words: List<String>): String {
    val first = matches(this, words).minOfOrNull { it.first } ?: return this
    if (first < 50) return this
    return "…" + drop(indexOf(' ', first - 30).takeIf { it in 0 until first }?.plus(1) ?: first)
}
