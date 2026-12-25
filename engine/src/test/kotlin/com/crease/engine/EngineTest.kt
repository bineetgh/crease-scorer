package com.crease.engine

import com.crease.engine.MatchEvent.*
import kotlin.random.Random
import kotlin.test.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Players 1-11 are team 0 and 101-111 are team 1. Team 0 bats first. */
private class Game(rules: Rules) {
    private fun side(base: Long, name: String) = TeamSheet(
        name, name.take(3), "000000", (1L..11L).map { PlayerRef(base + it, "$name$it", Role.ALL_ROUNDER) }, base + 1, base + 1,
    )
    val config = MatchConfig(rules, listOf(side(0, "Red"), side(100, "Blue")), "Ground", 0, 0)
    val events = mutableListOf<MatchEvent>()
    var s = MatchState(config)
    val i get() = s.innings.last()

    fun play(e: MatchEvent) = apply { s = Engine.apply(s, e); events += e }
    fun refuse(e: MatchEvent) { assertFailsWith<RuleViolation> { Engine.apply(s, e) } }

    fun start(followOn: Boolean = false) = apply {
        val next = Engine.nextInnings(s)!!
        val team = if (followOn) 1 - next.battingTeam else next.battingTeam
        val bat = Engine.openingBatters(s, team, next.superOver)
        val bowl = if (followOn) s.teams[1 - team].players else Engine.availableBowlers(s)
        play(StartInnings(bat[0].id, bat[1].id, bowl.last().id, followOn))
    }

    /** Fills any vacancy with the first eligible player, starting an innings when needed. */
    fun ready() = apply {
        while (true) when (s.phase) {
            Phase.START_INNINGS -> start()
            Phase.NEED_BATTER -> play(NewBatter(Engine.availableBatters(s).first().id))
            Phase.NEED_BOWLER -> play(NewBowler(Engine.availableBowlers(s).minBy { i.bowlerLine(it.id)?.balls ?: 0 }.id))
            else -> return@apply
        }
    }
    fun ball(runs: Int = 0, extra: Extra = Extra.NONE, boundary: Boolean = false, wicket: Wicket? = null) =
        ready().play(Delivery(runs, extra, boundary, wicket))
    fun balls(n: Int, runs: Int = 0) = apply { repeat(n) { ball(runs) } }
    fun out(kind: Dismissal = Dismissal.BOWLED) = apply { ready(); ball(wicket = Wicket(kind, i.striker!!)) }
    fun allOut() = apply { ready(); while (s.current != null) out() }
}

class EngineTest {
    private val t20 = Rules.of(Format.T20)
    private val odi = Rules.of(Format.ODI)
    private val test = Rules.of(Format.TEST)

    // ---- Strike, extras and figures ----

    @Test fun `odd runs and the end of an over rotate strike`() {
        val g = Game(t20).ball(1)
        assertEquals(2L, g.i.striker)
        g.balls(5)
        assertEquals(1L, g.i.striker)
        assertEquals(Phase.NEED_BOWLER, g.s.phase)
    }

    @Test fun `single off the last ball keeps strike`() {
        assertEquals(1L, Game(t20).balls(5).ball(1).i.striker)
    }

    @Test fun `wide counts one plus runs, is not legal, and is charged to the bowler`() {
        val g = Game(t20).ball(2, Extra.WIDE)
        assertEquals(3, g.i.runs); assertEquals(0, g.i.balls); assertEquals(3, g.i.extras.wides)
        assertEquals(0, g.i.batting[0].balls); assertEquals(3, g.i.bowling[0].runs)
    }

    @Test fun `no-ball credits the bat, counts as a ball faced, and gives a free hit`() {
        val g = Game(t20).ball(4, Extra.NO_BALL, boundary = true)
        assertEquals(5, g.i.runs); assertEquals(4, g.i.batting[0].runs); assertEquals(1, g.i.batting[0].balls)
        assertEquals(1, g.i.batting[0].fours); assertEquals(5, g.i.bowling[0].runs); assertTrue(g.i.freeHitNext)
    }

    @Test fun `byes off a no-ball are byes and not charged to the bowler`() {
        val g = Game(t20).ball(2, Extra.NO_BALL_BYE)
        assertEquals(1, g.i.extras.noBalls); assertEquals(2, g.i.extras.byes); assertEquals(1, g.i.bowling[0].runs)
    }

