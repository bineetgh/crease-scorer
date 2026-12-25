package com.crease.engine

import kotlinx.serialization.Serializable

@Serializable enum class Role(val label: String) {
    BATTER("Batters"), WICKETKEEPER("Wicketkeepers"), ALL_ROUNDER("All-rounders"), PACE("Pace bowlers"), SPIN("Spin bowlers")
}

@Serializable enum class Hand { LEFT, RIGHT }

/** Snapshot of a player. Matches copy this, so later squad edits never alter an old scorecard. */
@Serializable
data class PlayerRef(val id: Long, val name: String, val role: Role, val hand: Hand? = null)

@Serializable
data class TeamSheet(
    val name: String,
    val shortName: String,
    val colour: String,
    val players: List<PlayerRef>,
    val captainId: Long,
    val keeperId: Long,
    /** Database team this side came from, used to look up squad members for replacements. */
    val sourceTeamId: Long = 0,
)

/** Immutable match setup. Teams are referred to by index: 0 or 1. */
@Serializable
data class MatchConfig(
    val rules: Rules,
    val teams: List<TeamSheet>,
    val venue: String,
    val tossWinner: Int,
    val battingFirst: Int,
)

/** Every scorer action. The ordered event list is the only thing persisted; all else is derived by replay. */
@Serializable
sealed interface MatchEvent {
    @Serializable
    data class StartInnings(val striker: Long, val nonStriker: Long, val bowler: Long, val followOn: Boolean = false) : MatchEvent

    /**
     * One ball. [runs] excludes the automatic run for a wide or no-ball.
     * [boundary] marks a ball that reached the rope; six off the bat with it set is a "6".
     */
    @Serializable
    data class Delivery(
        val runs: Int = 0,
        val extra: Extra = Extra.NONE,
        val boundary: Boolean = false,
        val wicket: Wicket? = null,
    ) : MatchEvent

    /** Brings a batter to whichever end is vacant. */
    @Serializable data class NewBatter(val player: Long) : MatchEvent

    /** Selects the next bowler, or replaces an injured or suspended bowler mid-over. */
    @Serializable data class NewBowler(val player: Long) : MatchEvent

    /** Batter leaves hurt and may resume later. */
    @Serializable data class RetireHurt(val player: Long) : MatchEvent

    /** A dismissal with no ball counted: retired out, timed out, or a run out before release. */
    @Serializable data class WicketWithoutBall(val player: Long, val kind: Dismissal, val fielder: Long? = null) : MatchEvent

    /** Five penalty runs awarded to [toTeam]. */
    @Serializable data class Penalty(val toTeam: Int, val reason: String = "") : MatchEvent

    /** Time-wasting offence. Two warnings, then five penalty runs for each further offence. */
    @Serializable data class TimeWasting(val byBattingSide: Boolean) : MatchEvent

    @Serializable data object SwapStrike : MatchEvent
    @Serializable data object NewBall : MatchEvent
    @Serializable data object Declare : MatchEvent

    /** Closes a limited-overs innings early (rain), or any innings whose remaining batters cannot bat. */
    @Serializable data class CloseInnings(val reason: String) : MatchEvent

    /** Revised playing conditions after an interruption. [target] is the figure from the official DLS sheet. */
    @Serializable data class Revise(val overs: Int, val target: Int? = null) : MatchEvent

    /** Like-for-like concussion replacement. */
    @Serializable data class Replace(val team: Int, val out: Long, val replacement: PlayerRef) : MatchEvent

    @Serializable data object EndDay : MatchEvent

    /** Ends the match without a normal finish. [winner] is set for a concession or award. */
    @Serializable data class EndMatch(val reason: String, val winner: Int? = null) : MatchEvent
}

@Serializable
data class Wicket(
    val kind: Dismissal,
    val player: Long,
    val fielder: Long? = null,
    /** Run outs only: whether the vacant place is at the striker's end once running stops. */
    val vacantAtStrikersEnd: Boolean = true,
)

data class BattingLine(
    val player: Long, val runs: Int = 0, val balls: Int = 0, val fours: Int = 0, val sixes: Int = 0,
    val out: Wicket? = null, val bowler: Long? = null, val retiredHurt: Boolean = false,
) {
    val strikeRate get() = if (balls == 0) 0.0 else runs * 100.0 / balls
}

data class BowlingLine(
    val player: Long, val balls: Int = 0, val runs: Int = 0, val wickets: Int = 0, val maidens: Int = 0,
    val wides: Int = 0, val noBalls: Int = 0,
    /** Overs begun, including any left unfinished. This is what counts towards the bowling limit. */
    val oversBegun: Int = 0,
) {
    val overs get() = oversText(balls)
    val economy get() = if (balls == 0) 0.0 else runs * 6.0 / balls
}

