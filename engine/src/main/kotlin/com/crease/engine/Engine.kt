package com.crease.engine

import com.crease.engine.MatchEvent.*

/** Thrown when an entry breaks a law or playing condition. The message is written for the scorer. */
class RuleViolation(message: String) : IllegalArgumentException(message)

private fun rule(ok: Boolean, message: () -> String) { if (!ok) throw RuleViolation(message()) }

/** What the next innings will look like, so the UI can offer the right choices. */
data class NextInnings(
    val battingTeam: Int,
    val oversLimit: Int?,
    val target: Int? = null,
    val superOver: Int = 0,
    val followOnAvailable: Boolean = false,
)

/**
 * Pure reducer: (state, event) -> state. It has no clock, I/O or mutable state,
 * so replaying the same events always gives the same match.
 */
object Engine {
    private const val WICKETS_PER_INNINGS = 10
    private const val SUPER_OVER_WICKETS = 2
    private const val MAX_RUNS_PER_BALL = 10

    fun replay(config: MatchConfig, events: List<MatchEvent>) = events.fold(MatchState(config), ::apply)

    fun apply(state: MatchState, event: MatchEvent): MatchState {
        rule(state.result == null) { "The match is over. Undo to change it." }
        return when (event) {
            is StartInnings -> startInnings(state, event)
            is Delivery -> delivery(state, event)
            is NewBatter -> newBatter(state, event.player)
            is NewBowler -> newBowler(state, event.player)
            is RetireHurt -> retireHurt(state, event.player)
            is WicketWithoutBall -> wicketWithoutBall(state, event)
            is Penalty -> penalty(state, event.toTeam)
            is TimeWasting -> timeWasting(state, event.byBattingSide)
            SwapStrike -> state.edit { copy(striker = nonStriker, nonStriker = striker) }
            NewBall -> newBall(state)
            Declare -> declare(state)
            is CloseInnings -> settle(state.edit { copy(closed = event.reason) })
            is Revise -> revise(state, event)
            is Replace -> replace(state, event)
            EndDay -> endDay(state)
            is EndMatch -> endMatch(state, event)
        }
    }

    // ---- Queries used by both validation and the UI ----

    /** Describes the innings about to start, or null when one is in progress or the match is over. */
    fun nextInnings(state: MatchState): NextInnings? {
        if (state.result != null || state.current != null) return null
        val rules = state.rules
        val main = state.mainInnings
        val first = state.config.battingFirst
        if (main.size == rules.totalInnings) return nextSuperOver(state)
        return when (main.size) {
            0 -> NextInnings(first, state.nextOversLimit)
            1 -> NextInnings(
                battingTeam = 1 - first,
                oversLimit = state.nextOversLimit,
                target = if (rules.isLimitedOvers) state.nextTarget ?: (state.total(first) + 1) else null,
            )
            2 -> NextInnings(first, null, followOnAvailable = state.total(first) - state.total(1 - first) >= rules.followOnLead)
            else -> (1 - main.last().battingTeam).let {
                NextInnings(it, null, target = state.total(1 - it) - state.total(it) + 1)
            }
        }
    }

    /** The side that batted second in the match, or in the previous Super Over, bats first. */
    private fun nextSuperOver(state: MatchState): NextInnings {
        val played = state.innings.filter { it.superOver > 0 }
        val last = state.innings.last()
        val number = played.size / 2 + 1
        return if (played.size % 2 == 0) NextInnings(last.battingTeam, 1, superOver = number)
        else NextInnings(last.fieldingTeam, 1, target = last.runs + 1, superOver = number)
    }

    /** Batters who may come in now, including anyone who retired hurt. */
    fun availableBatters(state: MatchState): List<PlayerRef> =
        state.current?.let { eligibleBatters(state, it) } ?: nextInnings(state)?.let { openingBatters(state, it.battingTeam, it.superOver) }.orEmpty()

    fun openingBatters(state: MatchState, team: Int, superOver: Int = 0) =
        active(state, team).filterNot { superOver > 0 && it.id in dismissedInSuperOvers(state, team) }

    /** Bowlers who may bowl the next ball. */
    fun availableBowlers(state: MatchState): List<PlayerRef> {
        val innings = state.current
        val team = innings?.fieldingTeam ?: nextInnings(state)?.let { 1 - it.battingTeam } ?: return emptyList()
        return active(state, team).filter { bowlerProblem(state, innings, it.id, team) == null }
    }