    @Test fun `byes and leg byes do not spoil a maiden but a wide does`() {
        assertEquals(1, Game(t20).balls(5).ball(4, Extra.LEG_BYE).i.bowling[0].maidens)
        assertEquals(0, Game(t20).ball(extra = Extra.WIDE).balls(6).i.bowling[0].maidens)
    }

    @Test fun `only rope fours count as fours`() {
        val g = Game(t20).ball(4).ball(4, boundary = true)
        assertEquals(1, g.i.batting[0].fours); assertEquals(8, g.i.batting[0].runs)
    }

    // ---- Free hits and dismissals ----

    @Test fun `free hit survives a wide and allows only a run out`() {
        val g = Game(t20).ball(extra = Extra.NO_BALL).ball(extra = Extra.WIDE)
        assertTrue(g.i.freeHitNext)
        for (kind in listOf(Dismissal.BOWLED, Dismissal.CAUGHT, Dismissal.LBW, Dismissal.STUMPED)) g.refuse(Delivery(wicket = Wicket(kind, 1)))
        g.refuse(Delivery(extra = Extra.WIDE, wicket = Wicket(Dismissal.STUMPED, 1)))
        g.ball(wicket = Wicket(Dismissal.RUN_OUT, 1))
        assertEquals(1, g.i.wickets); assertFalse(g.i.freeHitNext)
    }

    @Test fun `Tests have no free hit`() = assertFalse(Game(test).ball(extra = Extra.NO_BALL).i.freeHitNext)

    @Test fun `dismissals off a wide or no-ball follow the laws`() {
        val g = Game(test).ready()
        g.refuse(Delivery(extra = Extra.NO_BALL, wicket = Wicket(Dismissal.BOWLED, 1)))
        g.refuse(Delivery(extra = Extra.WIDE, wicket = Wicket(Dismissal.CAUGHT, 1)))
        g.refuse(Delivery(wicket = Wicket(Dismissal.BOWLED, 2)))
        g.refuse(Delivery(1, wicket = Wicket(Dismissal.CAUGHT, 1)))
        g.play(Delivery(extra = Extra.WIDE, wicket = Wicket(Dismissal.STUMPED, 1)))
        assertEquals(1, g.i.wickets); assertEquals(1, g.i.runs); assertEquals(1, g.i.bowling[0].wickets)
    }

    @Test fun `new batter takes the strike after a catch, and the other end after the last ball`() {
        val g = Game(t20).out(Dismissal.CAUGHT).ready()
        assertEquals(3L, g.i.striker)
        val h = Game(t20).balls(5).out(Dismissal.CAUGHT).ready()
        assertEquals(2L, h.i.striker); assertEquals(3L, h.i.nonStriker)
    }

    @Test fun `run out keeps completed runs and leaves the chosen end vacant`() {
        val g = Game(t20).ball(1, wicket = Wicket(Dismissal.RUN_OUT, 2, vacantAtStrikersEnd = false))
        assertEquals(1, g.i.runs); assertEquals(1, g.i.batting[0].runs); assertEquals(0, g.i.bowling[0].wickets)
        assertEquals(1L, g.i.striker); assertNull(g.i.nonStriker)
    }

    @Test fun `retired hurt is not a wicket and can resume`() {
        val g = Game(t20).ready().play(RetireHurt(1)).play(NewBatter(3)).out()
        assertEquals(1, g.i.wickets)
        g.play(NewBatter(1))
        assertEquals(1L, g.i.striker); assertFalse(g.i.batter(1)!!.retiredHurt)
    }

    @Test fun `timed out and retired out are wickets without a ball`() {
        val g = Game(t20).out()
        g.play(WicketWithoutBall(3, Dismissal.TIMED_OUT))
        assertEquals(2, g.i.wickets); assertEquals(1, g.i.balls); assertEquals(Phase.NEED_BATTER, g.s.phase)
        g.play(NewBatter(4)).play(WicketWithoutBall(4, Dismissal.RETIRED_OUT))
        assertEquals(3, g.i.wickets)
        g.refuse(NewBatter(4))
    }

