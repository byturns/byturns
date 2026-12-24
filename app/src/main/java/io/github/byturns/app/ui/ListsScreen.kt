package io.github.byturns.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.ChecklistKind

@Composable
fun ListsScreen(model: AppViewModel, nav: Navigator, modifier: Modifier) {
    val lists = model.checklists.collectAsStateWithLifecycle().value ?: return
    val items = model.items.collectAsStateWithLifecycle().value ?: return
    val counts = remember(items) { items.groupingBy { it.checklistId }.eachCount() }
    if (lists.isEmpty()) return EmptyScreen(R.string.lists_empty, R.string.new_checklist, modifier) { nav.open("editList") }

    LazyColumn(modifier.fillMaxSize(), contentPadding = listPadding) {
        items(lists, { it.id }) { list ->
            Column(Modifier.clickable { nav.open("list/${list.id}") }) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = sideMargin + 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ColourDot(ListColour.of(list.colour).color, 12)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(list.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (list.isRoutine) list.schedule.inWords(false) else stringResource(if (list.kind == ChecklistKind.RECURRING) R.string.kind_recurring else R.string.kind_procedure),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val count = counts[list.id] ?: 0
                    Text(pluralStringResource(R.plurals.item_count, count, count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(Modifier.padding(horizontal = sideMargin), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            }
        }
    }
}
