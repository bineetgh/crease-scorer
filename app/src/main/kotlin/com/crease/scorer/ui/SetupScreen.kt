package com.crease.scorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.crease.engine.Format
import com.crease.engine.MatchConfig
import com.crease.engine.PlayerRef
import com.crease.engine.Role
import com.crease.engine.Rules
import com.crease.engine.TeamSheet
import com.crease.scorer.data.CUSTOM
import com.crease.scorer.data.INTERNATIONAL
import com.crease.scorer.data.Repository
import com.crease.scorer.data.TeamEntity
import com.crease.scorer.data.TeamWithCount
import com.crease.scorer.data.VenueEntity
import com.crease.scorer.data.toRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val SIDE_SIZE = 11

/** One side's choices. The first keeper picked takes the gloves unless changed. */
data class SideDraft(
    val team: TeamEntity? = null,
    val squad: List<PlayerRef> = emptyList(),
    val chosen: List<PlayerRef> = emptyList(),
    val captainId: Long? = null,
    val keeperId: Long? = null,
) {
    val captain get() = captainId?.takeIf { id -> chosen.any { it.id == id } } ?: chosen.firstOrNull()?.id
    val keeper get() = keeperId?.takeIf { id -> chosen.any { it.id == id } }
        ?: (chosen.firstOrNull { it.role == Role.WICKETKEEPER } ?: chosen.firstOrNull())?.id
    val ready get() = chosen.size == SIDE_SIZE

    fun toSheet() = TeamSheet(team!!.name, team.shortName, team.colour, chosen, captain!!, keeper!!, team.id)
}

data class SetupDraft(
    val step: Step = Step.MATCH,
    val format: Format = Format.T20,
    val superOver: Boolean = true,
    val testDays: Int = 5,
    val venue: VenueEntity? = null,
    val sides: List<SideDraft> = listOf(SideDraft(), SideDraft()),
    val tossWinner: Int? = null,
    val electedToBat: Boolean? = null,
) {
    enum class Step { MATCH, FIRST_XI, SECOND_XI, TOSS }

    val canContinue get() = when (step) {
        Step.MATCH -> venue != null && sides.all { it.team != null }
        Step.FIRST_XI -> sides[0].ready
        Step.SECOND_XI -> sides[1].ready
        Step.TOSS -> tossWinner != null && electedToBat != null
    }
}

class SetupViewModel(private val repository: Repository) : ViewModel() {
    var draft by mutableStateOf(SetupDraft())
        private set
    private var creating = false

    fun update(change: SetupDraft.() -> SetupDraft) { draft = draft.change() }

    private fun updateSide(index: Int, change: SideDraft.() -> SideDraft) =
        update { copy(sides = sides.mapIndexed { i, side -> if (i == index) side.change() else side }) }

    /** Leagues only play T20, so changing format clears a side that no longer qualifies. */
    fun setFormat(format: Format) = update {
        copy(
            format = format,
            superOver = format == Format.T20,
            sides = sides.map { if (it.team == null || it.team.canPlay(format)) it else SideDraft() },
        )
    }

    fun setTeam(index: Int, team: TeamEntity) {
        viewModelScope.launch {
            val squad = repository.squad(team.id).first().map { it.toRef() }
            // Clear the other side's picks too, in case the squads share a player.
            update { copy(sides = sides.mapIndexed { i, s -> if (i == index) SideDraft(team, squad) else s.copy(chosen = emptyList()) }) }
        }
    }

    /** Picking someone for the first side also removes them from the second, so nobody can play for both. */
    fun toggle(index: Int, player: PlayerRef) {
        updateSide(index) {
            when {
                player in chosen -> copy(chosen = chosen - player)
                chosen.size < SIDE_SIZE -> copy(chosen = chosen + player)
                else -> this
            }
        }
        if (index == 0) updateSide(1) { copy(chosen = chosen.filter { it.id != player.id }) }
    }

    fun setCaptain(index: Int, id: Long) = updateSide(index) { copy(captainId = id) }
    fun setKeeper(index: Int, id: Long) = updateSide(index) { copy(keeperId = id) }