    // ---- Bowling limits ----

    @Test fun `no consecutive overs, and mid-over replacement cannot bowl the next`() {
        val g = Game(t20).balls(6)
        g.refuse(NewBowler(111))
        g.play(NewBowler(110)).balls(2).play(NewBowler(109)).balls(4)
        g.refuse(NewBowler(110)); g.refuse(NewBowler(109))
        g.play(NewBowler(111))
        assertEquals(4, g.i.bowlerLine(109)!!.balls)
    }

    @Test fun `bowling quota is four, ten and unlimited`() {
        fun oversAllowed(rules: Rules): Int {
            val g = Game(rules).ready(); var n = 1
            while (n < 30) {
                g.balls(6)
                if (g.s.phase != Phase.NEED_BOWLER) break
                // Others share the alternate overs so that only bowler 111 can hit a limit.
                g.play(NewBowler(Engine.availableBowlers(g.s).filter { it.id != 111L }.minBy { g.i.bowlerLine(it.id)?.balls ?: 0 }.id)).balls(6)
                if (Engine.availableBowlers(g.s).none { it.id == 111L }) break
                g.play(NewBowler(111)); n++
            }
            return n
        }
        assertEquals(4, oversAllowed(t20)); assertEquals(10, oversAllowed(odi)); assertEquals(30, oversAllowed(test))
    }

    @Test fun `reduced overs give the remainder an extra over each`() {
        assertTrue(bowlerMayStartOver(17, 3, listOf(4)))
        assertFalse(bowlerMayStartOver(17, 3, listOf(4, 4)))
        assertFalse(bowlerMayStartOver(17, 4, emptyList()))
    }

    // ---- Powerplays ----

    @Test fun `powerplay lengths match the playing conditions`() {
        fun t(overs: Int) = oversText(t20.powerplays(overs)[0].untilBall)
        assertEquals(listOf("6.0", "4.3", "3.0", "2.2", "1.3"), listOf(20, 15, 10, 8, 5).map(::t))
        assertEquals(listOf(60, 240, 300), odi.powerplays(50).map { it.untilBall })
        assertEquals(34, odi.singleBallFromOver(50)); assertNull(odi.singleBallFromOver(25))
    }

    // ---- Results ----

    @Test fun `chase won, defended and tied`() {
        fun first() = Game(t20).ball(6, boundary = true).allOut()
        assertEquals("Blue won by 10 wickets", first().ball(6, boundary = true).ball(1).s.result!!.text)
        assertEquals("Red won by 6 runs", first().allOut().s.result!!.text)
        val tied = Game(odi).ball(1).allOut().ball(1).allOut()
        assertEquals("Match tied", tied.s.result!!.text)
    }

    @Test fun `winning run by a wide ends the match without the wicket or extra runs`() {
        val g = Game(t20).allOut().ready()
        g.play(Delivery(2, Extra.WIDE, wicket = Wicket(Dismissal.RUN_OUT, 101)))
        assertEquals(1, g.i.runs); assertEquals(0, g.i.wickets); assertEquals("Blue won by 10 wickets", g.s.result!!.text)
    }

    @Test fun `runs beyond the target count only for a boundary`() {
        assertEquals(1, Game(t20).allOut().ball(3).i.runs)
        assertEquals(6, Game(t20).allOut().ball(6, boundary = true).i.runs)
    }

    @Test fun `overs run out`() {
        val g = Game(t20).balls(120)
        assertEquals("Overs complete", g.i.closed); assertEquals(1, Engine.nextInnings(g.s)!!.target)
    }

    @Test fun `tied T20 goes to Super Overs until decided`() {
        val g = Game(t20).allOut().allOut()
        assertNull(g.s.result)
        var next = Engine.nextInnings(g.s)!!
        assertEquals(1, next.superOver); assertEquals(1, next.battingTeam) // Side batting second goes first.
        g.start().out().out() // Two wickets end it.
        assertEquals("All out", g.i.closed)
        val firstBowler = g.i.bowling[0].player
        g.start().balls(6)
        next = Engine.nextInnings(g.s)!!
        assertEquals(2, next.superOver); assertEquals(0, next.battingTeam)
        g.start().balls(5).ball(4, boundary = true)
        g.refuse(StartInnings(101, 103, 11))  // 101 was dismissed in the first Super Over.
        g.refuse(StartInnings(103, 104, firstBowler)) // Bowled in the first Super Over.
        g.start().balls(6)
        assertEquals("Red won in the Super Over", g.s.result!!.text)
        assertEquals(0, g.s.total(0)) // Super Over runs stay out of the match total.
    }