    private fun active(state: MatchState, team: Int) =
        state.teams[team].players.filterNot { it.id in state.replacements.values }

    private fun dismissedInSuperOvers(state: MatchState, team: Int) =
        state.innings.filter { it.superOver > 0 && it.battingTeam == team }
            .flatMap { i -> i.batting.filter { it.out != null }.map { it.player } }.toSet()

    private fun eligibleBatters(state: MatchState, innings: Innings): List<PlayerRef> {
        val out = innings.batting.filter { it.out != null }.map { it.player }.toSet()
        return openingBatters(state, innings.battingTeam, innings.superOver).filterNot {
            it.id in out || it.id == innings.striker || it.id == innings.nonStriker ||
                state.replacements[it.id] in out // A replacement cannot bat again for someone already dismissed.
        }
    }

    /** Returns why [id] cannot bowl, or null when they can. */
    private fun bowlerProblem(state: MatchState, innings: Innings?, id: Long, team: Int): String? {
        if (active(state, team).none { it.id == id }) return "That player is not in the fielding side."
        val superOver = innings?.superOver ?: nextInnings(state)?.superOver ?: 0
        if (superOver > 1) {
            val previous = state.innings.first { it.superOver == superOver - 1 && it.fieldingTeam == team }
            if (previous.bowlerLine(id) != null) return "${state.name(id)} bowled in the previous Super Over."
        }
        if (innings == null) return null
        if (id in innings.lastOverBowlers) return "${state.name(id)} bowled in the previous over."
        if (id in innings.currentOverBowlers) return "${state.name(id)} has already bowled in this over."
        if (innings.superOver > 0) return null
        // A concussion replacement inherits the overs already bowled by the player replaced.
        fun begun(player: Long) = listOfNotNull(player, state.replacements[player]).sumOf { innings.bowlerLine(it)?.oversBegun ?: 0 }
        val others = active(state, team).filter { it.id != id }.map { begun(it.id) }
        return if (bowlerMayStartOver(innings.oversLimit, begun(id), others)) null
        else "${state.name(id)} has bowled the maximum number of overs."
    }

    // ---- Innings start and personnel ----

    private fun startInnings(state: MatchState, e: StartInnings): MatchState {
        val next = nextInnings(state) ?: throw RuleViolation("An innings is already in progress.")
        rule(!e.followOn || next.followOnAvailable) { "The follow-on needs a lead of ${state.rules.followOnLead}." }
        val team = if (e.followOn) 1 - next.battingTeam else next.battingTeam
        val openers = openingBatters(state, team, next.superOver).map { it.id }
        rule(e.striker != e.nonStriker) { "Choose two different openers." }
        rule(e.striker in openers && e.nonStriker in openers) { "An opener is not available to bat." }
        bowlerProblem(state, null, e.bowler, 1 - team)?.let { throw RuleViolation(it) }

        val penalties = state.pendingPenalties[team]
        val innings = Innings(
            battingTeam = team,
            superOver = next.superOver,
            followOn = e.followOn,
            oversLimit = next.oversLimit,
            maxWickets = if (next.superOver > 0) SUPER_OVER_WICKETS else WICKETS_PER_INNINGS,
            target = next.target,
            runs = penalties,
            striker = e.striker,
            nonStriker = e.nonStriker,
            batting = listOf(BattingLine(e.striker), BattingLine(e.nonStriker)),
            partnerships = listOf(Partnership(setOf(e.striker, e.nonStriker))),
            extras = Extras(penalties = penalties),
        ).withBowler(e.bowler)
        return state.copy(
            innings = state.innings + innings,
            pendingPenalties = state.pendingPenalties.mapIndexed { i, p -> if (i == team) 0 else p },
        )
    }

    private fun Innings.withBowler(id: Long) = copy(
        bowler = id,
        currentOverBowlers = currentOverBowlers + id,
        bowling = bowling.upsert(BowlingLine(id), { it.player == id }) { it.copy(oversBegun = it.oversBegun + 1) },
    )

