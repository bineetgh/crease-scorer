package com.crease.scorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crease.scorer.data.MatchEntity
import com.crease.scorer.data.Repository
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    repository: Repository,
    onNewMatch: () -> Unit,
    onOpenMatch: (Long) -> Unit,
    onTeams: () -> Unit,
    onVenues: () -> Unit,
) {
    val matches by repository.matchList.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<MatchEntity?>(null) }
    val (finished, live) = matches.partition { it.finished }

    Page("Crease Scorer", onBack = null) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onNewMatch, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text("New match", Modifier.padding(start = 8.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onTeams, modifier = Modifier.weight(1f)) { Text("Teams") }
                        OutlinedButton(onClick = onVenues, modifier = Modifier.weight(1f)) { Text("Venues") }
                    }
                }
            }
            if (matches.isEmpty()) item {
                Text(
                    "Matches you score appear here. You can leave one at any time and carry on later.",
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            matchSection("In progress", live, onOpenMatch) { deleting = it }
            matchSection("Completed", finished, onOpenMatch) { deleting = it }
        }
    }
    deleting?.let { match ->
        Confirm("Delete this match?", "${match.title} and its scorecard will be removed. This cannot be undone.", "Delete", { deleting = null }) {
            scope.launch { repository.deleteMatch(match.id) }
        }
    }
}

private fun LazyListScope.matchSection(
    title: String, matches: List<MatchEntity>, onOpen: (Long) -> Unit, onDelete: (MatchEntity) -> Unit,
) {
    if (matches.isEmpty()) return
    item { SectionTitle(title) }
    items(matches, key = { it.id }) { match ->
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(match.id) }.padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(match.title, style = MaterialTheme.typography.titleMedium)
                Text(match.status, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "${match.format.label} · ${match.venue} · ${DateFormat.getDateInstance().format(Date(match.createdAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { onDelete(match) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${match.title}") }
        }
        HorizontalDivider()
    }
}
