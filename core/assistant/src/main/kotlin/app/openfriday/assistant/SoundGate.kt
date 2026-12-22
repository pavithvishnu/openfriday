package app.openfriday.assistant

/**
 * Decides from loudness alone whether a microphone buffer could be speech, so the wake-word recogniser can rest in a
 * quiet room. It follows the room's noise level and errs on the side of listening: it opens on anything clearly
 * above the noise and stays open for a while after.
 */
class SoundGate(private val holdBuffers: Int = 15) {
    private var floor = 80.0
    private var left = holdBuffers
    val open: Boolean get() = left > 0

    /** True while the recogniser should hear this buffer (100 ms or so of 16-bit audio). */
    fun hear(buf: ShortArray, n: Int): Boolean {
        var sum = 0.0
        for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
        val rms = kotlin.math.sqrt(sum / n.coerceAtLeast(1))
        if (rms > maxOf(floor * 1.6, 70.0)) left = holdBuffers else if (left > 0) left--
        // Falls to a quieter level quickly, climbs to a louder one slowly (a fan switched on).
        floor += (rms - floor) * if (rms < floor) 0.2 else 0.01
        floor = floor.coerceIn(20.0, 3000.0)
        return open
    }
}
