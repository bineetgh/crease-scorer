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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.crease.engine.Hand
import com.crease.engine.Role
import com.crease.scorer.data.CUSTOM
import com.crease.scorer.data.PlayerEntity
import com.crease.scorer.data.Repository
import com.crease.scorer.data.TeamEntity
import com.crease.scorer.data.VenueEntity
import com.crease.scorer.data.toRef
import kotlinx.coroutines.launch

@Composable
fun TeamsScreen(repository: Repository, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val teams by repository.teams.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    val groups = teams.groupBy { it.team.competition }.toList().sortedBy { competitionOrder(it.first) }

    Page("Teams", onBack, actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = "Add a team") } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            groups.forEach { (competition, members) ->
                item { SectionTitle(competitionName(competition)) }
                items(members, key = { it.team.id }) { (team, count) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(team.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TeamBadge(team.shortName, team.colour)
                        Column {
                            Text(team.name, style = MaterialTheme.typography.bodyLarge)
                            Text(squadLine(team, count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (adding) TeamForm(TeamEntity(name = "", shortName = "", competition = CUSTOM, colour = "1E5B47"), { adding = false }) { team ->
        adding = false
        scope.launch { onOpen(repository.saveTeam(team)) }
    }
}

@Composable
private fun TeamForm(initial: TeamEntity, onDismiss: () -> Unit, onSave: (TeamEntity) -> Unit) =
    Sheet(if (initial.id == 0L) "New team" else "Edit team", onDismiss) {
        var name by remember { mutableStateOf(initial.name) }
        var short by remember { mutableStateOf(initial.shortName) }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Team name") }, singleLine = true)
        OutlinedTextField(short, { short = it.uppercase().take(4) }, Modifier.fillMaxWidth(), label = { Text("Short name, up to 4 letters") }, singleLine = true)
        Button(
            onClick = { onSave(initial.copy(name = name.trim(), shortName = short.trim())) },
            enabled = name.isNotBlank() && short.isNotBlank(), modifier = Modifier.fillMaxWidth(),
        ) { Text("Save team") }
    }

@Composable
fun TeamScreen(repository: Repository, teamId: Long, onBack: () -> Unit) {
    val team by remember(teamId) { repository.team(teamId) }.collectAsStateWithLifecycle(null)
    val squad by remember(teamId) { repository.squad(teamId) }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<PlayerEntity?>(null) }
    var editingTeam by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Page(
        team?.name ?: "Team", onBack,
        actions = {
            IconButton(onClick = { editing = PlayerEntity(name = "", role = Role.BATTER) }) { Icon(Icons.Filled.Add, contentDescription = "Add a player") }
            IconButton(onClick = { editingTeam = true }) { Icon(Icons.Filled.Edit, contentDescription = "Edit team name") }
            if (team?.competition == CUSTOM) IconButton(onClick = { deleting = true }) { Icon(Icons.Filled.Delete, contentDescription = "Delete team") }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            team?.let { t ->
                item { Text(squadLine(t, squad.size), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (squad.isEmpty()) item { Text("Add at least 11 players to use this team in a match.", Modifier.padding(16.dp)) }
            Role.entries.forEach { role ->
                val players = squad.filter { it.role == role }
                if (players.isEmpty()) return@forEach
                item { SectionTitle("${role.label} (${players.size})") }
                items(players, key = { it.id }) { player -> PlayerRow(player.toRef(), onClick = { editing = player }) }
            }
        }
    }

    editing?.let { player ->
        PlayerForm(
            repository, player, onDismiss = { editing = null },
            onRemove = { scope.launch { repository.removeFromTeam(teamId, player.id) }; editing = null },
        ) { saved ->
            scope.launch { repository.savePlayer(teamId, saved) }
            editing = null
        }
    }
    team?.takeIf { editingTeam }?.let { t ->
        TeamForm(t, { editingTeam = false }) { saved -> scope.launch { repository.saveTeam(saved) }; editingTeam = false }
    }
    if (deleting) Confirm("Delete this team?", "Scorecards already saved keep their players.", "Delete", { deleting = false }) {
        scope.launch { repository.deleteTeam(teamId); onBack() }
    }
}

/** Adds or edits a player. While adding, matching existing players are offered to avoid duplicates. */
@Composable
private fun PlayerForm(
    repository: Repository, initial: PlayerEntity, onDismiss: () -> Unit, onRemove: () -> Unit, onSave: (PlayerEntity) -> Unit,
) = Sheet(if (initial.id == 0L) "Add player" else "Edit player", onDismiss) {
    var name by remember { mutableStateOf(initial.name) }
    var role by remember { mutableStateOf(initial.role) }
    var hand by remember { mutableStateOf(initial.hand) }
    val matches by produceState(emptyList<PlayerEntity>(), name) {
        value = if (initial.id == 0L && name.trim().length >= 3) repository.searchPlayers(name.trim()).take(5) else emptyList()
    }
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
    if (matches.isNotEmpty()) {
        Text("Already in the app. Tap to add:")
        matches.forEach { PlayerRow(it.toRef(), onClick = { onSave(it) }) }
        HorizontalDivider()
    }
    Text("Role")
    Choices(Role.entries, role, { it.short }) { role = it }
    Text("Batting hand")
    Choices(listOf(Hand.RIGHT, Hand.LEFT, null), hand, { it?.label ?: "Not known" }) { hand = it }
    Button(
        onClick = { onSave(initial.copy(name = name.trim(), role = role, hand = hand)) },
        enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth(),
    ) { Text("Save player") }
    if (initial.id != 0L) {
        Text(
            "Changes apply to every team this player is in.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onRemove) { Text("Remove from this team") }
    }
}

@Composable
fun VenuesScreen(repository: Repository, onBack: () -> Unit) {
    val venues by repository.venues.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<VenueEntity?>(null) }

    Page("Venues", onBack, actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, contentDescription = "Add a venue") } }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
            venues.groupBy { it.country }.forEach { (country, grounds) ->
                item { SectionTitle(country) }
                items(grounds, key = { it.id }) { venue ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(venue.label, Modifier.weight(1f))
                        IconButton(onClick = { deleting = venue }) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${venue.name}") }
                    }
                }
            }
        }
    }
    deleting?.let { venue ->
        Confirm("Delete ${venue.name}?", "Matches already scored there keep the name.", "Delete", { deleting = null }) {
            scope.launch { repository.deleteVenue(venue.id) }
        }
    }
    if (adding) Sheet("Add venue", { adding = false }) {
        var name by remember { mutableStateOf("") }
        var city by remember { mutableStateOf("") }
        var country by remember { mutableStateOf("") }
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Ground name") }, singleLine = true)
        OutlinedTextField(city, { city = it }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true)
        OutlinedTextField(country, { country = it }, Modifier.fillMaxWidth(), label = { Text("Country") }, singleLine = true)
        Button(
            onClick = {
                scope.launch { repository.addVenue(VenueEntity(name = name.trim(), city = city.trim(), country = country.trim().ifEmpty { "Other" })) }
                adding = false
            },
            enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth(),
        ) { Text("Save venue") }
    }
}
