package com.crease.scorer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.crease.engine.BALLS_PER_OVER
import com.crease.engine.BallRecord
import com.crease.engine.Engine
import com.crease.engine.Extra
import com.crease.engine.Format
import com.crease.engine.Innings
import com.crease.engine.MatchEvent
import com.crease.engine.MatchState
import com.crease.engine.NextInnings
import com.crease.engine.Phase
import com.crease.engine.PlayerRef
import com.crease.engine.summary
import com.crease.scorer.data.Repository
import java.util.Locale
import kotlinx.coroutines.delay

/** Bottom sheets that can be open over the scoring pad. */
private sealed interface Open {
    data class Extras(val extra: Extra) : Open
    data object MoreRuns : Open
    data object Wicket : Open
    data object Actions : Open
}

@Composable
fun ScoringScreen(repository: Repository, matchId: Long, onBack: () -> Unit, onScorecard: () -> Unit) {
    val vm = viewModel(key = "match-$matchId") { ScoringViewModel(repository, matchId) }
    val match = vm.match
    var open by remember { mutableStateOf<Open?>(null) }
    val close: () -> Unit = { open = null }
    val record: (MatchEvent) -> Unit = { vm.record(it); open = null }

    Page(
        title = match?.state?.teams?.joinToString(" v ") { it.shortName } ?: "Match",
        onBack = onBack,
        actions = {
            TextButton(onClick = vm::undo, enabled = match?.events?.isNotEmpty() == true) { Text("Undo") }
            TextButton(onClick = onScorecard) { Text("Scorecard") }
            IconButton(onClick = { open = Open.Actions }, enabled = match?.state?.result == null && match != null) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More match actions")
            }
        },
    ) { padding ->
        val state = match?.state ?: return@Page
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Scoreboard(state)
            state.innings.lastOrNull()?.let { if (state.current != null) AtTheCrease(state, it) }
            when (state.phase) {
                Phase.START_INNINGS -> Engine.nextInnings(state)?.let { InningsStart(state, it, vm::record) }
                Phase.NEED_BATTER -> PickPlayer("Next batter", Engine.availableBatters(state), { battingDetail(state, it) }) {
                    vm.record(MatchEvent.NewBatter(it.id))
                }
                Phase.NEED_BOWLER -> PickPlayer("Next bowler", bowlersFirst(state), { bowlingDetail(state, it) }) {
                    vm.record(MatchEvent.NewBowler(it.id))
                }
                Phase.READY -> ScoringPad(vm::record, onOpen = { open = it })
                Phase.FINISHED -> Button(onClick = onScorecard, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("View scorecard") }
            }
        }
        when (val sheet = open) {
            is Open.Extras -> ExtrasSheet(sheet.extra, close, record)
            Open.MoreRuns -> MoreRunsSheet(close, record)
            Open.Wicket -> WicketSheet(state, close, record)
            Open.Actions -> ActionsSheet(state, vm::replacementOptions, close, record)
            null -> Unit
        }
    }

    vm.message?.let {
        AlertDialog(
            onDismissRequest = vm::messageShown,
            title = { Text("Not allowed") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = vm::messageShown) { Text("OK") } },
        )
    }
}

// ---- Scoreboard ----

@Composable
private fun Scoreboard(state: MatchState) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(Board.Background).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    val innings = state.innings.lastOrNull()
    if (innings != null) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(inningsTitle(state, innings), color = Board.Muted, style = MaterialTheme.typography.labelLarge)
                Text(innings.score, color = Board.Text, style = BoardScore, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    innings.overs + (innings.oversLimit?.let { " / $it ov" } ?: " ov"),
                    color = Board.Text, style = MaterialTheme.typography.titleLarge.merge(Figures),
                )
                Text("Run rate ${rate(innings.runRate)}", color = Board.Muted, style = Figures)
                innings.requiredRate?.takeIf { state.current != null }?.let { Text("Required ${rate(it)}", color = Board.Muted, style = Figures) }
            }
        }
        previousScores(state)?.let { Text(it, color = Board.Muted, style = Figures) }
    }
    Text(state.summary(), color = Board.Text, style = MaterialTheme.typography.titleMedium)
    state.current?.let { i ->
        conditions(state, i).forEach { Text(it, color = Board.Muted, style = MaterialTheme.typography.bodyMedium) }
        if (i.freeHitNext) Text("FREE HIT", color = Board.Alert, fontWeight = FontWeight.Black)
    }
}

fun inningsTitle(state: MatchState, innings: Innings): String {
    val team = state.teams[innings.battingTeam].name
    if (innings.superOver > 0) return "$team · Super Over ${innings.superOver}"
    if (state.rules.inningsPerSide == 1) return team
    val number = state.mainInnings.filter { it.battingTeam == innings.battingTeam }.indexOf(innings) + 1
    return "$team · ${if (number == 1) "1st" else "2nd"} innings" + if (innings.followOn) " (f/o)" else ""
}