    private fun newBatter(state: MatchState, id: Long): MatchState {
        val innings = state.inProgress()
        rule(innings.striker == null || innings.nonStriker == null) { "Both ends are occupied." }
        rule(eligibleBatters(state, innings).any { it.id == id }) { "${state.name(id)} cannot bat now." }
        return state.edit {
            val filled = if (striker == null) copy(striker = id) else copy(nonStriker = id)
            val pair = listOfNotNull(filled.striker, filled.nonStriker).toSet()
            filled.copy(
                batting = batting.upsert(BattingLine(id), { it.player == id }) { it.copy(retiredHurt = false) },
                partnerships = if (pair.size == 2) partnerships + Partnership(pair) else partnerships,
            )
        }
    }

    private fun newBowler(state: MatchState, id: Long): MatchState {
        val innings = state.inProgress()
        val replacing = innings.bowler != null
        rule(!replacing || innings.currentOver.isNotEmpty()) { "Undo the last bowler choice instead." }
        bowlerProblem(state, innings, id, innings.fieldingTeam)?.let { throw RuleViolation(it) }
        return state.edit { withBowler(id) }
    }

    private fun retireHurt(state: MatchState, id: Long): MatchState {
        val innings = state.inProgress()
        rule(id == innings.striker || id == innings.nonStriker) { "That batter is not at the crease." }
        return state.edit { vacate(id).editBatter(id) { it.copy(retiredHurt = true) } }
    }

    private fun replace(state: MatchState, e: Replace): MatchState {
        val team = state.teams[e.team]
        val innings = state.current
        rule(active(state, e.team).any { it.id == e.out }) { "That player is not in the side." }
        rule(state.teams.none { t -> t.players.any { it.id == e.replacement.id } }) { "The replacement is already in the match." }
        rule(innings == null || e.out !in listOfNotNull(innings.striker, innings.nonStriker, innings.bowler)) {
            "Retire the batter or change the bowler first."
        }
        val updated = team.copy(
            players = team.players + e.replacement,
            keeperId = if (team.keeperId == e.out) e.replacement.id else team.keeperId,
        )
        return state.copy(
            teams = state.teams.mapIndexed { i, t -> if (i == e.team) updated else t },
            replacements = state.replacements + (e.replacement.id to e.out),
        )
    }

    // ---- Scoring a ball ----

    private fun delivery(state: MatchState, e: Delivery): MatchState {
        rule(state.phase == Phase.READY) {
            when (state.phase) {
                Phase.NEED_BATTER -> "Choose the next batter first."
                Phase.NEED_BOWLER -> "Choose the next bowler first."
                else -> "Start the innings first."
            }
        }
        val before = state.inProgress()
        validate(e, before)

        // Law 16.6: once the winning run is scored nothing later on that ball counts, except a full boundary.
        val auto = e.extra.automaticRuns
        val need = before.runsNeeded
        val wonByExtra = need != null && auto >= need
        val runs = when {
            wonByExtra -> 0
            need != null && !e.boundary -> minOf(e.runs, need - auto)
            else -> e.runs
        }
        val won = need != null && auto + runs >= need
        val wicket = e.wicket.takeUnless { won }

        val striker = before.striker!!
        val bowler = before.bowler!!
        val offBat = if (e.extra == Extra.NONE || e.extra == Extra.NO_BALL) runs else 0
        val total = runs + auto
        val conceded = if (e.extra == Extra.WIDE) total else offBat + auto
        val legal = if (e.extra.isLegal) 1 else 0
        val faced = if (e.extra == Extra.WIDE) 0 else 1

        var i = before.copy(
            runs = before.runs + total,
            balls = before.balls + legal,
            currentOverConceded = before.currentOverConceded + conceded,
            extras = before.extras.plus(e.extra, runs),
            freeHitNext = when {
                !state.rules.freeHit -> false
                e.extra.isNoBall -> true
                e.extra == Extra.WIDE -> before.freeHitNext
                else -> false
            },
            partnerships = before.partnerships.dropLast(1) +
                before.partnerships.last().let { it.copy(runs = it.runs + total, balls = it.balls + faced) },
            log = before.log + BallRecord(
                over = before.balls / BALLS_PER_OVER, ballInOver = before.balls % BALLS_PER_OVER + 1,
                striker = striker, bowler = bowler, label = ballLabel(e.extra, runs, wicket != null),
                runs = runs, extra = e.extra, boundary = e.boundary, wicket = wicket, freeHit = before.freeHitNext,
            ),
        ).editBatter(striker) {
            val rope = e.boundary && offBat == runs
            it.copy(
                runs = it.runs + offBat, balls = it.balls + faced,
                fours = it.fours + if (rope && offBat == 4) 1 else 0,
                sixes = it.sixes + if (rope && offBat == 6) 1 else 0,
            )
        }.editBowler(bowler) {
            it.copy(
                balls = it.balls + legal, runs = it.runs + conceded,
                wides = it.wides + if (e.extra == Extra.WIDE) total else 0,
                noBalls = it.noBalls + if (e.extra.isNoBall) 1 else 0,
                wickets = it.wickets + if (wicket?.kind?.creditsBowler == true) 1 else 0,
            )
        }

        if (runs % 2 == 1) i = i.copy(striker = i.nonStriker, nonStriker = i.striker)
        if (wicket != null) i = i.dismiss(wicket, bowler)
        if (legal == 1 && i.balls % BALLS_PER_OVER == 0) i = i.endOver()
        return settle(state.withCurrent(i.closeIfComplete(state)))
    }

