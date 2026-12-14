/*
 * Copyright (C) 2026 Melo Project
 *
 * Licensed under the GNU General Public License, version 3 or later.
 * You may obtain a copy of the License at
 *
 *      https://www.gnu.org/licenses/gpl-3.0.html
 */
package `in`.melo.data.youtube.innertubex

import android.content.Context
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps a phone whose cipher solver crashes the whole app from crashing it again and again.
 *
 * The solver runs in a native JavaScript engine, and when that engine segfaults the process dies
 * before any code can catch it. So the guard leaves a note before each solve and removes it after:
 * a note still there at the next start means the last process died mid-solve. Two such deaths in a
 * day pause the solver for a day, and tracks open through the other YouTube path meanwhile.
 */
internal object CipherSolverGuard {
    private const val CRASH_LIMIT = 2
    private const val WINDOW_MS = 24L * 60 * 60 * 1000
    private const val PAUSE_MS = 24L * 60 * 60 * 1000
    private const val PREFS = "cipher_solver_guard"
    private const val RUNNING = "running"
    private const val HISTORY = "crashes"

    /** The crashes still inside the window that counts them. */
    internal fun recentCrashes(history: List<Long>, now: Long): List<Long> =
        history.filter { now - it in 0..WINDOW_MS }

    /** When the pause ends: 0 when there is none. */
    internal fun pausedUntil(history: List<Long>, now: Long): Long {
        val recent = recentCrashes(history, now)
        return if (recent.size >= CRASH_LIMIT) recent.max() + PAUSE_MS else 0L
    }

    @Volatile private var prefs: android.content.SharedPreferences? = null
    private val active = AtomicInteger(0)

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (stored.getBoolean(RUNNING, false)) {
                val now = System.currentTimeMillis()
                val history = recentCrashes(read(stored), now) + now
                stored.edit().putString(HISTORY, history.joinToString(",")).putBoolean(RUNNING, false).commit()
            }
            prefs = stored
        }
    }

    /** Whether the solver is paused after repeated crashes. */
    val paused: Boolean
        get() {
            val stored = prefs ?: return false
            val now = System.currentTimeMillis()
            return now < pausedUntil(read(stored), now)
        }

    /** Runs [block] with the note in place, however many solves overlap. */
    suspend fun <T> guarded(block: suspend () -> T): T {
        if (active.getAndIncrement() == 0) prefs?.edit()?.putBoolean(RUNNING, true)?.commit()
        try {
            return block()
        } finally {
            if (active.decrementAndGet() == 0) prefs?.edit()?.putBoolean(RUNNING, false)?.commit()
        }
    }

    private fun read(stored: android.content.SharedPreferences): List<Long> =
        stored.getString(HISTORY, null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
}