private fun previousScores(state: MatchState): String? =
    state.innings.dropLast(1).takeIf { it.isNotEmpty() }?.joinToString("   ") {
        "${state.teams[it.battingTeam].shortName} ${it.score}${if (it.closed == "Declared") "d" else ""}"
    }

/** Live playing-condition reminders: fielding restrictions, ball changes and the day's overs. */
private fun conditions(state: MatchState, innings: Innings): List<String> = buildList {
    if (innings.superOver == 0) {
        state.rules.powerplays(innings.oversLimit).firstOrNull { innings.balls in it.fromBall until it.untilBall }
            ?.let { add("${it.label}: up to ${it.maxOutside} fielders outside the circle") }
        state.rules.singleBallFromOver(innings.oversLimit)?.let {
            if (innings.balls == it * BALLS_PER_OVER) add("Choose one of the two balls to use from here to the end")
        }
    }
    if (state.rules.days > 1) {
        add("Day ${state.day}: ${state.ballsToday() / BALLS_PER_OVER} of ${state.rules.oversPerDay} overs")
        if (Engine.newBallDue(state)) add("New ball available")
    }
}

private fun rate(value: Double) = String.format(Locale.US, "%.2f", value)

// ---- Batters, bowler and this over ----

@Composable
private fun AtTheCrease(state: MatchState, innings: Innings) = Column(
    Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    listOfNotNull(innings.striker, innings.nonStriker).forEach { id ->
        innings.batter(id)?.let { b ->
            CreaseLine(
                state.name(id) + if (id == innings.striker) " *" else "", "${b.runs} (${b.balls})",
                strong = id == innings.striker,
            )
        }
    }
    innings.bowler?.let { innings.bowlerLine(it) }?.let { b ->
        CreaseLine(state.name(b.player), "${b.overs}-${b.maidens}-${b.runs}-${b.wickets}", strong = false)
    }
    val over = innings.currentOver.ifEmpty { innings.log.takeLastWhile { it.over == innings.log.last().over } }
    if (over.isNotEmpty()) {
        Text(
            if (innings.currentOver.isEmpty()) "Last over" else "This over",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { over.forEach { BallChip(it) } }
    }
}

@Composable
private fun CreaseLine(name: String, figures: String, strong: Boolean) = Row(Modifier.fillMaxWidth()) {
    val weight = if (strong) FontWeight.Bold else FontWeight.Normal
    Text(name, Modifier.weight(1f), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(figures, style = Figures, fontWeight = weight)
}

@Composable
fun BallChip(ball: BallRecord) {
    val colour = when {
        ball.wicket != null -> BallColours.Wicket
        ball.boundary && ball.runs == 6 -> BallColours.Six
        ball.boundary -> BallColours.Four
        else -> null
    }
    Text(
        ball.label,
        Modifier.clip(RoundedCornerShape(16.dp)).background(colour ?: MaterialTheme.colorScheme.surfaceVariant)
            .widthIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        color = if (colour != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
        style = Figures, textAlign = TextAlign.Center,
    )
}

// ---- Scoring pad ----

@Composable
private fun ScoringPad(record: (MatchEvent) -> Unit, onOpen: (Open) -> Unit) = Column(
    Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    PadRow {
        listOf(0, 1, 2, 3).forEach { RunButton("$it", Modifier.weight(1f)) { record(MatchEvent.Delivery(it)) } }
    }
    PadRow {
        RunButton("4", Modifier.weight(1f)) { record(MatchEvent.Delivery(4, boundary = true)) }
        RunButton("6", Modifier.weight(1f)) { record(MatchEvent.Delivery(6, boundary = true)) }
        PadButton("Other runs", Modifier.weight(2f)) { onOpen(Open.MoreRuns) }
    }
    PadRow {
        PadButton("Wide", Modifier.weight(1f)) { onOpen(Open.Extras(Extra.WIDE)) }
        PadButton("No-ball", Modifier.weight(1f)) { onOpen(Open.Extras(Extra.NO_BALL)) }
    }
    PadRow {
        PadButton("Byes", Modifier.weight(1f)) { onOpen(Open.Extras(Extra.BYE)) }
        PadButton("Leg byes", Modifier.weight(1f)) { onOpen(Open.Extras(Extra.LEG_BYE)) }
    }
    Button(
        onClick = { onOpen(Open.Wicket) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(bottom = 4.dp),
        colors = ButtonDefaults.buttonColors(containerColor = BallColours.Wicket, contentColor = Color.White),
    ) { Text("Wicket", style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun PadRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
private fun RunButton(text: String, modifier: Modifier, onClick: () -> Unit) =
    FilledTonalButton(onClick, modifier.heightIn(min = 60.dp), shape = RoundedCornerShape(12.dp)) {
        Text(text, style = MaterialTheme.typography.headlineSmall.merge(Figures))
    }

@Composable
private fun PadButton(text: String, modifier: Modifier, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp)) { Text(text, maxLines = 1) }

// ---- Choosing players ----

@Composable
fun ColumnScope.PickPlayer(title: String, players: List<PlayerRef>, detail: (PlayerRef) -> String, onPick: (PlayerRef) -> Unit) {
    SectionTitle(title)
    players.forEach { PlayerRow(it, detail = detail(it), onClick = { onPick(it) }) }
}

private fun battingDetail(state: MatchState, player: PlayerRef): String {
    val line = state.current?.batter(player.id)
    return if (line?.retiredHurt == true) "Retired hurt on ${line.runs} (${line.balls})" else playerDetail(player.role, player.hand)
}

private fun bowlingDetail(state: MatchState, player: PlayerRef): String =
    state.current?.bowlerLine(player.id)?.let { "${it.overs}-${it.maidens}-${it.runs}-${it.wickets}" }
        ?: playerDetail(player.role, player.hand)

/** Those already bowling come first, then recognised bowlers. */
private fun bowlersFirst(state: MatchState) = Engine.availableBowlers(state).sortedWith(
    compareByDescending<PlayerRef> { state.current?.bowlerLine(it.id)?.balls ?: 0 }.thenByDescending { it.role.ordinal }
)

private enum class Slot(val label: String) { STRIKER("On strike"), NON_STRIKER("Non-striker"), BOWLER("Opening bowler") }

@Composable
private fun InningsStart(state: MatchState, next: NextInnings, record: (MatchEvent) -> Unit) {
    // Keyed so every new innings starts with empty choices.
    var followOn by remember(state.innings.size) { mutableStateOf(false) }
    var picks by remember(state.innings.size, followOn) { mutableStateOf(emptyMap<Slot, PlayerRef>()) }
    var choosing by remember { mutableStateOf<Slot?>(null) }
    val batting = if (followOn) 1 - next.battingTeam else next.battingTeam

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.rules.format == Format.T20 && state.mainInnings.size == 1) BreakTimer()
        if (next.followOnAvailable) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Enforce the follow-on", Modifier.weight(1f))
            Switch(checked = followOn, onCheckedChange = { followOn = it })
        }
        val stage = if (next.superOver > 0) "Super Over ${next.superOver}: " else ""
        val chase = next.target?.let { ", chasing $it" }.orEmpty()
        Text("$stage${state.teams[batting].name} to bat$chase", style = MaterialTheme.typography.titleMedium)
        Slot.entries.forEach { slot ->
            OutlinedButton(onClick = { choosing = slot }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(12.dp)) {
                Text(slot.label, Modifier.weight(1f))
                Text(picks[slot]?.name ?: "Choose", fontWeight = FontWeight.Bold)
            }
        }
        Button(
            enabled = picks.size == Slot.entries.size,
            onClick = {
                record(MatchEvent.StartInnings(picks.getValue(Slot.STRIKER).id, picks.getValue(Slot.NON_STRIKER).id, picks.getValue(Slot.BOWLER).id, followOn))
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Start innings") }
    }

    choosing?.let { slot ->
        val options = when {
            slot != Slot.BOWLER -> Engine.openingBatters(state, batting, next.superOver)
            followOn -> Engine.openingBatters(state, 1 - batting)
            else -> Engine.availableBowlers(state)
        }.filter { p -> picks.none { (other, chosen) -> other != slot && chosen.id == p.id } }
        Sheet(slot.label, { choosing = null }) {
            val ordered = if (slot == Slot.BOWLER) options.sortedByDescending { it.role.ordinal } else options
            ordered.forEach { p -> PlayerRow(p, onClick = { picks = picks + (slot to p); choosing = null }) }
        }
    }
}

private const val BREAK_MILLIS = 15 * 60_000L

/** T20 innings interval, fixed at 15 minutes by the October 2026 playing conditions. */
@Composable
private fun BreakTimer() {
    var endsAt by rememberSaveable { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endsAt) {
        while (now < endsAt) { delay(500); now = System.currentTimeMillis() }
    }
    if (endsAt == 0L) {
        OutlinedButton(onClick = { now = System.currentTimeMillis(); endsAt = now + BREAK_MILLIS }) { Text("Start 15-minute break timer") }
    } else {
        val seconds = ((endsAt - now).coerceAtLeast(0) + 999) / 1000
        Text(
            if (seconds == 0L) "Break over" else String.format(Locale.US, "Break: %d:%02d left", seconds / 60, seconds % 60),
            style = MaterialTheme.typography.titleMedium.merge(Figures),
        )
    }
}