    @Test fun `revised target is reported as DLS`() {
        val g = Game(t20).ball(6, boundary = true).allOut().play(Revise(10, 4)).ready()
        assertEquals(60, g.i.ballsLeft)
        g.ball(4, boundary = true)
        assertEquals("Blue won by 10 wickets (DLS)", g.s.result!!.text)
    }

    @Test fun `revising to the overs already bowled closes the innings`() {
        val g = Game(t20).balls(30).play(Revise(5))
        assertEquals("Overs complete", g.i.closed); assertEquals(5, Engine.nextInnings(g.s)!!.oversLimit)
    }

    // ---- Tests ----

    @Test fun `follow-on needs 200 and can end in an innings win`() {
        val g = Game(test)
        repeat(50) { g.ball(4, boundary = true) }
        g.allOut().allOut()
        assertTrue(Engine.nextInnings(g.s)!!.followOnAvailable)
        g.start(followOn = true)
        assertEquals(1, g.i.battingTeam)
        g.allOut()
        assertEquals("Red won by an innings and 200 runs", g.s.result!!.text)
    }

    @Test fun `lead of 199 does not allow the follow-on`() {
        val g = Game(test)
        repeat(49) { g.ball(4, boundary = true) }
        g.ball(3).allOut().allOut()
        assertFalse(Engine.nextInnings(g.s)!!.followOnAvailable)
        g.refuse(StartInnings(101, 102, 11, followOn = true))
        assertEquals(150, Rules.of(Format.TEST, testDays = 4).followOnLead)
    }

    @Test fun `follow-on side can set a target`() {
        val g = Game(test)
        repeat(50) { g.ball(4, boundary = true) }
        g.allOut().allOut().start(followOn = true)
        repeat(51) { g.ball(4, boundary = true) }
        g.play(Declare)
        val next = Engine.nextInnings(g.s)!!
        assertEquals(0, next.battingTeam); assertEquals(5, next.target)
        g.start().allOut()
        assertEquals("Blue won by 4 runs", g.s.result!!.text)
    }

    @Test fun `declaration, new ball and draw`() {
        Game(t20).ready().refuse(Declare)
        val g = Game(test).balls(479)
        g.refuse(NewBall)
        g.balls(1)
        assertTrue(Engine.newBallDue(g.s))
        g.play(NewBall).play(Declare)
        assertEquals("Declared", g.i.closed)
        repeat(5) { g.play(EndDay) }
        assertEquals("Match drawn", g.s.result!!.text)
    }

    // ---- Penalties and replacements ----

    @Test fun `third time-wasting offence costs five runs`() {
        val g = Game(t20).ready()
        repeat(2) { g.play(TimeWasting(true)) }
        assertEquals(0, g.s.pendingPenalties[1])
        g.play(TimeWasting(true)).play(TimeWasting(true))
        assertEquals(10, g.s.pendingPenalties[1])
        repeat(3) { g.play(TimeWasting(false)) }
        assertEquals(5, g.i.runs)
        g.allOut().start()
        assertEquals(10, g.i.runs); assertEquals("Blue won by 10 wickets", g.ballWinIfNeeded())
    }
    private fun Game.ballWinIfNeeded(): String { while (s.result == null) ball(6, boundary = true); return s.result!!.text }

    @Test fun `penalty to the defending side raises the target`() {
        val g = Game(t20).allOut().ready().play(Penalty(0))
        assertEquals(6, g.i.target); assertEquals(5, g.s.total(0))
    }

    @Test fun `concussion replacement can bat but not after the original was out`() {
        val sub = PlayerRef(500, "Sub", Role.BATTER)
        val hurt = Game(t20).ready().play(RetireHurt(1)).play(Replace(0, 1, sub))
        hurt.refuse(NewBatter(1)); hurt.play(NewBatter(500))
        val out = Game(t20).out().play(Replace(0, 1, sub))
        out.refuse(NewBatter(500))
    }