    fun next(onCreated: (Long) -> Unit) {
        if (draft.step != SetupDraft.Step.TOSS) {
            update { copy(step = SetupDraft.Step.entries[step.ordinal + 1]) }
            return
        }
        if (creating) return // Ignores a double tap while the match is being saved.
        creating = true
        val d = draft
        val winner = d.tossWinner!!
        viewModelScope.launch {
            onCreated(
                repository.createMatch(
                    MatchConfig(
                        rules = Rules.of(d.format, d.superOver, d.testDays),
                        teams = d.sides.map { it.toSheet() },
                        venue = d.venue!!.label,
                        tossWinner = winner,
                        battingFirst = if (d.electedToBat == true) winner else 1 - winner,
                    )
                )
            )
        }
    }

    /** Returns false when already on the first step. */
    fun previous(): Boolean {
        if (draft.step == SetupDraft.Step.MATCH) return false
        update { copy(step = SetupDraft.Step.entries[step.ordinal - 1]) }
        return true
    }
}

private fun TeamEntity.canPlay(format: Format) =
    format == Format.T20 || competition == INTERNATIONAL || competition == CUSTOM

@Composable
fun SetupScreen(repository: Repository, onBack: () -> Unit, onCreated: (Long) -> Unit) {
    val vm = viewModel { SetupViewModel(repository) }
    val draft = vm.draft
    val goBack: () -> Unit = { if (!vm.previous()) onBack() }
    BackHandler(enabled = draft.step != SetupDraft.Step.MATCH, onBack = goBack)

    val title = when (draft.step) {
        SetupDraft.Step.MATCH -> "New match"
        SetupDraft.Step.FIRST_XI -> "${draft.sides[0].team?.name} XI"
        SetupDraft.Step.SECOND_XI -> "${draft.sides[1].team?.name} XI"
        SetupDraft.Step.TOSS -> "Toss"
    }
    Page(
        title, goBack,
        bottomBar = {
            Button(
                onClick = { vm.next(onCreated) },
                enabled = draft.canContinue,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            ) {
                Text(
                    when (draft.step) {
                        SetupDraft.Step.MATCH -> "Pick the teams' players"
                        SetupDraft.Step.TOSS -> "Start match"
                        else -> "Continue"
                    }
                )
            }
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        when (draft.step) {
            SetupDraft.Step.MATCH -> MatchStep(repository, vm, modifier)
            SetupDraft.Step.FIRST_XI -> SquadStep(vm, 0, modifier)
            SetupDraft.Step.SECOND_XI -> SquadStep(vm, 1, modifier)
            SetupDraft.Step.TOSS -> TossStep(vm, modifier)
        }
    }
}

private sealed interface Picking {
    data class Team(val index: Int) : Picking
    data object Venue : Picking
}

@Composable
private fun MatchStep(repository: Repository, vm: SetupViewModel, modifier: Modifier) {
    val draft = vm.draft
    val teams by repository.teams.collectAsStateWithLifecycle(emptyList())
    val venues by repository.venues.collectAsStateWithLifecycle(emptyList())
    var picking by remember { mutableStateOf<Picking?>(null) }

    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Choices(Format.entries, draft.format, { it.label }) { vm.setFormat(it) }
        if (draft.format == Format.TEST) {
            Choices(listOf(5, 4, 3), draft.testDays, { "$it days" }) { days -> vm.update { copy(testDays = days) } }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Super Over if tied", Modifier.weight(1f))
                Switch(checked = draft.superOver, onCheckedChange = { on -> vm.update { copy(superOver = on) } })
            }
        }
        PickerCard("Team 1", draft.sides[0].team?.name) { picking = Picking.Team(0) }
        PickerCard("Team 2", draft.sides[1].team?.name) { picking = Picking.Team(1) }
        PickerCard("Venue", draft.venue?.label) { picking = Picking.Venue }
    }

    when (val target = picking) {
        is Picking.Team -> TeamPicker(
            teams.filter { it.team.canPlay(draft.format) && it.team.id != draft.sides[1 - target.index].team?.id },
            onDismiss = { picking = null },
        ) { vm.setTeam(target.index, it); picking = null }
        Picking.Venue -> VenuePicker(venues, onDismiss = { picking = null }) { venue ->
            vm.update { copy(venue = venue) }
            picking = null
        }
        null -> Unit
    }
}