    private fun validate(e: Delivery, innings: Innings) {
        rule(e.runs in 0..MAX_RUNS_PER_BALL) { "Runs must be between 0 and $MAX_RUNS_PER_BALL." }
        rule(!e.boundary || e.runs >= 4) { "A boundary is worth at least four." }
        rule(e.runs > 0 || e.wicket != null || (e.extra != Extra.BYE && e.extra != Extra.LEG_BYE)) { "Byes need at least one run." }
        val w = e.wicket ?: return
        rule(w.kind in Dismissal.allowed(e.extra, innings.freeHitNext)) {
            val ball = when {
                e.extra.isNoBall -> "a no-ball"
                innings.freeHitNext -> "a free hit"
                e.extra == Extra.WIDE -> "a wide"
                else -> "this ball"
            }
            "A batter cannot be out ${w.kind.label.lowercase()} off $ball."
        }
        rule(e.runs == 0 || w.kind.allowsRuns) { "Runs do not count when the batter is out ${w.kind.label.lowercase()}." }
        rule(w.player == innings.striker || (w.kind.eitherBatter && w.player == innings.nonStriker)) { "That batter cannot be out this way." }
    }

    private fun Extras.plus(extra: Extra, runs: Int) = when (extra) {
        Extra.NONE -> this
        Extra.BYE -> copy(byes = byes + runs)
        Extra.LEG_BYE -> copy(legByes = legByes + runs)
        Extra.WIDE -> copy(wides = wides + 1 + runs)
        Extra.NO_BALL -> copy(noBalls = noBalls + 1)
        Extra.NO_BALL_BYE -> copy(noBalls = noBalls + 1, byes = byes + runs)
        Extra.NO_BALL_LEG_BYE -> copy(noBalls = noBalls + 1, legByes = legByes + runs)
    }

    /**
     * Law 18.11: for most dismissals the new batter takes the striker's end, even if the batters crossed.
     * For a run out the scorer says which end is vacant.
     */
    private fun Innings.dismiss(w: Wicket, creditTo: Long?): Innings {
        val survivor = listOfNotNull(striker, nonStriker).firstOrNull { it != w.player }
        val vacantAtStriker = !w.kind.eitherBatter || w.vacantAtStrikersEnd
        return recordWicket(w, creditTo).copy(
            striker = if (vacantAtStriker) null else survivor,
            nonStriker = if (vacantAtStriker) survivor else null,
        )
    }

    private fun Innings.recordWicket(w: Wicket, creditTo: Long?) = copy(
        wickets = wickets + 1,
        fall = fall + WicketFall(w.player, runs, wickets + 1, balls),
        batting = batting.upsert(BattingLine(w.player), { it.player == w.player }) {
            it.copy(out = w, bowler = creditTo.takeIf { w.kind.creditsBowler }, retiredHurt = false)
        },
    )

    private fun wicketWithoutBall(state: MatchState, e: WicketWithoutBall): MatchState {
        val innings = state.inProgress()
        val wicket = Wicket(e.kind, e.player, e.fielder)
        val updated = when (e.kind) {
            Dismissal.TIMED_OUT -> {
                rule(state.phase == Phase.NEED_BATTER && eligibleBatters(state, innings).any { it.id == e.player }) {
                    "Only an incoming batter can be timed out."
                }
                innings.recordWicket(wicket, null)
            }
            Dismissal.RETIRED_OUT, Dismissal.RUN_OUT -> {
                rule(e.player == innings.striker || e.player == innings.nonStriker) { "That batter is not at the crease." }
                innings.vacate(e.player).recordWicket(wicket, null)
            }
            else -> throw RuleViolation("${e.kind.label} needs a delivery.")
        }
        return settle(state.withCurrent(updated.closeIfComplete(state)))
    }

