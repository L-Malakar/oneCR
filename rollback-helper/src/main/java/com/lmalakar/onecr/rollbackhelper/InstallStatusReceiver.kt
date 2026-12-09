package com.lmalakar.onecr.rollbackhelper

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.Looper

/**
 * v0.3.21 — the PackageInstaller session's status receiver (helper v1.5).
 *
 * The v0.3.13–v0.3.20 install step fired ACTION_INSTALL_PACKAGE at a content
 * URI and hoped the right installer resolved it. The user's v0.3.21 report
 * ("after helper open error says App not found") is that hope failing: the
 * grant-race after the uninstall, or a market app answering the resolver,
 * ends in the system's bare "App not found" dialog. The session API removes
 * the whole class of failure — the helper WRITES the APK bytes straight into
 * the system's staging session (no provider, no grant, no resolver), commits,
 * and this receiver handles what comes back:
 *
 *  - STATUS_PENDING_USER_ACTION: the system's confirm dialog, launched from
 *    here (the helper activity is in the foreground at this moment, so the
 *    background-start restriction does not bite);
 *  - STATUS_SUCCESS: the older version is on — the dance's stage flips to
 *    DONE and the data push-back runs (the receiver cannot touch the
 *    activity's TextViews directly; the activity re-reads everything on the
 *    next resume, and the receiver posts a status refresh through the
 *    handler-bound callback the activity registered);
 *  - STATUS_FAILURE / STATUS_USER_REJECTED: the status line says so and the
 *    manual "Install v… now" button comes back on the next resume.
 *
 * The receiver is exported=false — only the system's PackageInstaller can
 * deliver a session status to it.
 */
class InstallStatusReceiver : BroadcastReceiver() {

    /** The activity registers itself so the receiver can push status text. */
    companion object {
        const val ACTION_STATUS = "com.lmalakar.onecr.rollbackhelper.INSTALL_STATUS"
        const val EXTRA_SESSION_ID = "com.lmalakar.onecr.rollbackhelper.extra.SESSION_ID"

        @Volatile
        var statusListener: ((String) -> Unit)? = null
    }

    private val ui = Handler(Looper.getMainLooper())

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_STATUS) return
        val extras = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        val sessionId = intent.getIntExtra(EXTRA_SESSION_ID, -1)
        val prefs = context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
        val version = prefs.getString(MainActivity.KEY_VERSION, "").orEmpty()

        when (extras) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // The system wants its confirm dialog opened — the intent is
                // handed over inside EXTRA_INTENT.
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    runCatching {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(confirm)
                    }
                } else {
                    post("The installer did not return a confirmation dialog — " +
                        "tap 'Install v$version now' to retry.")
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                prefs.edit().putString(MainActivity.KEY_STAGE, MainActivity.STAGE_DONE).apply()
                post("v$version installed — your data backup is being restored by oneCR. " +
                    "This helper cleans itself up.")
            }

            else -> {
                // STATUS_FAILURE and every specific failure code land here —
                // a user-cancelled confirm dialog included ("Installation
                // cancelled by user" rides in the status message).
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    ?: "the installer reported an unknown error"
                post("The install did not finish ($message). Tap 'Install v$version now' to retry.")
            }
        }
    }

    private fun post(text: String) {
        statusListener?.let { ui.post { it(text) } }
    }

    /** The PendingIntent the session's commit() reports back to. */
    fun statusPendingIntent(context: Context, sessionId: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            sessionId,
            Intent(context, InstallStatusReceiver::class.java)
                .setAction(ACTION_STATUS)
                .putExtra(EXTRA_SESSION_ID, sessionId),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
