package com.lmalakar.onecr.rollbackhelper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * Helper 2.0's only screen — the four-step rollback checklist
 * (docs/ROLLBACK-PLAN.md, Way A).
 *
 * v0.3.22 proved the rule the hard way: step buttons that live INSIDE oneCR
 * die with oneCR's uninstall, and the user is stranded mid-rollback. This
 * screen is the answer — it lives in a second app that is still installed
 * when oneCR is gone, so guidance survives the whole dance.
 *
 * And v0.3.13–v0.3.21 proved the opposite rule: automation the user cannot
 * see is automation the user cannot trust (or recover). So this screen does
 * exactly nothing on its own. Four cards, one button per card, the user taps
 * them in order, and the state line under each card says what happened and
 * what should be on screen right now. The system's own package broadcasts
 * (StateReceiver) advance the checklist so the next button lights up — but
 * even that only ever moves a label; every action is a tap.
 *
 * No AndroidX, no Compose, no resources: the UI is built right here, and the
 * whole APK stays tiny enough to ride inside the main app's assets.
 */
class MainActivity : Activity() {

    // ---- palette (kept inline: no res folder in this module) ----
    private val ink = Color.parseColor("#1B1B1F")
    private val inkSoft = Color.parseColor("#5B5B66")
    private val ok = Color.parseColor("#1B7F3B")
    private val danger = Color.parseColor("#B3261E")
    private val dangerBg = Color.parseColor("#1AB3261E")
    private val cardBg = Color.parseColor("#0F000000")
    private val accent = Color.parseColor("#0B57D0")

    /** The scroll container rebuilt on every render. */
    private lateinit var root: LinearLayout

    /**
     * The container new views land in — the root column, or the card a
     * [card] block is currently building. Swapped in and out by [card] so
     * the small view builders (title/body/button/space) always attach to
     * the right parent.
     */
    private var currentContainer: LinearLayout? = null

    private fun container(): LinearLayout =
        currentContainer ?: root

    /** True while the hand-off copy is running — buttons stay off. */
    private var receiving = false