    private fun Innings.vacate(id: Long) = copy(
        striker = striker.takeIf { it != id },
        nonStriker = nonStriker.takeIf { it != id },
    )

    private fun Innings.endOver(): Innings {
        val maidenBy = currentOverBowlers.singleOrNull()?.takeIf { currentOverConceded == 0 }
        val credited = if (maidenBy == null) this else editBowler(maidenBy) { it.copy(maidens = it.maidens + 1) }
        return credited.copy(
            striker = nonStriker, nonStriker = striker, bowler = null,
            lastOverBowlers = currentOverBowlers, currentOverBowlers = emptySet(), currentOverConceded = 0,
        )
    }

    private fun Innings.closeIfComplete(state: MatchState): Innings {
        val reason = when {
            runsNeeded == 0 -> "Target reached"
            wickets >= maxWickets -> "All out"
            (striker == null || nonStriker == null) && eligibleBatters(state, this).isEmpty() -> "All out"
            ballsLeft?.let { it <= 0 } == true -> "Overs complete"
            else -> null
        }
        return copy(closed = reason)
    }

    // ---- Penalties, interruptions and endings ----

    /** Law 41.17: the fielding side's penalty runs go to its last completed innings, or its next one if it has not batted. */
    private fun penalty(state: MatchState, toTeam: Int): MatchState {
        val innings = state.inProgress()
        fun Innings.award() = copy(runs = runs + PENALTY_RUNS, extras = extras.copy(penalties = extras.penalties + PENALTY_RUNS))
        if (toTeam == innings.battingTeam) return settle(state.withCurrent(innings.award().closeIfComplete(state)))

        val index = state.innings.indexOfLast { it.battingTeam == toTeam && it.closed != null && it.superOver == innings.superOver }
        if (index < 0) return state.copy(pendingPenalties = state.pendingPenalties.mapIndexed { i, p -> if (i == toTeam) p + PENALTY_RUNS else p })
        return state.copy(innings = state.innings.mapIndexed { i, it -> if (i == index) it.award() else it })
            .edit { copy(target = target?.plus(PENALTY_RUNS)) }
    }

    private fun timeWasting(state: MatchState, byBattingSide: Boolean): MatchState {
        val innings = state.inProgress()
        if (byBattingSide) {
            val offences = innings.battingWarnings + 1
            val next = state.edit { copy(battingWarnings = offences) }
            return if (isPenaltyOffence(offences)) penalty(next, innings.fieldingTeam) else next
        }
        val block = state.rules.warningResetOvers?.let { innings.balls / (it * BALLS_PER_OVER) } ?: 0
        val offences = (if (block == innings.fieldingWarningBlock) innings.fieldingWarnings else 0) + 1
        val next = state.edit { copy(fieldingWarnings = offences, fieldingWarningBlock = block) }
        return if (isPenaltyOffence(offences)) penalty(next, innings.battingTeam) else next
    }

    fun newBallDue(state: MatchState) = state.current?.let { i ->
        state.rules.newBallAfterOvers?.let { i.balls - i.ballTakenAt >= it * BALLS_PER_OVER }
    } ?: false

    private fun newBall(state: MatchState): MatchState {
        rule(newBallDue(state)) { "The new ball is available after 80 overs in a Test." }
        return state.edit { copy(ballTakenAt = balls) }
    }

    private fun declare(state: MatchState): MatchState {
        rule(!state.rules.isLimitedOvers) { "Declarations are not allowed in limited-overs matches." }
        rule(state.inProgress().target == null) { "The final innings cannot be declared." }
        return settle(state.edit { copy(closed = "Declared") })
    }

