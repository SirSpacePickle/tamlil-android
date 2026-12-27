package com.sirspacepickle.tamlil

import com.sirspacepickle.tamlil.data.Entry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

sealed interface JobState {
    data class Working(val stage: String, val percent: Int, val text: String = "", val part: String = "") : JobState
    data class Done(val entry: Entry, val cached: Boolean = false) : JobState
    data class Error(val message: String) : JobState
}

object Jobs {
    private val _states = MutableStateFlow<Map<Long, JobState>>(emptyMap())
    val states: StateFlow<Map<Long, JobState>> = _states

    /** Jobs whose popup is currently on screen. */
    val visible: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    fun set(id: Long, s: JobState) = _states.update { it + (id to s) }
    fun drop(id: Long) = _states.update { it - id }
}
