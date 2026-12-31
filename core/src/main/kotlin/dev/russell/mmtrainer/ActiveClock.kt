package dev.russell.mmtrainer

/**
 * Seconds that only pass while the app is on screen, for answer times and the session budget.
 * Paused and resumed from the UI thread, read from the store thread too.
 */
class ActiveClock(private val source: () -> Double) : () -> Double {
    private var away = 0.0                 // total time spent paused
    private var pausedAt: Double? = null

    @Synchronized
    override fun invoke(): Double = (pausedAt ?: source()) - away

    @Synchronized
    fun pause() {
        if (pausedAt == null) pausedAt = source()
    }

    @Synchronized
    fun resume() {
        away += source() - (pausedAt ?: return)
        pausedAt = null
    }
}