    private fun revise(state: MatchState, e: Revise): MatchState {
        val full = state.rules.oversPerInnings ?: throw RuleViolation("Test innings have no overs limit.")
        rule(e.overs in 1..full) { "Overs must be between 1 and $full." }
        rule(e.target == null || e.target > 0) { "The target must be at least 1." }
        val innings = state.current
        if (innings == null) {
            rule(state.mainInnings.size < state.rules.totalInnings) { "A Super Over cannot be revised." }
            rule(e.target == null || state.mainInnings.isNotEmpty()) { "Set a target once the first innings is complete." }
            return state.copy(nextOversLimit = e.overs, nextTarget = e.target ?: state.nextTarget)
        }
        rule(innings.superOver == 0) { "A Super Over cannot be revised." }
        rule(e.overs * BALLS_PER_OVER >= innings.balls) { "${innings.overs} overs have already been bowled." }
        rule(e.target == null || innings.target != null) { "Set a target once the first innings is complete." }
        val updated = innings.copy(oversLimit = e.overs, target = e.target ?: innings.target)
        return settle(state.copy(nextOversLimit = e.overs).withCurrent(updated.closeIfComplete(state)))
    }

    private fun endDay(state: MatchState): MatchState {
        rule(state.rules.days > 1) { "Only multi-day matches have a close of play." }
        if (state.day == state.rules.days) return state.copy(result = MatchResult(null, "Match drawn"))
        return state.copy(day = state.day + 1, ballsAtStartOfDay = state.mainInnings.sumOf { it.balls })
    }

    private fun endMatch(state: MatchState, e: EndMatch): MatchState {
        val reason = e.reason.trim().let { if (it.isEmpty()) "" else " ($it)" }
        val text = when {
            e.winner != null -> "${state.teams[e.winner].name} won"
            state.rules.isLimitedOvers -> "No result"
            else -> "Match drawn"
        }
        return state.copy(result = MatchResult(e.winner, text + reason))
    }

    /** Works out the result, if any, after an innings closes. */
    private fun settle(state: MatchState): MatchState {
        val last = state.innings.last()
        if (last.closed == null) return state
        val batting = state.teams[last.battingTeam].name
        val fielding = state.teams[last.fieldingTeam].name
        val main = state.mainInnings

        // An innings win: the side has used both innings and still trails an opponent who batted once.
        if (last.superOver == 0 && main.size == 3) {
            val deficit = state.total(last.fieldingTeam) - state.total(last.battingTeam)
            return if (deficit <= 0) state
            else if (main.count { it.battingTeam == last.fieldingTeam } > 1) state
            else state.copy(result = MatchResult(last.fieldingTeam, "$fielding won by an innings and ${count(deficit, "run")}"))
        }
        val target = last.target ?: return state
        val revised = state.rules.isLimitedOvers && last.superOver == 0 && target != state.total(last.fieldingTeam) + 1
        val suffix = when {
            last.superOver > 0 -> " in the Super Over"
            revised -> " (DLS)"
            else -> ""
        }
        val margin = target - 1 - last.runs
        val result = when {
            margin < 0 -> MatchResult(
                last.battingTeam,
                if (last.superOver > 0) "$batting won$suffix"
                else "$batting won by ${count(last.maxWickets - last.wickets, "wicket")}$suffix",
            )
            margin > 0 -> MatchResult(
                last.fieldingTeam,
                if (last.superOver > 0) "$fielding won$suffix" else "$fielding won by ${count(margin, "run")}$suffix",
            )
            state.rules.superOverOnTie -> null // Tied: another Super Over decides it.
            else -> MatchResult(null, "Match tied$suffix")
        }
        return state.copy(result = result)
    }

    // ---- Small immutable-update helpers ----

    private fun MatchState.inProgress() = current ?: throw RuleViolation("Start the innings first.")
    private fun MatchState.withCurrent(i: Innings) = copy(innings = innings.dropLast(1) + i)
    private inline fun MatchState.edit(change: Innings.() -> Innings) = withCurrent(inProgress().change())

    private fun Innings.editBatter(id: Long, change: (BattingLine) -> BattingLine) =
        copy(batting = batting.map { if (it.player == id) change(it) else it })

    private fun Innings.editBowler(id: Long, change: (BowlingLine) -> BowlingLine) =
        copy(bowling = bowling.map { if (it.player == id) change(it) else it })

    /** Updates the matching item, adding [default] first if there is none. */
    private fun <T> List<T>.upsert(default: T, match: (T) -> Boolean, change: (T) -> T) =
        (if (any(match)) this else this + default).map { if (match(it)) change(it) else it }
}
