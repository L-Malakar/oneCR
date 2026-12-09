package com.lmalakar.onecr.rollbackhelper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * v0.3.16 — the helper's safety net. The v0.3.15 dance worked only while the
 * helper's activity stayed alive; if Android killed the process during the
 * uninstall (or the user dismissed the grant screen the wrong way), there was
 * no icon to come back to and the rollback stalled between its two halves.
 *
 * Two protected system broadcasts now carry the dance across any gap:
 *
 *  - PACKAGE_FULLY_REMOVED (oneCR): the uninstall landed — restart the dance
 *    at the installer step. The receiver tries to bring the helper activity
 *    up directly and, regardless, posts a heads-up notification ("Rollback
 *    ready — tap to install") that opens the same activity: whichever path
 *    the ROM allows, the installer is one tap away.
 *  - PACKAGE_ADDED (oneCR, not a replacing install): the older version is
 *    back — the rollback landed. v0.3.17: the receiver now completes the
 *    DATA COURIER's return trip itself — it tries to start oneCR with the
 *    data backup's content URI (the new oneCR restores it on its own) and
 *    posts a heads-up "tap to restore your data" fallback whose tap carries
 *    the same hand-off. Afterwards it still offers the self-cleanup so the
 *    icon-less helper never lingers without asking.
 *
 * Both act ONLY when a dance is actually running (the "apk_saved" flag the
 * activity writes once the APK is safely copied) — a plain manual uninstall
 * of oneCR must never trigger installer prompts from stale state.
 */
class DanceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (pkg != MainActivity.MAIN_PACKAGE) return

        val prefs = context.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(MainActivity.KEY_APK_SAVED, false)) return

        when (intent.action) {
            Intent.ACTION_PACKAGE_FULLY_REMOVED -> {
                prefs.edit().putString(MainActivity.KEY_STAGE, MainActivity.STAGE_INSTALLING).apply()
                // Path 1: open the helper directly (works on ROMs that still
                // allow a receiver-triggered launch; silently a no-op where
                // background-activity starts are blocked).
                runCatching {
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .setAction(MainActivity.ACTION_CONTINUE_INSTALL)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                // Path 2: the heads-up fallback — one tap opens the helper on
                // the installer step. Posted in both cases; the activity
                // cancels it the moment it surfaces.
                MainActivity.postNotification(
                    context,
                    "Rollback ready — tap to install oneCR v" +
                        prefs.getString(MainActivity.KEY_VERSION, "").orEmpty(),
                    "The uninstall finished. The saved APK is waiting.",
                    MainActivity.EXTRA_CONTINUE_INSTALL,
                    MainActivity.NOTIFY_ROLLBACK_READY,
                )
            }

            Intent.ACTION_PACKAGE_ADDED -> {
                val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                if (replacing) {
                    // v0.3.17: a silent courier replay. An UPDATE just landed
                    // over an install whose rollback data never made it back
                    // (the classic case: rolled back to a frozen release that
                    // cannot restore, then updated to a build that can). The
                    // push is idempotent on oneCR's side (its restore marker),
                    // so this is safe to fire on every replacing install
                    // while a courier copy exists. No notification — silence
                    // unless the data actually moves.
                    if (prefs.getBoolean(MainActivity.KEY_DATA_SAVED, false)) {
                        runCatching {
                            MainActivity.restoreIntentFor(context)?.let { context.startActivity(it) }
                        }
                    }
                    return
                }
                prefs.edit().putString(MainActivity.KEY_STAGE, MainActivity.STAGE_DONE).apply()
                // v0.3.21: a target OLDER than v0.3.17 has no restore code —
                // the push and the "tap to restore" notification would be
                // dead ends, and the "remove the helper" offer would delete
                // the courier copy a later update's restore still needs. For
                // those targets: one informative notification instead, and
                // the helper keeps the backup until the user removes it.
                val restores = versionAtLeast(
                    prefs.getString(MainActivity.KEY_VERSION, ""),
                    0, 3, 17,
                )
                if (!restores) {
                    MainActivity.postNotification(
                        context,
                        "Rollback complete — your data backup is kept",
                        "v" + prefs.getString(MainActivity.KEY_VERSION, "").orEmpty() +
                            " predates the restore system. The backup stays in Downloads " +
                            "and inside this helper — updating oneCR to v0.3.20 or newer " +
                            "restores it automatically.",
                        MainActivity.EXTRA_SELF_DELETE,
                        MainActivity.NOTIFY_CLEANUP,
                    )
                    return
                }
                // v0.3.17: the data courier's return trip — hand the saved
                // data backup back to the reinstalled oneCR. Path 1 starts
                // the app with the restore intent directly; Path 2 posts a
                // heads-up whose tap carries the same hand-off (a read grant
                // rides inside the PendingIntent). The restore replay in
                // oneCR is idempotent, so whichever path wins, nothing is
                // restored twice. The helper must stay alive while the
                // restore reads the archive — the self-cleanup is the
                // ACTIVITY's job with its 60 s grace, never the receiver's.
                runCatching { MainActivity.restoreIntentFor(context)?.let { context.startActivity(it) } }
                MainActivity.postRestoreNotification(context)
                MainActivity.postNotification(
                    context,
                    "Rollback complete — tap to remove the helper",
                    "oneCR is back on the older version. This helper has no home-screen " +
                        "icon; confirm the uninstall to remove it.",
                    MainActivity.EXTRA_SELF_DELETE,
                    MainActivity.NOTIFY_CLEANUP,
                )
            }
        }
    }

    /** Dotted-version compare mirroring the activity's [targetCanRestore]. */
    private fun versionAtLeast(version: String?, major: Int, minor: Int, patch: Int): Boolean {
        if (version.isNullOrBlank()) return false
        val parts = version.split('.').map { it.trim().toIntOrNull() ?: 0 }
        val a = intArrayOf(
            parts.getOrElse(0) { 0 },
            parts.getOrElse(1) { 0 },
            parts.getOrElse(2) { 0 },
        )
        val b = intArrayOf(major, minor, patch)
        for (i in 0 until 3) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return true
    }
}
