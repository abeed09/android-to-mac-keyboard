package local.btkeyboard.typing

import kotlin.random.Random

/**
 * The only randomness the timing engines are allowed to use.
 * Tests pass a seeded or scripted implementation. Production uses [KotlinRandomProvider].
 */
interface RandomProvider {
    /** A value in `[0, 1)`. */
    fun nextDouble(): Double

    /** A value in `[from, until)`. */
    fun nextLong(from: Long, until: Long): Long
}

class KotlinRandomProvider(
    private val random: Random = Random.Default,
) : RandomProvider {
    override fun nextDouble(): Double = random.nextDouble()

    override fun nextLong(from: Long, until: Long): Long = random.nextLong(from, until)
}
