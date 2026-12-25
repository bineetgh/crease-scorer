package com.crease.scorer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.crease.engine.Innings
import com.crease.engine.MatchState
import com.crease.engine.commentary
import com.crease.engine.dismissalText
import com.crease.engine.oversText
import com.crease.engine.summary
import com.crease.scorer.data.Repository
import java.util.Locale

private enum class CardTab(val label: String) { CARD("Scorecard"), COMMENTARY("Commentary"), OVERS("Overs") }

@Composable
fun ScorecardScreen(repository: Repository, matchId: Long, onBack: () -> Unit) {
    val state by produceState<MatchState?>(null, matchId) { value = repository.load(matchId)?.state }
    var tab by rememberSaveable { mutableStateOf(CardTab.CARD) }
    var chosen by rememberSaveable { mutableIntStateOf(-1) } // -1 follows the latest innings.

    Page("Scorecard", onBack) { padding ->
        val match = state ?: return@Page
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(match.teams.joinToString(" v ") { it.name }, style = MaterialTheme.typography.titleMedium)
                Text(match.summary(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                Text(
                    "${match.rules.format.label} · ${match.config.venue}\n${tossLine(match)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TabRow(selectedTabIndex = tab.ordinal) {
                CardTab.entries.forEach { Tab(selected = it == tab, onClick = { tab = it }, text = { Text(it.label) }) }
            }
            val index = if (chosen in match.innings.indices) chosen else match.innings.lastIndex
            val innings = match.innings.getOrNull(index)
            if (innings == null) {
                Text("No play yet. The scorecard fills in once the first innings starts.", Modifier.padding(16.dp))
            } else {
                Choices(match.innings.indices.toList(), index, { inningsTitle(match, match.innings[it]) }, Modifier.padding(horizontal = 16.dp)) { chosen = it }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                    when (tab) {
                        CardTab.CARD -> card(match, innings)
                        CardTab.COMMENTARY -> commentaryLines(match, innings)
                        CardTab.OVERS -> overs(match, innings)
                    }
                }
            }
        }
    }
}

private fun tossLine(match: MatchState): String {
    val c = match.config
    return "${c.teams[c.tossWinner].name} won the toss and chose to ${if (c.battingFirst == c.tossWinner) "bat" else "bowl"}"
}

private fun one(value: Double) = String.format(Locale.US, "%.1f", value)

/** A name column followed by right-aligned figures of fixed width, so rows line up under their header. */
@Composable
private fun Line(name: String, figures: List<String>, detail: String? = null, header: Boolean = false, column: Dp = 38.dp) {
    val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
    val colour = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = style, color = colour)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        figures.forEachIndexed { i, figure ->
            Text(
                figure, Modifier.width(if (i == figures.lastIndex) column + 10.dp else column), color = colour,
                style = style.merge(Figures), textAlign = TextAlign.End, maxLines = 1,
                fontWeight = if (!header && i == 0) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

private fun LazyListScope.card(match: MatchState, innings: Innings) {
    val side = match.teams[innings.battingTeam]
    item { Line("Batting", listOf("R", "B", "4s", "6s", "SR"), header = true) }
    items(innings.batting) { b ->
        val marks = (if (b.player == side.captainId) " (c)" else "") + if (b.player == side.keeperId) " (wk)" else ""
        Line(match.name(b.player) + marks, listOf("${b.runs}", "${b.balls}", "${b.fours}", "${b.sixes}", one(b.strikeRate)), match.dismissalText(b))
        HorizontalDivider()
    }
    item {
        val e = innings.extras
        Line("Extras", listOf("${e.total}"), "b ${e.byes}, lb ${e.legByes}, w ${e.wides}, nb ${e.noBalls}, p ${e.penalties}")
        Line("Total", listOf(innings.score), "${innings.overs} overs, run rate ${one(innings.runRate)}", column = 80.dp)
        val batted = innings.batting.map { it.player }.toSet()
        val yetToBat = side.players.filter { it.id !in batted && it.id !in match.replacements.values }
        if (yetToBat.isNotEmpty()) Text(
            "${if (innings.closed == null) "Yet to bat" else "Did not bat"}: ${yetToBat.joinToString { it.name }}",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
        )
        SectionTitle("Bowling")
        Line("Bowler", listOf("O", "M", "R", "W", "Econ"), header = true)
    }
    items(innings.bowling) { b ->
        val extras = listOfNotNull("${b.wides} wd".takeIf { b.wides > 0 }, "${b.noBalls} nb".takeIf { b.noBalls > 0 }).joinToString(", ")
        Line(match.name(b.player), listOf(b.overs, "${b.maidens}", "${b.runs}", "${b.wickets}", one(b.economy)), extras.ifEmpty { null })
        HorizontalDivider()
    }
    if (innings.fall.isNotEmpty()) {
        item { SectionTitle("Fall of wickets") }
        items(innings.fall) { Line(match.name(it.player), listOf("${it.score}/${it.number}", "${oversText(it.balls)} ov"), column = 64.dp) }
    }
    item { SectionTitle("Partnerships") }
    items(innings.partnerships) { p -> Line(p.batters.joinToString(" and ") { match.name(it) }, listOf("${p.runs}", "(${p.balls})"), column = 48.dp) }
}

private fun LazyListScope.commentaryLines(match: MatchState, innings: Innings) = items(innings.log.asReversed()) { ball ->
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${ball.over}.${ball.ballInOver}", Modifier.width(44.dp), style = Figures)
        BallChip(ball)
        Text(match.commentary(ball), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun LazyListScope.overs(match: MatchState, innings: Innings) = items(innings.log.groupBy { it.over }.entries.reversed()) { (over, balls) ->
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val runs = balls.sumOf { it.runs + it.extra.automaticRuns }
        Text("Over ${over + 1}: $runs ${if (runs == 1) "run" else "runs"}", fontWeight = FontWeight.Bold)
        Text(
            balls.map { it.bowler }.distinct().joinToString(" / ") { match.name(it) },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { balls.forEach { BallChip(it) } }
    }
    HorizontalDivider()
}