    @Test fun `concession and abandonment`() {
        assertEquals("Blue won (conceded)", Game(t20).ready().play(EndMatch("conceded", 1)).s.result!!.text)
        assertEquals("No result (rain)", Game(t20).ready().play(EndMatch("rain")).s.result!!.text)
    }

    // ---- Whole matches ----

    /** Plays random but legal matches and checks that every scorecard balances. */
    @Test fun `random matches always balance, finish and replay identically`() {
        val json = Json
        val serializer = ListSerializer(MatchEvent.serializer())
        val results = mutableMapOf<String, Int>()
        for (format in Format.entries) repeat(if (format == Format.TEST) 40 else 400) { seed ->
            val r = Random(seed); val g = Game(Rules.of(format, superOverOnTie = seed % 2 == 0))
            var guard = 0
            while (g.s.result == null) {
                check(guard++ < 20_000) { "$format match $seed did not finish" }
                g.ready()
                if (g.s.result != null) break
                g.play(randomEvent(r, g))
                if (format == Format.TEST && g.s.ballsToday() >= 540 && g.s.result == null) g.play(EndDay)
                if (g.s.innings.isNotEmpty()) balance(g.s)
            }
            results.merge(format.name + ":" + g.s.result!!.text.replace(Regex("\\d+"), "n").replace(Regex("Red|Blue"), "X"), 1, Int::plus)
            val decoded = json.decodeFromString(serializer, json.encodeToString(serializer, g.events))
            assertEquals(g.s, Engine.replay(g.config, decoded))
            g.s.innings.forEach { i -> i.batting.forEach { g.s.dismissalText(it) }; i.log.forEach { g.s.commentary(it) } }
        }
        println(results.toSortedMap().entries.joinToString("\n"))
    }

    private fun randomEvent(r: Random, g: Game): MatchEvent {
        val i = g.i
        if (r.nextInt(400) == 0) return Penalty(r.nextInt(2))
        if (r.nextInt(400) == 0) return TimeWasting(r.nextBoolean())
        if (r.nextInt(500) == 0) return RetireHurt(i.striker!!)
        if (r.nextInt(700) == 0) return WicketWithoutBall(i.nonStriker!!, Dismissal.RUN_OUT)
        if (g.s.rules.days > 1 && i.target == null && i.runs > 350 && r.nextInt(60) == 0) return Declare
        val extra = if (r.nextInt(12) == 0) Extra.entries.random(r) else Extra.NONE
        if (r.nextInt(if (g.s.rules.days > 1) 60 else 22) == 0) {
            val kind = Dismissal.allowed(extra, i.freeHitNext).random(r)
            val who = if (kind.eitherBatter && r.nextBoolean()) i.nonStriker!! else i.striker!!
            return Delivery(if (kind.allowsRuns) r.nextInt(3) else 0, extra, wicket = Wicket(kind, who, 0, r.nextBoolean()).copy(fielder = null))
        }
        val runs = listOf(0, 0, 0, 1, 1, 2, 3, 4, 6).random(r)
        if (runs == 0 && (extra == Extra.BYE || extra == Extra.LEG_BYE)) return Delivery()
        return Delivery(runs, extra, boundary = runs >= 4)
    }

    private fun balance(s: MatchState) = s.innings.takeLast(1).forEach { i ->
        assertEquals(i.runs, i.batting.sumOf { it.runs } + i.extras.total, "batting total")
        assertEquals(i.runs, i.bowling.sumOf { it.runs } + i.extras.byes + i.extras.legByes + i.extras.penalties, "bowling total")
        assertEquals(i.balls, i.bowling.sumOf { it.balls }, "balls bowled")
        assertEquals(i.wickets, i.batting.count { it.out != null }, "wickets")
        assertEquals(i.wickets, i.fall.size)
        assertTrue(i.wickets <= i.maxWickets)
        assertTrue(i.striker == null || i.striker != i.nonStriker)
        i.oversLimit?.let { limit ->
            assertTrue(i.balls <= limit * 6)
            if (i.superOver == 0) assertTrue(i.bowling.all { it.oversBegun <= limit / 5 })
        }
    }
}
