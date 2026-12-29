package fr.julok.esamsauvegarde.core.queue

/**
 * Nombre d'envois simultanés. Commence à [START], en ajoute un tant que la vitesse totale y gagne
 * nettement, et revient en arrière sinon. Se réduit dès que Google demande de ralentir ou que le
 * téléphone chauffe. [clock] : horloge monotone en millisecondes.
 */
class ParallelLimit(private val clock: () -> Long) {
    private var limit = START
    private var windowStart = clock()
    private var windowBytes = 0L

    /** Vitesse mesurée avant le dernier ajout, à comparer avec celle d'après. */
    private var speedBefore: Double? = null
    private var holdUntil = 0L

    var hot = false
        @Synchronized get
        @Synchronized set

    @get:Synchronized
    val value: Int get() = if (hot) 1 else limit

    /** Octets réellement partis depuis le dernier appel. [saturated] : toutes les places étaient prises. */
    @Synchronized
    fun onBytes(bytes: Long, saturated: Boolean) {
        windowBytes += bytes
        val now = clock()
        if (!saturated) return restart(now)
        val elapsed = now - windowStart
        if (elapsed < WINDOW_MS) return
        val speed = windowBytes * 1000.0 / elapsed
        restart(now)
        val before = speedBefore
        speedBefore = null
        if (before != null && speed < before * WORTHWHILE_GAIN) {
            limit = (limit - 1).coerceAtLeast(1)
            holdUntil = now + HOLD_MS
        } else if (now >= holdUntil && limit < MAX && !hot) {
            speedBefore = speed
            limit++
        }
    }

    /** Google demande de ralentir. */
    @Synchronized
    fun onThrottled() {
        limit = (limit / 2).coerceAtLeast(1)
        speedBefore = null
        holdUntil = clock() + HOLD_MS
        restart(clock())
    }

    private fun restart(now: Long) {
        windowStart = now
        windowBytes = 0
    }

    companion object {
        const val START = 2
        const val MAX = 4
        const val WINDOW_MS = 10_000L
        const val HOLD_MS = 120_000L
        private const val WORTHWHILE_GAIN = 1.10
    }
}
