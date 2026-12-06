package com.lmalakar.onecr.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

import com.lmalakar.onecr.core.designsystem.component.rememberCredentialGate

/**
 * v0.3.14: the forced page for a DISCONTINUED version. When Later (or the
 * launch check) finds that the installed version is no longer published on
 * GitHub — pulled by the developer, usually for a real reason — skipping is
 * off the table. This page offers exactly two exits:
 *
 *  - **Delete oneCR** — the full uninstaller treatment: three gates of
 *    warnings (what is deleted, the point of no return, the final ask),
 *    the phone's own identity check (v0.3.15), then Android's uninstall
 *    dialog does the deletion, app and data.
 *  - **Update oneCR** — the update page in forced mode: the newest release
 *    plus an **Other versions** button into the rollback catalog, so ANY
 *    still-published release, newest or old, can be installed.
 *
 * There is deliberately no Later here — that is the whole point. The only
 * other control is a small "Check again" that re-runs the probe; a false
 * positive (a GitHub hiccup misread as a pulled release) heals itself
 * without weakening the lock for a genuinely discontinued build. System
 * back is swallowed on purpose.
 *
 * v0.3.15: the action stack reads top-down by recommendation — the primary
 * **Update** button full-width on top, the destructive **Delete** button
 * (outlined in the error color, full-width) beneath it — replacing the old
 * cramped 1:2 side-by-side row where Delete looked like an equal partner.
 */
@Composable
fun DiscontinuedScreen(
    currentVersion: String,
    onUninstall: () -> Unit,
    onUpdate: () -> Unit,
    onRecheck: () -> Unit,
    modifier: Modifier = Modifier,
    /** v0.3.14: the re-check probe is running — its button shows a spinner. */
    recheckInFlight: Boolean = false,
) {
    // Forced page: back has nowhere to go. Swallowing the press keeps the
    // two choices honest instead of animating a drawer that cannot open.
    BackHandler(enabled = true) { }

    // The uninstaller's three gates — the same staging the Settings Danger
    // zone uses, so the wording and the rhythm stay identical app-wide.
    var uninstallStep by rememberSaveable { mutableStateOf(0) }

    // v0.3.15: the device-credential gate — Delete's final ask runs the
    // phone's own verification before Android's uninstall dialog opens.
    val credentialGate = rememberCredentialGate()

    val scroll = rememberScrollState()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // ---- The error hero ------------------------------------------------
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.errorContainer,
                                    MaterialTheme.colorScheme.surfaceVariant,
                                ),
                            ),
                        )
                        .padding(20.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(48.dp),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = "v$currentVersion is discontinued",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "This version was removed from the oneCR releases " +
                                    "on GitHub — it was pulled for a reason (a serious bug " +
                                    "or a security problem). It can no longer be skipped.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // ---- What the two choices mean ------------------------------------
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Your options",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RocketLaunch,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Update — install the newest release, or any other " +
                                "version still published on GitHub. Recommended.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteForever,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Delete — remove oneCR with all of its data, exactly " +
                                "like an app uninstaller.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }

        // ---- Pinned actions --------------------------------------------------
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // v0.3.15: top-down by recommendation — Update first and primary,
            // Delete second and outlined in the error color. Both full-width:
            // the 1:2 weight row made the dangerous tap land beside the
            // recommended one with no visual distance between them.
            Button(
                onClick = onUpdate,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Filled.RocketLaunch,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text("Update oneCR")
            }
            OutlinedButton(
                onClick = { uninstallStep = 1 },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteForever,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text("Delete oneCR")
            }
            // The escape hatch: one probe rerun. A real discontinued version
            // answers the same way twice; a misread list heals here.
            TextButton(
                onClick = onRecheck,
                enabled = !recheckInFlight,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                if (recheckInFlight) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                } else {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                }
                Text("I think this is a mistake — check GitHub again")
            }
        }
    }

    // ---- The uninstaller's three gates (mirrors Settings → Danger zone) ----
    when (uninstallStep) {
        1 -> AlertDialog(
            onDismissRequest = { uninstallStep = 0 },
            icon = { Icon(imageVector = Icons.Filled.DeleteForever, contentDescription = null) },
            title = { Text("Uninstall oneCR?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This removes oneCR completely, the way an app uninstaller does:")
                    Text(
                        "\u2022 The app itself\n" +
                            "\u2022 Every recording — they live in oneCR's private storage\n" +
                            "\u2022 Settings, the event log, downloaded models and update files",
                    )
                    Text(
                        "Recordings you already exported elsewhere and APKs in your " +
                            "Downloads folder survive.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { Button(onClick = { uninstallStep = 2 }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { uninstallStep = 0 }) { Text("Cancel") } },
        )

        2 -> AlertDialog(
            onDismissRequest = { uninstallStep = 0 },
            icon = {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Are you absolutely sure?") },
            text = {
                Text(
                    "This is the last reminder before the point of no return. Uninstalling " +
                        "permanently deletes every recording, every setting and the whole " +
                        "event log. Nothing is backed up anywhere — once oneCR is gone, " +
                        "none of it can be recovered.",
                )
            },
            confirmButton = {
                Button(onClick = { uninstallStep = 3 }) { Text("Yes, I understand") }
            },
            dismissButton = {
                TextButton(onClick = { uninstallStep = 0 }) { Text("Keep oneCR") }
            },
        )

        3 -> AlertDialog(
            onDismissRequest = { uninstallStep = 0 },
            icon = {
                Icon(
                    imageVector = Icons.Filled.DeleteForever,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Final confirmation") },
            text = {
                // v0.3.15: names the verification step so the system sheet
                // that follows is never a surprise.
                Text(
                    "Tap \"Uninstall now\" and your phone asks you to verify it's you " +
                        "(fingerprint, face, PIN or pattern). After that Android's own " +
                        "uninstall dialog appears — confirm it there, and oneCR plus all " +
                        "of its data is deleted. If you would rather keep using the app, " +
                        "Update is the way back to a supported version.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        uninstallStep = 0
                        val gate = credentialGate
                        if (gate == null) {
                            onUninstall()
                        } else {
                            gate.authenticate(
                                title = "Verify it's you",
                                subtitle = "Confirm with your fingerprint, face, PIN or pattern",
                                onSuccess = onUninstall,
                                onUnavailable = onUninstall,
                                onCancelled = {},
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Uninstall now") }
            },
            dismissButton = {
                TextButton(onClick = { uninstallStep = 0 }) { Text("Cancel") }
            },
        )
    }
}