    private var handoffError: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleHandOff(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTask: a re-delivered hand-off (the user tapped "Continue in
        // the helper" again in oneCR) lands here.
        handleHandOff(intent)
    }

    override fun onResume() {
        super.onResume()
        // The stage may have advanced (StateReceiver) or the user may have
        // installed/uninstalled oneCR by hand — re-derive everything.
        render()
    }

    // ------------------------------------------------------------------
    // The hand-off (step 0): oneCR sends the two lifelines, we hold them
    // ------------------------------------------------------------------

    private fun handleHandOff(intent: Intent?) {
        val apkUri = intent?.getStringExtra(PlanStore.EXTRA_APK_URI) ?: run {
            render()
            return
        }
        val backupUri = intent.getStringExtra(PlanStore.EXTRA_BACKUP_URI)
        val target = intent.getStringExtra(PlanStore.EXTRA_TARGET_VERSION).orEmpty()
        val backupVersion = intent.getStringExtra(PlanStore.EXTRA_BACKUP_VERSION).orEmpty()
        val capable = intent.getBooleanExtra(PlanStore.EXTRA_TARGET_RESTORE_CAPABLE, true)

        receiving = true
        handoffError = null
        render()
        Thread {
            val result = runCatching {
                val apk = receiveFile(this, Uri.parse(apkUri), PlanStore.heldApk(this))
                val backup = if (backupUri != null) {
                    receiveFile(this, Uri.parse(backupUri), PlanStore.heldBackup(this))
                } else {
                    null
                }
                require(apk.length() > 0L) { "the APK arrived empty" }
                if (backup != null) require(backup.length() > 0L) { "the backup arrived empty" }
                backup
            }
            runOnUiThread {
                receiving = false
                result.fold(
                    onSuccess = {
                        PlanStore.writePlan(this, target, backupVersion, capable)
                        handoffError = null
                    },
                    onFailure = { e ->
                        handoffError = e.message ?: "the hand-off failed"
                    },
                )
                render()
            }
        }.start()
    }

    private fun receiveFile(context: Context, uri: Uri, target: File): File {
        target.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                input.copyTo(output, 64 * 1024)
            }
        } ?: error("cannot open the file oneCR sent")
        return target
    }

    // ------------------------------------------------------------------
    // The checklist
    // ------------------------------------------------------------------

    private fun oneCrInstalled(): Boolean =
        runCatching {
            packageManager.getPackageInfo(ONECR_PACKAGE, 0)
            true
        }.getOrDefault(false)

    private fun oneCrVersion(): String? = runCatching {
        packageManager.getPackageInfo(ONECR_PACKAGE, 0).versionName
    }.getOrNull()

    private fun render() {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.WHITE)
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        val pad = dp(16)
        root.setPadding(pad, dp(24), pad, pad)
        scroll.addView(root)
        setContentView(scroll)

        header()

        when {
            receiving -> receivingCard()
            !PlanStore.hasPlan(this) && handoffError == null -> idleCard()
            handoffError != null -> handoffErrorCard()
            else -> checklist()
        }
    }

    private fun header() {
        title("oneCR Rollback Helper", size = 22f, color = ink)
        body(
            "The guide that stays installed while oneCR is rolled back — " +
                "one button per step, and nothing runs without your tap.",
            color = inkSoft,
        )
        if (PlanStore.hasPlan(this)) {
            val target = targetVersion()
            body(
                "Rolling back to oneCR v$target. Your data backup and the v$target " +
                    "APK are held safe inside this app.",
                color = ink,
                bold = true,
            )
        }
        space(8)
    }

    /** No plan yet — explain the role, offer to open oneCR. */
    private fun idleCard() {
        card(cardBg) {
            body(
                "This app has no rollback to run right now.\n\n" +
                    "To roll oneCR back with a guide: open oneCR → Settings → " +
                    "Roll back → pick an older version → choose the Guided way. " +
                    "oneCR hands the rollback APK and your data backup over here " +
                    "first, and this checklist walks you through the rest — " +
                    "the uninstall, the install and the data load.",
                color = ink,
            )
            if (oneCrInstalled()) {
                space(8)
                button("Open oneCR", accent) {
                    runCatching {
                        packageManager.getLaunchIntentForPackage(ONECR_PACKAGE)
                            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            ?.let { startActivity(it) }
                    }
                }
            }
        }
    }

    /** The hand-off copy failed — say so and how to retry. */
    private fun handoffErrorCard() {
        card(dangerBg) {
            body("The hand-off failed: $handoffError", color = danger, bold = true)
            body(
                "Nothing was deleted. Go back to oneCR → Settings → Roll back and " +
                    "tap \u201CContinue in the helper\u201D again — oneCR will resend " +
                    "the APK and the data backup.",
                color = ink,
            )
        }
    }

    private fun receivingCard() {
        card(cardBg) {
            body(
                "Receiving the lifeline from oneCR — the rollback APK and your " +
                    "data backup are being copied into this app's own storage…",
                color = ink,
            )
        }
    }

    private fun checklist() {
        val stage = PlanStore.stage(this)
        val installed = oneCrInstalled()
        val current = oneCrVersion()
        val target = targetVersion()
        val capable = targetRestoreCapable()
        val pushed = PlanStore.wasPushed(this)

        lifelineCard()

        // ---- Step 1 · Uninstall oneCR ----
        val s1 = stage >= PlanStore.STAGE_INSTALL
        stepCard(
            number = 1,
            title = "Uninstall the installed oneCR",
            passed = s1,
            active = stage == PlanStore.STAGE_UNINSTALL && installed,
        ) {
            body(
                when {
                    s1 -> "Done — oneCR is uninstalled."
                    !installed ->
                        "oneCR is already uninstalled — continue with step 2."
                    else ->
                        "Everything you need is safe inside this helper " +
                            "(see the card above). This button opens Android's own " +
                            "uninstall dialog" +
                            (current?.let { " for oneCR v$it" } ?: "") +
                            " — confirm it there, and this checklist moves on."
                },
                color = if (s1) ok else inkSoft,
            )
            if (!s1 && installed) {
                space(6)
                button("Step 1 — Uninstall oneCR", danger) {
                    runCatching {
                        startActivity(
                            Intent(
                                Intent.ACTION_DELETE,
                                Uri.parse("package:$ONECR_PACKAGE"),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
        }

        // ---- Step 2 · Install the rollback version ----
        val s2 = installed && stage >= PlanStore.STAGE_PUSH
        stepCard(
            number = 2,
            title = "Install oneCR v$target",
            passed = s2,
            active = !installed && stage >= PlanStore.STAGE_INSTALL,
        ) {
            body(
                when {
                    s2 -> "Done — oneCR v$target is installed."
                    installed ->
                        "oneCR is still installed (v${current.orEmpty()}). Step 1 " +
                            "has to finish first — Android refuses an older version " +
                            "over a newer one."
                    else ->
                        "This button opens Android's installer with the oneCR " +
                            "v$target APK held inside this helper. If Android asks, " +
                            "allow installs from oneCR Rollback Helper — the screen " +
                            "for that opens automatically. Tap Install there."
                },
                color = if (s2) ok else inkSoft,
            )
            if (!installed) {
                space(6)
                button("Step 2 — Install oneCR v$target", accent) {
                    installHeldApk()
                }
            }
        }

        // ---- Step 3 · Load the data back ----
        val backupHeld = PlanStore.heldBackup(this).let {
            it.exists() && it.length() > 0L
        }
        stepCard(
            number = 3,
            title = "Load your data back into oneCR",
            passed = pushed && backupHeld,
            active = installed && stage >= PlanStore.STAGE_PUSH,
        ) {
            when {
                !backupHeld ->
                    body(
                        "No data backup was held — the rollback ran without one at " +
                            "your request, so there is nothing to load back. The freshly " +
                            "installed oneCR starts empty; skip to step 4.",
                        color = danger,
                    )

                !capable ->
                    body(
                        "v$target predates the restore system — THAT version cannot " +
                            "load data back, and no app can write another app's " +
                            "private storage. Your backup stays safe: here inside " +
                            "this helper, and in Downloads. Install any oneCR " +
                            "v0.3.17 or newer later and it loads from there.",
                        color = danger,
                    )

                pushed ->
                    body(
                        "The backup was handed to oneCR. v0.3.17–v0.3.21 restore it " +
                            "automatically and restart; v0.3.23+ show a " +
                            "\u201CYour data arrived\u201D screen — one tap there finishes " +
                            "the job. If the data did not land, send it again — a " +
                            "restore already done never runs twice.",
                        color = ok,
                    )

                installed ->
                    body(
                        "This hands the data backup to oneCR v$target. " +
                            "v0.3.17–v0.3.21 restore it automatically and restart; " +
                            "v0.3.22 opens its own Finish-rollback screen; v0.3.23+ " +
                            "show a \u201CYour data arrived — Load my data\u201D screen " +
                            "(one tap).",
                        color = inkSoft,
                    )

                else ->
                    body(
                        "Step 2 has to finish first — the data can only load into an " +
                            "installed oneCR.",
                        color = inkSoft,
                    )
            }
            if (backupHeld && capable && installed) {
                space(6)
                button(
                    if (pushed) "Send the data again" else "Step 3 — Load my data into oneCR",
                    accent,
                ) {
                    pushBackup()
                }
            }
        }

        // ---- Step 4 · Clean up (always optional) ----
        stepCard(
            number = 4,
            title = "Clean up",
            passed = false,
            active = pushed,
        ) {
            body(
                "The rollback is complete — your data lives inside oneCR again. " +
                    "The copies held here can go; and this helper sits idle until " +
                    "the next rollback, so removing it is your call (oneCR offers " +
                    "to reinstall it whenever a guided rollback needs it).",
                color = inkSoft,
            )
            space(6)
            button("Delete the held files", ink) {
                PlanStore.clear(this@MainActivity)
                render()
            }
            space(4)
            button("Uninstall this helper", danger) {
                runCatching {
                    startActivity(
                        Intent(
                            Intent.ACTION_DELETE,
                            Uri.parse("package:$packageName"),
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }

    /** What the helper holds — the reason the whole way is reliable. */
    private fun lifelineCard() {
        val apk = PlanStore.heldApk(this)
        val backup = PlanStore.heldBackup(this)
        card(cardBg) {
            body("Held safely inside this helper", color = ink, bold = true)
            body(
                "oneCR v${targetVersion()} APK — ${describe(apk)}\n" +
                    "Data backup from v${backupVersion()} — ${describe(backup)}\n\n" +
                    "This app's storage survives oneCR's uninstall on every " +
                    "Android version — that is why the backup is here and not " +
                    "only in Downloads.",
                color = inkSoft,
            )
        }
    }

    // ------------------------------------------------------------------
    // Step actions
    // ------------------------------------------------------------------

    private fun installHeldApk() {
        val apk = PlanStore.heldApk(this)
        if (!apk.exists() || apk.length() == 0L) return
        runCatching {
            val uri = HeldFilesProvider.uriFor(this, apk)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
        // The PACKAGE_ADDED broadcast (StateReceiver) advances the checklist
        // once the install lands; onResume re-renders meanwhile.
    }

    private fun pushBackup() {
        val backup = PlanStore.heldBackup(this)
        if (!backup.exists() || backup.length() == 0L) return
        runCatching {
            val launch = packageManager.getLaunchIntentForPackage(ONECR_PACKAGE)
                ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launch.putExtra(
                PlanStore.EXTRA_RESTORE_URI,
                HeldFilesProvider.uriFor(this, backup).toString(),
            )
            launch.putExtra(PlanStore.EXTRA_RESTORE_VERSION, backupVersion())
            // The read grant rides on the intent — oneCR can open exactly
            // this one backup zip, nothing else the helper holds.
            launch.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(launch)
            PlanStore.markPushed(this)
            PlanStore.advanceTo(this, PlanStore.STAGE_PUSH)
            render()
        }
    }

    // ------------------------------------------------------------------
    // Small view builders — the whole UI in code (no res folder)
    // ------------------------------------------------------------------

    private fun targetVersion(): String =
        getSharedPreferences(PlanStore.PREFS, Context.MODE_PRIVATE)
            .getString(PlanStore.KEY_TARGET_VERSION, "").orEmpty()

    private fun backupVersion(): String =
        getSharedPreferences(PlanStore.PREFS, Context.MODE_PRIVATE)
            .getString(PlanStore.KEY_BACKUP_VERSION, "").orEmpty()

    private fun targetRestoreCapable(): Boolean =
        getSharedPreferences(PlanStore.PREFS, Context.MODE_PRIVATE)
            .getBoolean(PlanStore.KEY_TARGET_RESTORE_CAPABLE, true)

    private fun describe(file: File): String = if (file.exists() && file.length() > 0) {
        String.format(Locale.US, "%.1f MB", file.length() / 1024.0 / 1024.0)
    } else {
        "not received yet"
    }

    private fun stepCard(
        number: Int,
        title: String,
        passed: Boolean,
        active: Boolean,
        body: LinearLayout.() -> Unit,
    ) {
        val bg = when {
            passed -> cardBg
            active -> Color.parseColor("#140B57D0")
            else -> cardBg
        }
        card(bg) {
            title(
                "$number \u00B7 $title" + if (passed) "  \u2014 done" else "",
                size = 15f,
                color = if (passed) ok else ink,
            )
            this.body()
        }
    }

    private fun card(color: Int, body: LinearLayout.() -> Unit) {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val pad = dp(14)
        card.setPadding(pad, pad, pad, pad)
        val drawable = GradientDrawable()
        drawable.cornerRadius = dp(12).toFloat()
        drawable.setColor(color)
        card.background = drawable
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        params.bottomMargin = dp(10)
        card.layoutParams = params
        val previous = currentContainer
        currentContainer = card
        card.body()
        currentContainer = previous
        (previous ?: root).addView(card)
    }

    private fun title(text: String, size: Float, color: Int) {
        val view = TextView(this)
        view.text = text
        view.textSize = size
        view.setTextColor(color)
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        view.layoutParams = wrapParams()
        container().addView(view)
    }

    private fun body(text: String, color: Int, bold: Boolean = false) {
        val view = TextView(this)
        view.text = text
        view.textSize = 13.5f
        view.setTextColor(color)
        view.typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        view.layoutParams = wrapParams()
        container().addView(view)
    }

    private fun button(text: String, color: Int, onClick: () -> Unit) {
        val view = Button(this)
        view.text = text
        view.isAllCaps = false
        view.textSize = 13.5f
        view.setTextColor(Color.WHITE)
        view.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val drawable = GradientDrawable()
        drawable.cornerRadius = dp(10).toFloat()
        drawable.setColor(color)
        view.background = drawable
        view.setPadding(dp(12), dp(8), dp(12), dp(8))
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        view.layoutParams = params
        view.setOnClickListener { onClick() }
        container().addView(view)
    }

    private fun space(heightDp: Int) {
        val view = View(this)
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(heightDp),
        )
        container().addView(view)
    }

    private fun wrapParams(): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        params.bottomMargin = dp(6)
        return params
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()
}
