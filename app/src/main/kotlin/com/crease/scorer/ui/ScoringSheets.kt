package com.crease.scorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.crease.engine.Dismissal
import com.crease.engine.Engine
import com.crease.engine.Extra
import com.crease.engine.MatchEvent
import com.crease.engine.MatchState
import com.crease.engine.Phase
import com.crease.engine.PlayerRef
import com.crease.engine.Wicket

private val Extra.label get() = when (this) {
    Extra.NONE -> "Normal ball"
    Extra.BYE -> "Byes"
    Extra.LEG_BYE -> "Leg byes"
    Extra.WIDE -> "Wide"
    Extra.NO_BALL -> "No-ball"
    Extra.NO_BALL_BYE -> "No-ball, byes"
    Extra.NO_BALL_LEG_BYE -> "No-ball, leg byes"
}

/** Runs for a wide, no-ball, bye or leg bye. The automatic extra run is added by the engine. */
@Composable
fun ExtrasSheet(initial: Extra, onDismiss: () -> Unit, record: (MatchEvent) -> Unit) = Sheet(initial.label, onDismiss) {
    var extra by remember { mutableStateOf(initial) }
    if (initial == Extra.NO_BALL) {
        Text("Runs came from")
        Choices(
            listOf(Extra.NO_BALL, Extra.NO_BALL_BYE, Extra.NO_BALL_LEG_BYE), extra,
            { when (it) { Extra.NO_BALL -> "The bat"; Extra.NO_BALL_BYE -> "Byes"; else -> "Leg byes" } },
        ) { extra = it }
    }
    Text(if (extra.isLegal) "Runs taken" else "Runs on top of the 1 for the ${initial.label.lowercase()}")
    Choices((if (extra == Extra.BYE || extra == Extra.LEG_BYE) 1..5 else 0..5).toList(), null, { "$it" }) { runs ->
        // With no runs, a no-ball is the same whichever way the runs would have come.
        record(MatchEvent.Delivery(runs, if (runs == 0 && initial == Extra.NO_BALL) Extra.NO_BALL else extra))
    }
    Text("Reached the boundary")
    Choices(if (extra == Extra.NO_BALL) listOf(4, 6) else listOf(4), null, { "$it" }) { runs ->
        record(MatchEvent.Delivery(runs, extra, boundary = true))
    }
}

/** Uncommon totals off the bat: all-run fours and overthrows. */
@Composable
fun MoreRunsSheet(onDismiss: () -> Unit, record: (MatchEvent) -> Unit) = Sheet("Other runs", onDismiss) {
    Text("All run, or including overthrows. These do not count as a boundary four or six.")
    Choices((4..10).toList(), null, { "$it" }) { record(MatchEvent.Delivery(it)) }
}

