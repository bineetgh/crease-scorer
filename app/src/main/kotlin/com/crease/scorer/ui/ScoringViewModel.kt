package com.crease.scorer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.crease.engine.Engine
import com.crease.engine.MatchEvent
import com.crease.engine.PlayerRef
import com.crease.engine.RuleViolation
import com.crease.scorer.data.LoadedMatch
import com.crease.scorer.data.Repository
import com.crease.scorer.data.toRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ScoringViewModel(private val repository: Repository, private val matchId: Long) : ViewModel() {
    var match by mutableStateOf<LoadedMatch?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** Keeps taps in order: each one is validated against, and saved after, the one before it. */
    private val lock = Mutex()

    init {
        viewModelScope.launch { lock.withLock { match = repository.load(matchId) } }
    }

    /** Validates, saves, then shows the event. Nothing appears on screen that is not already on disk. */
    fun record(event: MatchEvent) {
        viewModelScope.launch {
            lock.withLock {
                val current = match ?: return@withLock
                try {
                    val next = Engine.apply(current.state, event)
                    repository.append(matchId, current.events.size, event, next)
                    match = LoadedMatch(next, current.events + event)
                } catch (e: RuleViolation) {
                    message = e.message
                }
            }
        }
    }

    fun undo() {
        viewModelScope.launch {
            lock.withLock {
                val current = match?.takeIf { it.events.isNotEmpty() } ?: return@withLock
                val events = current.events.dropLast(1)
                val state = withContext(Dispatchers.Default) { Engine.replay(current.state.config, events) }
                repository.removeLast(matchId, events.size, state)
                match = LoadedMatch(state, events)
            }
        }
    }

    fun messageShown() { message = null }

    /** Squad members outside the match who could replace a concussed player. */
    suspend fun replacementOptions(team: Int): List<PlayerRef> {
        val state = match?.state ?: return emptyList()
        val playing = state.teams.flatMap { t -> t.players.map { it.id } }.toSet()
        return repository.squad(state.teams[team].sourceTeamId).first().map { it.toRef() }.filter { it.id !in playing }
    }
}
