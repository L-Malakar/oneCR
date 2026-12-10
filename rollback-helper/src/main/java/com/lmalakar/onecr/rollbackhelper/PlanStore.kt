package com.lmalakar.onecr.rollbackhelper

import android.content.Context
import java.io.File

/**
 * The persisted rollback plan (v2.0): what the helper holds, for which
 * target, and how far the user has walked the checklist.
 *
 * Everything lives in one small SharedPreferences blob — deliberately
 * dumb storage. The stage only ever moves FORWARD (the receiver and the
 * buttons both use [advanceTo], never set-back), and the UI derives what
 * to render from stage + the live install state of oneCR on every resume.
 */
object PlanStore {
    const val PREFS = "rollback_plan"

    const val KEY_PLAN_SET = "plan_set"
    const val KEY_TARGET_VERSION = "target_version"
    const val KEY_BACKUP_VERSION = "backup_version"
    const val KEY_STAGE = "stage"
    const val KEY_PUSHED = "pushed"
    const val KEY_TARGET_RESTORE_CAPABLE = "target_restore_capable"

    /** Step 1 is live: waiting for the uninstall of the current oneCR. */
    const val STAGE_UNINSTALL = 1

    /** Step 2 is live: oneCR is gone, waiting for the rollback install. */
    const val STAGE_INSTALL = 2

    /** Step 3 is live: the old version is in, waiting for the data push. */
    const val STAGE_PUSH = 3

    /** Rollback finished — only the optional cleanup is left. */
    const val STAGE_DONE = 4

    // ---- the hand-off extras oneCR delivers (contract: RollbackPlan.md §4) ----

    /** Content URI (oneCR's FileProvider) of the rollback APK to hold. */
    const val EXTRA_APK_URI = "com.lmalakar.onecr.rollbackhelper.extra.APK_URI"

    /** Content URI (oneCR's FileProvider) of the data backup zip to hold. */
    const val EXTRA_BACKUP_URI = "com.lmalakar.onecr.rollbackhelper.extra.BACKUP_URI"

    /** Version name of the rollback target (e.g. "0.3.21"). */
    const val EXTRA_TARGET_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.TARGET_VERSION"

    /** Version name the data backup was taken from (e.g. "0.3.23"). */
    const val EXTRA_BACKUP_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.BACKUP_VERSION"

    /** True when the target can load a backup back in (>= 0.3.17). */
    const val EXTRA_TARGET_RESTORE_CAPABLE =
        "com.lmalakar.onecr.rollbackhelper.extra.TARGET_RESTORE_CAPABLE"

    // ---- the push extras oneCR understands (v0.3.17–v0.3.21 protocol) ----

    /** Content URI (the helper's provider) of the backup zip to restore. */
    const val EXTRA_RESTORE_URI = "com.lmalakar.onecr.rollbackhelper.extra.RESTORE_URI"

    /** Version name the backup zip was taken from. */
    const val EXTRA_RESTORE_VERSION = "com.lmalakar.onecr.rollbackhelper.extra.RESTORE_VERSION"

    // ---- the held files ----

    const val HELD_APK_NAME = "oneCR-rollback.apk"
    const val HELD_BACKUP_NAME = "oneCR-data-backup.zip"

    fun heldApk(context: Context): File = File(context.filesDir, HELD_APK_NAME)
    fun heldBackup(context: Context): File = File(context.filesDir, HELD_BACKUP_NAME)

    fun hasPlan(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PLAN_SET, false)

    fun stage(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_STAGE, STAGE_UNINSTALL)

    fun advanceTo(context: Context, stage: Int) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = prefs.getInt(KEY_STAGE, STAGE_UNINSTALL)
        if (stage > current) {
            prefs.edit().putInt(KEY_STAGE, stage).apply()
        }
    }

    /** A fresh hand-off replaces any older plan wholesale. */
    fun writePlan(
        context: Context,
        targetVersion: String,
        backupVersion: String,
        targetRestoreCapable: Boolean,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAN_SET, true)
            .putString(KEY_TARGET_VERSION, targetVersion)
            .putString(KEY_BACKUP_VERSION, backupVersion)
            .putBoolean(KEY_TARGET_RESTORE_CAPABLE, targetRestoreCapable)
            .putInt(KEY_STAGE, STAGE_UNINSTALL)
            .putBoolean(KEY_PUSHED, false)
            .apply()
    }

    fun markPushed(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PUSHED, true).apply()
    }

    fun wasPushed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PUSHED, false)

    /** Step 4's cleanup: forget the plan, delete the held files. */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().clear().apply()
        heldApk(context).delete()
        heldBackup(context).delete()
    }
}
