package com.crease.scorer.data

import androidx.room.withTransaction
import com.crease.engine.Engine
import com.crease.engine.Hand
import com.crease.engine.MatchConfig
import com.crease.engine.MatchEvent
import com.crease.engine.MatchState
import com.crease.engine.PlayerRef
import com.crease.engine.Role
import com.crease.engine.summary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Shape of assets/seed.json, produced by scripts/make_seed.py. */
@Serializable
private data class Seed(val version: Int, val players: List<SeedPlayer>, val teams: List<SeedTeam>, val venues: List<SeedVenue>)

@Serializable
private data class SeedPlayer(val id: Long, val name: String, val role: Role, val hand: Hand? = null)

@Serializable
private data class SeedTeam(
    val id: Long, val name: String, val shortName: String, val competition: String,
    val colour: String, val squadLabel: String, val playerIds: List<Long>,
)

@Serializable
private data class SeedVenue(val id: Long, val name: String, val city: String, val country: String)

/** A loaded match: its current state and how many events produced it. */
data class LoadedMatch(val state: MatchState, val events: List<MatchEvent>)

/** The only way the UI reaches storage. [readSeed] returns the bundled seed file's text. */
class Repository(private val db: AppDatabase, private val readSeed: () -> String) {
    private val squads = db.squads()
    private val matches = db.matches()
    private val json = Json { ignoreUnknownKeys = true }

    val teams = squads.teams()
    val venues = squads.venues()
    val matchList = matches.matches()

    /** Loads the bundled squads on first launch only, so the user's later edits are never overwritten. */
    suspend fun seedIfEmpty() = withContext(Dispatchers.IO) {
        if (squads.teamCount() > 0) return@withContext
        val seed = json.decodeFromString<Seed>(readSeed())
        db.withTransaction {
            squads.insertPlayers(seed.players.map { PlayerEntity(it.id, it.name, it.role, it.hand) })
            squads.insertTeams(seed.teams.map { TeamEntity(it.id, it.name, it.shortName, it.competition, it.colour, it.squadLabel) })
            squads.insertTeamPlayers(seed.teams.flatMap { t -> t.playerIds.map { TeamPlayerEntity(t.id, it) } })
            squads.insertVenues(seed.venues.map { VenueEntity(it.id, it.name, it.city, it.country) })
        }
    }

    // ---- Squads and venues ----

    fun team(id: Long) = squads.team(id)
    fun squad(teamId: Long) = squads.squad(teamId)
    suspend fun searchPlayers(text: String) = squads.searchPlayers(text)

    suspend fun saveTeam(team: TeamEntity): Long =
        if (team.id == 0L) squads.insertTeam(team) else team.id.also { squads.updateTeam(team) }

    suspend fun deleteTeam(id: Long) = squads.deleteTeam(id)

    /** Saves a player and makes sure they belong to [teamId]. Edits apply to every team the player is in. */
    suspend fun savePlayer(teamId: Long, player: PlayerEntity) = db.withTransaction {
        val id = if (player.id == 0L) squads.insertPlayer(player) else player.id.also { squads.updatePlayer(player) }
        squads.insertTeamPlayers(listOf(TeamPlayerEntity(teamId, id)))
    }

    suspend fun removeFromTeam(teamId: Long, playerId: Long) = squads.removeFromTeam(teamId, playerId)
    suspend fun addVenue(venue: VenueEntity) = squads.insertVenue(venue)
    suspend fun deleteVenue(id: Long) = squads.deleteVenue(id)

    // ---- Matches ----

    suspend fun createMatch(config: MatchConfig): Long = matches.insertMatch(
        MatchEntity(
            createdAt = System.currentTimeMillis(),
            title = config.teams.joinToString(" v ") { it.name },
            format = config.rules.format,
            venue = config.venue,
            config = json.encodeToString(config),
            status = MatchState(config).summary(),
        )
    )

    /** Rebuilds a match by replaying its log. Returns null if it was deleted. */
    suspend fun load(matchId: Long): LoadedMatch? = withContext(Dispatchers.Default) {
        val match = matches.match(matchId) ?: return@withContext null
        val config = json.decodeFromString<MatchConfig>(match.config)
        val events = matches.events(matchId).map { json.decodeFromString<MatchEvent>(it.json) }
        LoadedMatch(Engine.replay(config, events), events)
    }

    /** Stores one event together with the resulting summary, so the two can never disagree. */
    suspend fun append(matchId: Long, seq: Int, event: MatchEvent, after: MatchState) = db.withTransaction {
        matches.insertEvent(EventEntity(matchId, seq, json.encodeToString<MatchEvent>(event)))
        matches.updateStatus(matchId, after.summary(), after.result != null)
    }

    suspend fun removeLast(matchId: Long, seq: Int, after: MatchState) = db.withTransaction {
        matches.deleteEvent(matchId, seq)
        matches.updateStatus(matchId, after.summary(), after.result != null)
    }

    suspend fun deleteMatch(id: Long) = matches.deleteMatch(id)
}

fun PlayerEntity.toRef() = PlayerRef(id, name, role, hand)
