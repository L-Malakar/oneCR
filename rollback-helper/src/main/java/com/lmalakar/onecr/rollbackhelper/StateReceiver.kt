package com.lmalakar.onecr.rollbackhelper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * v2.0: live checklist state, nothing more.
 *
 * The v1.x DanceReceiver was the automation heart — it fired installers,
 * pushed backups, posted heads-up fallbacks and self-deleted, and its races
 * are exactly the "App not found" class of failure the user reported since
 * v0.3.17. This receiver does ONE thing on each protected system broadcast:
 *
 *  - oneCR FULLY REMOVED → stage 2 (the checklist's next button is
 *    "Install oneCR v<x>");
 *  - oneCR ADDED back (only while a rollback is mid-flight, stage 2) →
 *    stage 3 ("Load your data back").
 *
 * …and brings the checklist forward so the user SEES the next step. No
 * installers, no pushes, no notifications, no deletions — the user taps,
 * the helper enables (docs/ROLLBACK-PLAN.md §4, Way A).
 */
class StateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val data = intent.data?.schemeSpecificPart ?: return
        val prefs = context.getSharedPreferences(PlanStore.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(PlanStore.KEY_PLAN_SET, false)) return

        when (intent.action) {
            Intent.ACTION_PACKAGE_FULLY_REMOVED -> {
                if (data == ONECR_PACKAGE) {
                    prefs.edit()
                        .putInt(PlanStore.KEY_STAGE, PlanStore.STAGE_INSTALL)
                        .apply()
                    bringChecklistForward(context)
                }
            }

            Intent.ACTION_PACKAGE_ADDED -> {
                // A replace (update/rollback-forward) also broadcasts ADDED
                // — only advance when the checklist is genuinely waiting for
                // the rollback install (stage 2).
                if (data == ONECR_PACKAGE &&
                    prefs.getInt(PlanStore.KEY_STAGE, PlanStore.STAGE_UNINSTALL) == PlanStore.STAGE_INSTALL
                ) {
                    prefs.edit()
                        .putInt(PlanStore.KEY_STAGE, PlanStore.STAGE_PUSH)
                        .apply()
                    bringChecklistForward(context)
                }
            }
        }
    }

    private fun bringChecklistForward(context: Context) {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

/** The package the whole checklist orbits. */
const val ONECR_PACKAGE = "com.lmalakar.onecr"
