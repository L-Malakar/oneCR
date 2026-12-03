package com.lmalakar.onecr.privilege.shizuku

import android.os.ParcelFileDescriptor
import android.system.Os
import com.lmalakar.onecr.privilege.api.CaptureProtocol
import java.util.concurrent.TimeUnit

/**
 * The ENTIRE privileged surface of oneCR (M2 edition).
 *
 * This class is loaded by the Shizuku server into its own process, which runs as
 * the adb shell user (UID 2000). Everything here executes with shell privileges —
 * keep it tiny, auditable and free of app logic. The audio-capture methods
 * (probe/start/stop with pipe FDs) join this same class in M3.
 *
 * Conventions (see IShellService.aidl):
 *  - [exec] returns combined stdout+stderr plus a trailing "__onecr_exit__N" line;
 *  - the app-side provider parses that trailer into a real exit code.
 */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        // Reserved method the Shizuku server calls when unbinding (remove=true).
        System.exit(0)
    }

    override fun exec(command: String): String {
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = runCatching {
                process.inputStream.use { it.readBytes().decodeToString() }
            }.getOrDefault("")

            val finished = runCatching {
                process.waitFor(EXEC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.getOrDefault(false)
            if (!finished) {
                runCatching { process.destroyForcibly() }
            }
            val code = runCatching { process.exitValue() }.getOrDefault(-1)
            "$output\n$EXIT_MARKER$code"
        } catch (t: Throwable) {
            "\n$EXIT_MARKER-1 ${t.message.orEmpty().replace('\n', ' ')}"
        }
    }

    override fun getUid(): Int = runCatching { Os.getuid() }.getOrDefault(-1)

    /**
     * M3: spawn the capture process (`CLASSPATH=<apk> app_process … CaptureMain …`)
     * as this process (UID 2000) and pipe its PCM back over binder.
     *
     * spec    — the full shell command (CaptureProtocol.startCommand);
     * control — write end the app uses to send the stop word (becomes the
     *           capture process's stdin);
     * return  — read end of a pipe carrying the process's raw stdout (PCM).
     *
     * Short-lived pump threads move bytes between the process streams and
     * the binder pipes; both die with the process. Errors are reported by
     * closing the returned pipe (the app sees EOF immediately).
     */
    override fun openCaptureStream(spec: String, control: ParcelFileDescriptor): ParcelFileDescriptor {
        try {
            val pcmPipe = ParcelFileDescriptor.createPipe() // [0]=read, [1]=write
            val pcmWrite = ParcelFileDescriptor.AutoCloseOutputStream(pcmPipe[1])
            val process = ProcessBuilder("sh", "-c", spec)
                .redirectErrorStream(false)
                .start()

            // v0.3.10: the capture process announces the rate the HAL actually
            // granted (`RATE|<hz>`) on stderr BEFORE its first PCM byte. The
            // embedded-ADB path reads that line from its stderr buffer; the
            // Shizuku pipe used to drain stderr to nowhere and the engine fell
            // back to 16 kHz — mislabeling the WAV header and the journal
            // duration whenever the HAL granted a different rate. The stderr
            // pump now forwards the line as a small header on the PCM pipe,
            // ahead of the audio; the app-side stream strips it again.
            val rateReady = java.util.concurrent.CountDownLatch(1)
            Thread({
                try {
                    process.errorStream.use { err ->
                        val buf = ByteArray(4_096)
                        val head = StringBuilder()
                        var announced = false
                        while (true) {
                            val n = err.read(buf)
                            if (n <= 0) break // stderr EOF (or process exit)
                            if (announced) continue // diagnostics — drain quietly
                            head.append(String(buf, 0, n, Charsets.UTF_8))
                            val idx = head.indexOf(CaptureProtocol.RATE_LINE_PREFIX)
                            val nl = head.indexOf("\n", idx)
                            if (idx >= 0 && nl > idx) {
                                runCatching {
                                    pcmWrite.write(head.substring(idx, nl + 1).toByteArray(Charsets.UTF_8))
                                    pcmWrite.flush()
                                }
                                announced = true
                            } else if (head.length > 65_536) {
                                break // runaway stderr — never block forever
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // stderr gone — release the PCM pump either way
                } finally {
                    rateReady.countDown()
                }
            }, "onecr-stderr-rate").apply { isDaemon = true }.start()

            // process stdout → pcm pipe write end (PCM bytes only, after the
            // rate header; held back until the stderr pump had its chance so
            // the header always precedes the audio).
            Thread({
                try {
                    rateReady.await(RATE_HEADER_WAIT_MS, TimeUnit.MILLISECONDS)
                    process.inputStream.use { src ->
                        pcmWrite.use { dst ->
                            src.copyTo(dst, PUMP_BUFFER_BYTES)
                        }
                    }
                } catch (_: Throwable) {
                    runCatching { pcmPipe[1].close() }
                } finally {
                    runCatching { process.waitFor(EXEC_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
                }
            }, "onecr-pcm-pump").apply { isDaemon = true }.start()

            // control pipe read end → process stdin (the "stop" word).
            Thread({
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(control).use { src ->
                        process.outputStream.use { dst ->
                            src.copyTo(dst, PUMP_BUFFER_BYTES)
                        }
                    }
                } catch (_: Throwable) {
                    // control closed — EOF also signals the capture process to stop
                } finally {
                    runCatching { process.outputStream.close() }
                }
            }, "onecr-control-pump").apply { isDaemon = true }.start()

            return pcmPipe[0]
        } catch (t: Throwable) {
            runCatching { control.close() }
            // An empty closed pipe = immediate EOF on the app side.
            val pipe = ParcelFileDescriptor.createPipe()
            runCatching { pipe[1].close() }
            return pipe[0]
        }
    }

    companion object {
        private const val EXEC_TIMEOUT_SECONDS = 10L
        private const val PUMP_BUFFER_BYTES = 16 * 1024

        /** How long the PCM pump waits for the rate header before flowing. */
        private const val RATE_HEADER_WAIT_MS = 4_000L

        const val EXIT_MARKER = "__onecr_exit__"
    }
}