@Composable
private fun PickerCard(label: String, value: String?, onClick: () -> Unit) = OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "Choose", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun TeamPicker(teams: List<TeamWithCount>, onDismiss: () -> Unit, onPick: (TeamEntity) -> Unit) = Sheet("Choose a team", onDismiss) {
    val groups = teams.groupBy { it.team.competition }
    val ordered = groups.keys.sortedBy { competitionOrder(it) }
    var competition by remember { mutableStateOf(ordered.firstOrNull()) }
    Choices(ordered, competition, ::competitionName) { competition = it }
    groups[competition].orEmpty().forEach { (team, count) ->
        Row(
            Modifier.fillMaxWidth().clickable(enabled = count >= SIDE_SIZE) { onPick(team) }.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TeamBadge(team.shortName, team.colour)
            Column {
                Text(team.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (count < SIDE_SIZE) "Needs $SIDE_SIZE players; has $count" else squadLine(team, count),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

fun competitionName(key: String) = when (key) { INTERNATIONAL -> "International"; CUSTOM -> "My teams"; else -> key }
fun competitionOrder(key: String) = when (key) { INTERNATIONAL -> "0"; CUSTOM -> "1"; "IPL" -> "2"; else -> "3$key" }
fun squadLine(team: TeamEntity, count: Int) =
    listOf("$count players", team.squadLabel).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun VenuePicker(venues: List<VenueEntity>, onDismiss: () -> Unit, onPick: (VenueEntity) -> Unit) = Sheet("Choose a venue", onDismiss) {
    var query by remember { mutableStateOf("") }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search ground, city or country") }, singleLine = true)
    venues.filter { v -> listOf(v.name, v.city, v.country).any { it.contains(query.trim(), ignoreCase = true) } }
        .groupBy { it.country }
        .forEach { (country, grounds) ->
            Text(country, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            grounds.forEach { Text(it.label, Modifier.fillMaxWidth().clickable { onPick(it) }.padding(vertical = 12.dp)) }
        }
}

/** Squad list grouped by role, with captain and keeper chips on the chosen players. */
@Composable
private fun SquadStep(vm: SetupViewModel, index: Int, modifier: Modifier) {
    val side = vm.draft.sides[index]
    // A shared player can only appear for one side.
    val taken = vm.draft.sides[1 - index].chosen.map { it.id }.toSet().takeIf { index == 1 }.orEmpty()
    Column(modifier) {
        Text(
            "${side.chosen.size} of $SIDE_SIZE chosen, in batting order. C is captain, WK keeps wicket.",
            Modifier.padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(Modifier.weight(1f)) {
            Role.entries.forEach { role ->
                val players = side.squad.filter { it.role == role }
                if (players.isEmpty()) return@forEach
                item { SectionTitle(role.label) }
                items(players, key = { it.id }) { player ->
                    val order = side.chosen.indexOf(player) + 1
                    val chosen = order > 0
                    PlayerRow(
                        player,
                        detail = when {
                            player.id in taken -> "Already picked for the other side"
                            chosen -> "No. $order · ${playerDetail(player.role, player.hand)}"
                            else -> playerDetail(player.role, player.hand)
                        },
                        enabled = player.id !in taken && (chosen || !side.ready),
                        onClick = { vm.toggle(index, player) },
                    ) {
                        if (chosen) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(side.captain == player.id, { vm.setCaptain(index, player.id) }, { Text("C") })
                            FilterChip(side.keeper == player.id, { vm.setKeeper(index, player.id) }, { Text("WK") })
                        }
                        Checkbox(checked = chosen, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun TossStep(vm: SetupViewModel, modifier: Modifier) {
    val draft = vm.draft
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Who won the toss?", style = MaterialTheme.typography.titleMedium)
        Choices(listOf(0, 1), draft.tossWinner, { draft.sides[it].team!!.name }) { winner -> vm.update { copy(tossWinner = winner) } }
        Text("They chose to", style = MaterialTheme.typography.titleMedium)
        Choices(listOf(true, false), draft.electedToBat, { if (it) "Bat" else "Bowl" }) { bat -> vm.update { copy(electedToBat = bat) } }
    }
}
