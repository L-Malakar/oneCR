package com.lmalakar.onecr.rollbackhelper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
 *    back — the rollback landed. A notification offers the self-cleanup so
 *    the icon-less helper never lingers without asking.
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
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                prefs.edit().putString(MainActivity.KEY_STAGE, MainActivity.STAGE_DONE).apply()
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
}
