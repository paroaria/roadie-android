package ai.paroaria.roadie.internal

import java.security.SecureRandom

/**
 * ULID generation for the auto `Idempotency-Key` on non-streaming create calls
 * (§21.1). A ULID is 128 bits — a 48-bit millisecond timestamp plus 80 bits of
 * randomness — Crockford-base32 encoded to 26 characters. Uniqueness (not
 * unpredictability) is what an idempotency key needs; a [SecureRandom] source is
 * used for the random half regardless.
 */
internal object Ulid {
    private const val ENCODING = "0123456789ABCDEFGHJKMNPQRSTVWXYZ" // Crockford base32
    private const val TIME_LEN = 10
    private const val RANDOM_LEN = 16
    private val random = SecureRandom()

    fun next(now: Long = System.currentTimeMillis()): String =
        encodeTime(now) + encodeRandom()

    private fun encodeTime(now: Long): String {
        var time = now
        val out = CharArray(TIME_LEN)
        for (i in TIME_LEN - 1 downTo 0) {
            val mod = (time % ENCODING.length).toInt()
            out[i] = ENCODING[mod]
            time /= ENCODING.length
        }
        return String(out)
    }

    private fun encodeRandom(): String {
        val bytes = ByteArray(RANDOM_LEN)
        random.nextBytes(bytes)
        val out = CharArray(RANDOM_LEN)
        for (i in 0 until RANDOM_LEN) {
            out[i] = ENCODING[(bytes[i].toInt() and 0xFF) % ENCODING.length]
        }
        return String(out)
    }
}
