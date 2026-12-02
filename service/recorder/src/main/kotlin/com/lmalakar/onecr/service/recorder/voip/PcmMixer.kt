package com.lmalakar.onecr.service.recorder.voip

/**
 * Two-input saturating mixer for 16-bit little-endian mono PCM streams
 * (v0.3.7 — the VoIP dual-path capture mixer).
 *
 * Real-time sources never deliver in lockstep, so each input keeps a carry
 * buffer: [pushA]/[pushB] append whole frames, [mixInto] consumes exactly
 * min(framesA, framesB) of them as a saturating sum and keeps the remainder
 * for the next round. When only one input has ever pushed (the other path is
 * disabled or has not started yet), it passes through untouched — a
 * one-path recording is still a recording.
 *
 * v0.3.9: inputs can END mid-call (projection revoked, mic silenced by the
 * concurrent-capture policy). A closed input no longer stalls the mixer —
 * the surviving path passes through (and the closed side's buffered tail
 * still drains) instead of min() freezing at zero and discarding audio.
 *
 * Pure JVM — no Android imports — so the mixing math is unit-testable.
 */
class PcmMixer2(private val maxCarryBytes: Int = DEFAULT_MAX_CARRY_BYTES) {

    private var hasA = false
    private var hasB = false
    private var carryA = ByteArray(0)
    private var carryB = ByteArray(0)

    // Closed flags are set from the reader threads and polled by the mixer
    // thread — they must be volatile.
    @Volatile
    private var closedA = false

    @Volatile
    private var closedB = false

    /** Appends [chunk] (whole frames; a trailing odd byte is ignored) to input A. */
    fun pushA(chunk: ByteArray) {
        if (closedA) return
        hasA = true
        carryA = append(carryA, chunk)
    }

    /** Appends [chunk] (whole frames; a trailing odd byte is ignored) to input B. */
    fun pushB(chunk: ByteArray) {
        if (closedB) return
        hasB = true
        carryB = append(carryB, chunk)
    }

    /** Marks input A as finished (the playback path ended). Irreversible. */
    fun closeA() {
        closedA = true
    }

    /** Marks input B as finished (the mic path ended). Irreversible. */
    fun closeB() {
        closedB = true
    }

    /** True when both inputs are finished and fully drained. */
    val isDrained: Boolean
        get() = closedA && closedB && carryA.isEmpty() && carryB.isEmpty()

    /** Bytes queued on input A (diagnostics). */
    fun queuedABytes(): Int = carryA.size

    /** Bytes queued on input B (diagnostics). */
    fun queuedBBytes(): Int = carryB.size

    /**
     * Writes the next mixed frames into [dst]; returns the number of bytes
     * written (always a whole number of 2-byte frames).
     */
    fun mixInto(dst: ByteArray): Int {
        if (!hasA && !hasB) return 0

        val bothLive = !closedA && !closedB
        if (bothLive && hasA && hasB) {
            // Normal two-path mixing: consume exactly the overlap; the shorter
            // side's remainder stays queued until it catches up. (A momentary
            // empty carry on a live path means WAIT, not pass-through — real
            // readers never deliver in lockstep.)
            val bytes = minOf(carryA.size, carryB.size)
            val whole = bytes - (bytes % 2)
            var i = 0
            while (i < whole) {
                val mixed = (le16(carryA, i) + le16(carryB, i)).coerceIn(-32768, 32767)
                dst[i] = (mixed and 0xFF).toByte()
                dst[i + 1] = ((mixed shr 8) and 0xFF).toByte()
                i += 2
            }
            carryA = drop(carryA, whole)
            carryB = drop(carryB, whole)
            return whole
        }

        if (bothLive) {
            // One live path: pass it through untouched (capped to dst, whole frames).
            val src = if (hasA) carryA else carryB
            val bytes = minOf(src.size, dst.size)
            val whole = bytes - (bytes % 2)
            System.arraycopy(src, 0, dst, 0, whole)
            if (hasA) carryA = drop(carryA, whole) else carryB = drop(carryB, whole)
            return whole
        }

        // v0.3.9 — at least one side ENDED mid-call (projection revoked, mic
        // silenced by the concurrent-capture policy). Drain the ended side's
        // buffered tail into the live stream, then let the survivor pass
        // through, instead of min() freezing at zero and discarding audio.
        val aHas = hasA && carryA.isNotEmpty()
        val bHas = hasB && carryB.isNotEmpty()
        if (aHas && bHas) {
            val bytes = minOf(carryA.size, carryB.size)
            val whole = bytes - (bytes % 2)
            var i = 0
            while (i < whole) {
                val mixed = (le16(carryA, i) + le16(carryB, i)).coerceIn(-32768, 32767)
                dst[i] = (mixed and 0xFF).toByte()
                dst[i + 1] = ((mixed shr 8) and 0xFF).toByte()
                i += 2
            }
            carryA = drop(carryA, whole)
            carryB = drop(carryB, whole)
            return whole
        }
        if (!aHas && !bHas) return 0
        val useA = aHas
        val src = if (useA) carryA else carryB
        val bytes = minOf(src.size, dst.size)
        val whole = bytes - (bytes % 2)
        System.arraycopy(src, 0, dst, 0, whole)
        if (useA) carryA = drop(carryA, whole) else carryB = drop(carryB, whole)
        return whole
    }

    // ------------------------------------------------------------------

    private fun append(carry: ByteArray, chunk: ByteArray): ByteArray {
        val usable = chunk.size - (chunk.size % 2)
        if (usable == 0) return carry
        val merged = ByteArray(carry.size + usable)
        System.arraycopy(carry, 0, merged, 0, carry.size)
        System.arraycopy(chunk, 0, merged, carry.size, usable)
        return if (merged.size > maxCarryBytes) {
            // Memory guard for a stalled consumer: keep the newest frames.
            merged.copyOfRange(merged.size - maxCarryBytes, merged.size)
        } else {
            merged
        }
    }

    private fun drop(carry: ByteArray, bytes: Int): ByteArray =
        if (bytes == 0) carry else carry.copyOfRange(bytes, carry.size)

    /** Signed 16-bit little-endian sample at [offset]. */
    private fun le16(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or (buf[offset + 1].toInt() shl 8)

    private companion object {
        /** Memory guard per input: ~4 s of 16 kHz mono, far beyond jitter. */
        const val DEFAULT_MAX_CARRY_BYTES = 256 * 1024
    }
}
