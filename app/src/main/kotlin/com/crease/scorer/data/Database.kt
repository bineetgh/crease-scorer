package com.crease.scorer.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import com.crease.engine.Format
import com.crease.engine.Hand
import com.crease.engine.Role
import kotlinx.coroutines.flow.Flow

const val INTERNATIONAL = "INTERNATIONAL"
const val CUSTOM = "CUSTOM"

@Entity(tableName = "teams")
data class TeamEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val shortName: String,
    /** [INTERNATIONAL], [CUSTOM] or a league name such as "IPL". */
    val competition: String,
    /** RGB hex without the leading "#". */
    val colour: String,
    /** Season or date the squad list refers to. */
    val squadLabel: String = "",
)

@Entity(tableName = "players")
data class PlayerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val role: Role,
    val hand: Hand? = null,
)

/** Many-to-many: one player can appear for a country and several leagues. */
@Entity(
    tableName = "team_players",
    primaryKeys = ["teamId", "playerId"],
    indices = [Index("playerId")],
    foreignKeys = [
        ForeignKey(TeamEntity::class, ["id"], ["teamId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(PlayerEntity::class, ["id"], ["playerId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class TeamPlayerEntity(val teamId: Long, val playerId: Long)

@Entity(tableName = "venues")
data class VenueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val city: String,
    val country: String,
) {
    val label get() = listOf(name, city).filter { it.isNotBlank() }.joinToString(", ")
}

/** [config] is a full snapshot of the setup. [status] is a cached summary for the home list. */
@Entity(tableName = "matches")
data class MatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long,
    val title: String,
    val format: Format,
    val venue: String,
    val config: String,
    val status: String,
    val finished: Boolean = false,
)

/** Append-only scoring log. Undo removes the highest [seq]. */
@Entity(
    tableName = "events",
    primaryKeys = ["matchId", "seq"],
    foreignKeys = [ForeignKey(MatchEntity::class, ["id"], ["matchId"], onDelete = ForeignKey.CASCADE)],
)
data class EventEntity(val matchId: Long, val seq: Int, val json: String)

data class TeamWithCount(@Embedded val team: TeamEntity, @ColumnInfo(name = "playerCount") val playerCount: Int)

@Dao
interface SquadDao {
    @Query("SELECT COUNT(*) FROM teams") suspend fun teamCount(): Int

    @Query(
        "SELECT t.*, (SELECT COUNT(*) FROM team_players tp WHERE tp.teamId = t.id) AS playerCount " +
            "FROM teams t ORDER BY t.competition, t.name"
    )
    fun teams(): Flow<List<TeamWithCount>>

    @Query("SELECT * FROM teams WHERE id = :id") fun team(id: Long): Flow<TeamEntity?>

    @Query(
        "SELECT p.* FROM players p JOIN team_players tp ON tp.playerId = p.id " +
            "WHERE tp.teamId = :teamId ORDER BY p.name"
    )
    fun squad(teamId: Long): Flow<List<PlayerEntity>>

    @Query("SELECT * FROM players WHERE name LIKE '%' || :text || '%' ORDER BY name LIMIT 30")
    suspend fun searchPlayers(text: String): List<PlayerEntity>

    @Query("SELECT * FROM venues ORDER BY country, name") fun venues(): Flow<List<VenueEntity>>

    @Insert suspend fun insertTeam(team: TeamEntity): Long
    @Insert suspend fun insertTeams(teams: List<TeamEntity>)
    @Update suspend fun updateTeam(team: TeamEntity)
    @Query("DELETE FROM teams WHERE id = :id") suspend fun deleteTeam(id: Long)

    @Insert suspend fun insertPlayer(player: PlayerEntity): Long
    @Insert suspend fun insertPlayers(players: List<PlayerEntity>)
    @Update suspend fun updatePlayer(player: PlayerEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTeamPlayers(links: List<TeamPlayerEntity>)
    @Query("DELETE FROM team_players WHERE teamId = :teamId AND playerId = :playerId")
    suspend fun removeFromTeam(teamId: Long, playerId: Long)

    @Insert suspend fun insertVenue(venue: VenueEntity): Long
    @Insert suspend fun insertVenues(venues: List<VenueEntity>)
    @Query("DELETE FROM venues WHERE id = :id") suspend fun deleteVenue(id: Long)
}

@Dao
interface MatchDao {
    @Query("SELECT * FROM matches ORDER BY finished, createdAt DESC") fun matches(): Flow<List<MatchEntity>>
    @Query("SELECT * FROM matches WHERE id = :id") suspend fun match(id: Long): MatchEntity?
    @Query("SELECT * FROM events WHERE matchId = :matchId ORDER BY seq") suspend fun events(matchId: Long): List<EventEntity>

    @Insert suspend fun insertMatch(match: MatchEntity): Long
    @Insert suspend fun insertEvent(event: EventEntity)
    @Query("DELETE FROM events WHERE matchId = :matchId AND seq = :seq") suspend fun deleteEvent(matchId: Long, seq: Int)
    @Query("UPDATE matches SET status = :status, finished = :finished WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, finished: Boolean)
    @Query("DELETE FROM matches WHERE id = :id") suspend fun deleteMatch(id: Long)
}

@Database(
    entities = [
        TeamEntity::class, PlayerEntity::class, TeamPlayerEntity::class, VenueEntity::class,
        MatchEntity::class, EventEntity::class,
    ],
    version = 1,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun squads(): SquadDao
    abstract fun matches(): MatchDao
}
