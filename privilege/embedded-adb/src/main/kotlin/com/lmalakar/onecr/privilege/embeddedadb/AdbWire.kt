package com.lmalakar.onecr.privilege.embeddedadb

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared adb wire codec for both connection kinds (v0.3.2): the buffered
 * command client ([AdbClient]) and the dedicated PCM streaming client
 * ([AdbStreamClient]). Packet framing per AOSP adb.h (types.h amessage):
 * `cmd(4) arg0 arg1 data-len data-checksum data-magic payload` — all integers
 * in NATIVE byte order, i.e. LITTLE_ENDIAN on every Android device (adbd
 * memcpy's the struct), and `magic = cmd ^ 0xffffffff`.
 *
 * v0.3.9 fixes two interop breakers the old self-consistent mock could never
 * catch: the header was written BIG_ENDIAN (real adbd read the payload length
 * byte-swapped and dropped the connection on the first OPEN), and the magic
 * word was checksum-derived instead of command-derived (adbd's check_header
 * rejects those packets outright). Checksums: since protocol version
 * 0x01000001 adbd sends data_check = 0, so the strict payload checksum is only
 * enforced when a non-zero one is declared.
 *
 * Shell v2 frame = `[id u8][len u32 LE][data]`, ids 0..3 = stdin/stdout/stderr/exit.
 */
internal object AdbWire {

    const val VERSION = 0x01000001
    const val DEFAULT_MAX_PAYLOAD = 256 * 1024

    /** adb's own hard cap (adb.h MAX_PAYLOAD) — never trust a larger peer claim. */
    const val MAX_PAYLOAD_LIMIT = 1024 * 1024
    const val CONNECT_TIMEOUT_MS = 10_000

    val CMD_CNXN = cmdInt("CNXN")
    val CMD_AUTH = cmdInt("AUTH")
    val CMD_OPEN = cmdInt("OPEN")
    val CMD_OKAY = cmdInt("OKAY")
    val CMD_CLSE = cmdInt("CLSE")
    val CMD_WRTE = cmdInt("WRTE")

    const val FRAME_STDIN = 0
    const val FRAME_STDOUT = 1
    const val FRAME_STDERR = 2
    const val FRAME_EXIT = 3

    val NEXT_LOCAL_ID = AtomicInteger(1)
    val EMPTY = ByteArray(0)

    data class Packet(val cmd: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    fun writePacket(out: OutputStream, cmd: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val checksum = payload.sumOf { (it.toInt() and 0xFF).toLong() }.toInt()
        val buf = ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(cmd)
        buf.putInt(arg0)
        buf.putInt(arg1)
        buf.putInt(payload.size)
        buf.putInt(checksum)
        buf.putInt(cmd.inv()) // magic = command ^ 0xffffffff (adbd's check_header)
        buf.put(payload)
        out.write(buf.array())
        out.flush()
    }

    fun readPacket(input: DataInputStream, maxPayload: Int): Packet {
        val header = ByteArray(24)
        input.readFully(header)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val arg0 = bb.int
        val arg1 = bb.int
        val len = bb.int
        val checksum = bb.int
        val magic = bb.int
        if (magic != cmd.inv()) {
            throw IOException("adb packet magic/command mismatch")
        }
        if (len < 0 || len > maxPayload) {
            throw IOException("adb packet payload ${len}B exceeds sane bounds")
        }
        val payload = ByteArray(len)
        if (len > 0) input.readFully(payload)
        // Protocol version 0x01000001 sends data_check = 0 (AOSP transport.cpp);
        // only a declared checksum is verified.
        if (len > 0 && checksum != 0) {
            val actual = payload.sumOf { (it.toInt() and 0xFF).toLong() }.toInt()
            if (actual != checksum) {
                throw IOException("adb packet payload checksum mismatch")
            }
        }
        return Packet(cmd, arg0, arg1, payload)
    }

    fun cmdString(cmd: Int): String = String(
        byteArrayOf(
            (cmd and 0xFF).toByte(),
            ((cmd ushr 8) and 0xFF).toByte(),
            ((cmd ushr 16) and 0xFF).toByte(),
            ((cmd ushr 24) and 0xFF).toByte(),
        ),
    )

    /**
     * adb command constants are the ASCII command spelled in little-endian
     * order on the wire (A_CNXN = 0x4e584e43 in adb.h): the first character
     * occupies the LOW byte, so adbd's memcpy shows "CNXN".
     */
    fun cmdInt(s: String): Int =
        (s[0].code and 0xFF) or
            ((s[1].code and 0xFF) shl 8) or
            ((s[2].code and 0xFF) shl 16) or
            ((s[3].code and 0xFF) shl 24)
}
