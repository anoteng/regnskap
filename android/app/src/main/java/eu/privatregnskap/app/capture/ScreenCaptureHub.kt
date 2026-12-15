package eu.privatregnskap.app.capture

import eu.privatregnskap.app.data.repository.Screenshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hands screen captures from [ScreenCaptureService] to the import screen.
 *
 * The captures stay in memory only. They never reach the gallery, which is
 * the point: nothing piles up on the phone to be cleared away afterwards.
 */
@Singleton
class ScreenCaptureHub @Inject constructor() {
    private val shots = mutableListOf<Screenshot>()

    private val _count = MutableStateFlow(0)
    val count: StateFlow<Int> = _count.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _finished = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when a session ends with captures to review. */
    val finished: SharedFlow<Unit> = _finished.asSharedFlow()

    @Synchronized
    fun add(shot: Screenshot, limit: Int): Boolean {
        if (shots.size >= limit) return false
        shots += shot
        _count.value = shots.size
        return true
    }

    @Synchronized
    fun takeAll(): List<Screenshot> {
        val out = shots.toList()
        shots.clear()
        _count.value = 0
        return out
    }

    fun started() {
        _running.value = true
    }

    fun stopped(review: Boolean) {
        _running.value = false
        if (review) _finished.tryEmit(Unit)
    }
}