data class Extras(val byes: Int = 0, val legByes: Int = 0, val wides: Int = 0, val noBalls: Int = 0, val penalties: Int = 0) {
    val total get() = byes + legByes + wides + noBalls + penalties
}

data class WicketFall(val player: Long, val score: Int, val number: Int, val balls: Int)

data class Partnership(val batters: Set<Long>, val runs: Int = 0, val balls: Int = 0)

/** One line of commentary. [ballInOver] is the legal-ball number the delivery was, or would have been. */
data class BallRecord(
    val over: Int, val ballInOver: Int, val striker: Long, val bowler: Long,
    val label: String, val runs: Int, val extra: Extra, val boundary: Boolean, val wicket: Wicket?, val freeHit: Boolean,
)

data class Innings(
    val battingTeam: Int,
    val superOver: Int = 0,
    val followOn: Boolean = false,
    val oversLimit: Int?,
    val maxWickets: Int = 10,
    val target: Int? = null,
    val runs: Int = 0,
    val wickets: Int = 0,
    val balls: Int = 0,
    val striker: Long? = null,
    val nonStriker: Long? = null,
    val bowler: Long? = null,
    /** Everyone who bowled in the over just finished; none of them may bowl the next one. */
    val lastOverBowlers: Set<Long> = emptySet(),
    val currentOverBowlers: Set<Long> = emptySet(),
    val currentOverConceded: Int = 0,
    val batting: List<BattingLine> = emptyList(),
    val bowling: List<BowlingLine> = emptyList(),
    val extras: Extras = Extras(),
    val fall: List<WicketFall> = emptyList(),
    val partnerships: List<Partnership> = emptyList(),
    val log: List<BallRecord> = emptyList(),
    val freeHitNext: Boolean = false,
    val ballTakenAt: Int = 0,
    val battingWarnings: Int = 0,
    val fieldingWarnings: Int = 0,
    val fieldingWarningBlock: Int = 0,
    /** Null while in progress. */
    val closed: String? = null,
) {
    val fieldingTeam get() = 1 - battingTeam
    val overs get() = oversText(balls)
    val runRate get() = if (balls == 0) 0.0 else runs * 6.0 / balls
    val ballsLeft get() = oversLimit?.let { it * BALLS_PER_OVER - balls }
    val runsNeeded get() = target?.let { (it - runs).coerceAtLeast(0) }
    val requiredRate get() = runsNeeded?.let { need -> ballsLeft?.takeIf { it > 0 }?.let { need * 6.0 / it } }
    val currentOver get() = log.filter { it.over == balls / BALLS_PER_OVER }
    val score get() = "$runs/$wickets"

    fun batter(id: Long) = batting.firstOrNull { it.player == id }
    fun bowlerLine(id: Long) = bowling.firstOrNull { it.player == id }
}

enum class Phase { START_INNINGS, NEED_BATTER, NEED_BOWLER, READY, FINISHED }

/** [winner] is null for a tie, draw or no result. */
data class MatchResult(val winner: Int?, val text: String)

data class MatchState(
    val config: MatchConfig,
    val teams: List<TeamSheet> = config.teams,
    val innings: List<Innings> = emptyList(),
    /** Overs limit for innings that have not started yet, after any revision. */
    val nextOversLimit: Int? = config.rules.oversPerInnings,
    val nextTarget: Int? = null,
    /** Penalty runs earned by a side before its first innings. */
    val pendingPenalties: List<Int> = listOf(0, 0),
    /** Replacement player id to the id they replaced. */
    val replacements: Map<Long, Long> = emptyMap(),
    val day: Int = 1,
    val ballsAtStartOfDay: Int = 0,
    val result: MatchResult? = null,
) {
    val rules get() = config.rules
    val current get() = innings.lastOrNull()?.takeIf { it.closed == null }
    val mainInnings get() = innings.filter { it.superOver == 0 }

    val phase get() = when {
        result != null -> Phase.FINISHED
        else -> current?.let {
            when {
                it.striker == null || it.nonStriker == null -> Phase.NEED_BATTER
                it.bowler == null -> Phase.NEED_BOWLER
                else -> Phase.READY
            }
        } ?: Phase.START_INNINGS
    }

    fun player(id: Long): PlayerRef = teams.firstNotNullOf { t -> t.players.firstOrNull { it.id == id } }
    fun name(id: Long) = player(id).name
    fun total(team: Int) = mainInnings.filter { it.battingTeam == team }.sumOf { it.runs }
    fun ballsToday() = mainInnings.sumOf { it.balls } - ballsAtStartOfDay
}

fun oversText(balls: Int) = "${balls / BALLS_PER_OVER}.${balls % BALLS_PER_OVER}"