@Composable
fun WicketSheet(state: MatchState, onDismiss: () -> Unit, record: (MatchEvent) -> Unit) = Sheet("Wicket", onDismiss) {
    val innings = state.current ?: return@Sheet
    val striker = innings.striker ?: return@Sheet
    val nonStriker = innings.nonStriker ?: return@Sheet
    val keeper = state.teams[innings.fieldingTeam].keeperId
    var extra by remember { mutableStateOf(Extra.NONE) }
    var kind by remember { mutableStateOf<Dismissal?>(null) }
    var out by remember { mutableStateOf(striker) }
    var runs by remember { mutableStateOf(0) }
    var strikersEnd by remember { mutableStateOf(true) }
    var fielder by remember { mutableStateOf<Long?>(null) }

    Text("Delivery")
    Choices(Extra.entries, extra, { it.label }) { chosen ->
        extra = chosen
        if (kind !in Dismissal.allowed(chosen, innings.freeHitNext)) kind = null
    }
    Text(if (innings.freeHitNext) "How out (free hit)" else "How out")
    Choices(Dismissal.allowed(extra, innings.freeHitNext).toList(), kind, { it.label }) { chosen ->
        kind = chosen
        fielder = keeper.takeIf { chosen == Dismissal.STUMPED }
        if (!chosen.eitherBatter) out = striker
        if (!chosen.allowsRuns) runs = 0
    }
    val chosenKind = kind ?: return@Sheet
    if (chosenKind.eitherBatter) {
        Text("Who is out")
        Choices(listOf(striker, nonStriker), out, state::name) { out = it }
        Text("Runs completed")
        Choices((0..4).toList(), runs, { "$it" }) { runs = it }
        Text("The new batter comes in at")
        Choices(listOf(true, false), strikersEnd, { if (it) "Striker's end" else "Bowler's end" }) { strikersEnd = it }
    }
    if (chosenKind.needsFielder) {
        Text("Fielder")
        val active = state.teams[innings.fieldingTeam].players.filterNot { it.id in state.replacements.values }
        Choices(listOf<PlayerRef?>(null) + active, active.firstOrNull { it.id == fielder }, { it?.name ?: "Substitute" }) { fielder = it?.id }
    }
    Button(
        onClick = { record(MatchEvent.Delivery(runs, extra, wicket = Wicket(chosenKind, out, fielder, strikersEnd))) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Record wicket") }
}

/** Second page of the actions sheet, for actions that need a choice or some text. */
private enum class Action(val title: String) {
    CHANGE_BOWLER("Replace the bowler mid-over"),
    PENALTY("Award 5 penalty runs"),
    TIME("Time-wasting offence"),
    TIMED_OUT("Batter timed out"),
    REVISE("Revise overs or target"),
    REPLACE("Concussion replacement"),
    CLOSE("Close the innings"),
    END("End the match early"),
}

@Composable
fun ActionsSheet(
    state: MatchState,
    replacementOptions: suspend (Int) -> List<PlayerRef>,
    onDismiss: () -> Unit,
    record: (MatchEvent) -> Unit,
) {
    var action by remember { mutableStateOf<Action?>(null) }
    val innings = state.current
    Sheet(action?.title ?: "Match actions", onDismiss) {
        when (action) {
            null -> {
                if (innings != null) {
                    if (state.phase == Phase.READY) {
                        ActionRow("Swap strike") { record(MatchEvent.SwapStrike) }
                        if (innings.currentOver.isNotEmpty()) ActionRow(Action.CHANGE_BOWLER.title) { action = Action.CHANGE_BOWLER }
                    }
                    listOfNotNull(innings.striker, innings.nonStriker).forEach { id ->
                        ActionRow("${state.name(id)} retires hurt") { record(MatchEvent.RetireHurt(id)) }
                        ActionRow("${state.name(id)} retires out") { record(MatchEvent.WicketWithoutBall(id, Dismissal.RETIRED_OUT)) }
                    }
                    innings.nonStriker?.takeIf { state.phase == Phase.READY }?.let { id ->
                        ActionRow("${state.name(id)} run out before the ball is bowled") {
                            record(MatchEvent.WicketWithoutBall(id, Dismissal.RUN_OUT, innings.bowler))
                        }
                    }
                    if (state.phase == Phase.NEED_BATTER && innings.wickets > 0) ActionRow(Action.TIMED_OUT.title) { action = Action.TIMED_OUT }
                    ActionRow(Action.PENALTY.title) { action = Action.PENALTY }
                    ActionRow(Action.TIME.title) { action = Action.TIME }
                    if (Engine.newBallDue(state)) ActionRow("Take the new ball") { record(MatchEvent.NewBall) }
                    if (!state.rules.isLimitedOvers && innings.target == null) ActionRow("Declare") { record(MatchEvent.Declare) }
                    ActionRow(Action.CLOSE.title) { action = Action.CLOSE }
                }
                val superOver = Engine.nextInnings(state)?.superOver ?: innings?.superOver ?: 0
                if (state.rules.isLimitedOvers && superOver == 0) ActionRow(Action.REVISE.title) { action = Action.REVISE }
                ActionRow(Action.REPLACE.title) { action = Action.REPLACE }
                if (state.rules.days > 1) ActionRow(if (state.day == state.rules.days) "End the final day (match drawn)" else "End day ${state.day}") {
                    record(MatchEvent.EndDay)
                }
                ActionRow(Action.END.title) { action = Action.END }
            }
            Action.CHANGE_BOWLER -> Engine.availableBowlers(state).forEach { p -> PlayerRow(p, onClick = { record(MatchEvent.NewBowler(p.id)) }) }
            Action.TIMED_OUT -> Engine.availableBatters(state).forEach { p ->
                PlayerRow(p, onClick = { record(MatchEvent.WicketWithoutBall(p.id, Dismissal.TIMED_OUT)) })
            }
            Action.PENALTY -> {
                Text("Award to")
                state.teams.forEachIndexed { i, team -> ActionRow(team.name) { record(MatchEvent.Penalty(i)) } }
            }
            Action.TIME -> {
                Text("Each side gets two warnings an innings. The third and later offences cost 5 runs.")
                ActionRow("Batting side (${innings?.battingWarnings ?: 0} so far)") { record(MatchEvent.TimeWasting(byBattingSide = true)) }
                ActionRow("Fielding side (${innings?.fieldingWarnings ?: 0} so far)") { record(MatchEvent.TimeWasting(byBattingSide = false)) }
            }
            Action.REVISE -> ReviseForm(state, record)
            Action.REPLACE -> ReplaceForm(state, replacementOptions, record)
            Action.CLOSE -> {
                Text("Use this when rain ends the innings, or the remaining batters cannot bat.")
                ActionRow("Rain or other interruption") { record(MatchEvent.CloseInnings("Interrupted")) }
                ActionRow("Remaining batters unable to bat") { record(MatchEvent.CloseInnings("Batters unavailable")) }
            }
            Action.END -> EndForm(state, record)
        }
    }
}

@Composable
private fun ActionRow(text: String, onClick: () -> Unit) = TextButton(onClick, Modifier.fillMaxWidth()) {
    Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) = OutlinedTextField(
    value, { text -> onChange(text.filter { it.isDigit() }.take(4)) }, modifier,
    label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
)

@Composable
private fun ReviseForm(state: MatchState, record: (MatchEvent) -> Unit) {
    val chasing = state.current?.target != null || (state.current == null && state.mainInnings.isNotEmpty())
    var overs by remember { mutableStateOf("${state.current?.oversLimit ?: state.nextOversLimit}") }
    var target by remember { mutableStateOf("") }
    Text(
        if (chasing) "Enter the figures from the official DLS sheet. The app does not calculate them."
        else "Sets the overs for this innings and the next."
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        NumberField("Overs", overs, Modifier.weight(1f)) { overs = it }
        if (chasing) NumberField("New target", target, Modifier.weight(1f)) { target = it }
    }
    Button(onClick = { record(MatchEvent.Revise(overs.toInt(), target.toIntOrNull())) }, enabled = overs.toIntOrNull() != null) { Text("Apply") }
}

@Composable
private fun ReplaceForm(state: MatchState, options: suspend (Int) -> List<PlayerRef>, record: (MatchEvent) -> Unit) {
    var team by remember { mutableStateOf(0) }
    var out by remember { mutableStateOf<PlayerRef?>(null) }
    val squad by produceState(emptyList<PlayerRef>(), team) { value = options(team) }
    Choices(listOf(0, 1), team, { state.teams[it].name }) { team = it; out = null }
    val leaving = out
    if (leaving == null) {
        Text("Who is leaving the match?")
        state.teams[team].players.filterNot { it.id in state.replacements.values }.forEach { p -> PlayerRow(p, onClick = { out = p }) }
    } else {
        Text("Who replaces ${leaving.name}?")
        if (squad.isEmpty()) Text("No one else is in this squad. Add players under Teams.")
        squad.forEach { p -> PlayerRow(p, onClick = { record(MatchEvent.Replace(team, leaving.id, p)) }) }
    }
}

@Composable
private fun EndForm(state: MatchState, record: (MatchEvent) -> Unit) {
    var reason by remember { mutableStateOf("") }
    OutlinedTextField(reason, { reason = it }, Modifier.fillMaxWidth(), label = { Text("Reason, such as rain (optional)") }, singleLine = true)
    ActionRow(if (state.rules.isLimitedOvers) "No result" else "Match drawn") { record(MatchEvent.EndMatch(reason)) }
    state.teams.forEachIndexed { i, team -> ActionRow("${team.name} win") { record(MatchEvent.EndMatch(reason, i)) } }
}
