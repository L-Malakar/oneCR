package com.lmalakar.onecr.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.update.DownloadState
import com.lmalakar.onecr.update.UpdateInfo
import com.lmalakar.onecr.core.designsystem.component.MarkdownText
import com.lmalakar.onecr.core.designsystem.component.SectionHeader

/** Show the Read-more control above this many characters / lines. */
private const val COLLAPSE_CHARS = 480
private const val COLLAPSE_LINES = 14
/** Collapsed height of the "What's new" card in dp. */
private val COLLAPSED_NOTES_HEIGHT = 190.dp

/**
 * The v0.3.10 update page — a clean, modern take on the v0.3.3 flow. A hero
 * card announces the jump (current → new version chips over the brand
 * gradient), "What's new" renders the GitHub release notes as real markdown
 * (headings, lists, links — not the raw text wall of v0.3.3-v0.3.9) behind a
 * Read more / Show less control, and the install actions sit pinned at the
 * bottom where a thumb can reach them. The page also pads itself for the
 * system bars: edge-to-edge drawing had it starting under the status clock
 * and ending under the navigation buttons.
 *
 * The Update button requests the "Install unknown apps" grant when needed,
 * then streams the APK with live progress and hands it to the installer
 * automatically — flow unchanged since v0.3.3.
 */
@Composable
fun UpdateScreen(
    info: UpdateInfo,
    currentVersion: String,
    downloadState: DownloadState,
    canInstallApks: Boolean,
    logoRes: Int,
    onUpdate: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpenReleasePage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // System back cancels the page for this session, like the Cancel button.
    BackHandler(onBack = onCancel)

    val downloading = downloadState is DownloadState.Running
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

            // ---- Hero -------------------------------------------------------
            Surface(
                modifier = Modifier.fillMaxWidth(),
                // v0.3.11: 20 dp — the same radius as the dashboard and About
                // brand heroes; 24 dp made this card the odd one out.
                shape = RoundedCornerShape(20.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primaryContainer,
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
                        Image(
                            painter = painterResource(logoRes),
                            contentDescription = "oneCR logo",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(18.dp)),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = "Update available",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                VersionChip("v$currentVersion")
                                Icon(
                                    imageVector = Icons.Filled.RocketLaunch,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                VersionChip(
                                    text = "v${info.versionName}",
                                    highlighted = true,
                                )
                            }
                            if (info.publishedAt.isNotEmpty()) {
                                Text(
                                    text = "Released ${info.publishedAt.take(10)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // ---- What's new ---------------------------------------------------
            // v0.3.11: the shared eyebrow label — the only screen in the app
            // that still hand-rolled its section title.
            SectionHeader("What's new")
            NotesCard(info = info, onOpenReleasePage = onOpenReleasePage)

            // ---- Download state ------------------------------------------------
            when (val state = downloadState) {
                is DownloadState.Running -> DownloadProgressRow(state)
                is DownloadState.Done -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Downloaded — opening the installer…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                is DownloadState.Failed -> Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = "Download failed — ${state.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                        TextButton(onClick = onRetry) { Text("Try again") }
                    }
                }

                DownloadState.Idle -> Unit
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
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !downloading,
                    modifier = Modifier.weight(1f),
                ) { Text("Later") }
                Button(
                    onClick = onUpdate,
                    enabled = downloadState !is DownloadState.Running,
                    modifier = Modifier.weight(2f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = when (val state = downloadState) {
                            is DownloadState.Done -> "Install"
                            is DownloadState.Running ->
                                state.versionName?.let { "Downloading v$it…" } ?: "Downloading…"
                            else -> "Download & install"
                        },
                    )
                }
            }
            if (!canInstallApks && downloadState !is DownloadState.Done) {
                Text(
                    text = "You'll be asked to allow installs from oneCR once.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Version pill used in the hero's current → new row. */
@Composable
private fun VersionChip(text: String, highlighted: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
        },
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (highlighted) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/**
 * "What's new" card: the release body rendered as markdown. Long bodies
 * collapse to a fixed window with a fade-out edge and a Read more control
 * so a release never dumps a wall of text at once (v0.3.10).
 */
@Composable
private fun NotesCard(info: UpdateInfo, onOpenReleasePage: () -> Unit) {
    var expanded by rememberSaveable(info.versionName) { mutableStateOf(false) }
    val notes = info.releaseNotes.ifBlank { "" }
    val hasNotes = notes.isNotBlank()
    val needsCollapse = notes.length > COLLAPSE_CHARS || notes.count { it == '\n' } > COLLAPSE_LINES

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        // v0.3.11: 8 dp — the 4 dp interior was the only one below the app's
        // 8 dp floor; its children already carried the breathing room.
        Column(modifier = Modifier.padding(8.dp)) {
            when {
                hasNotes -> {
                    Box {
                        Box(
                            modifier = Modifier
                                .heightIn(max = if (expanded) Int.MAX_VALUE.dp else COLLAPSED_NOTES_HEIGHT)
                                .clipToBounds(),
                        ) {
                            MarkdownText(
                                markdown = notes,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        }
                        // Fade the tail into the card while collapsed.
                        if (!expanded && needsCollapse) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .align(Alignment.BottomCenter)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Transparent,
                                                MaterialTheme.colorScheme.surfaceVariant,
                                            ),
                                        ),
                                    ),
                            )
                        }
                    }
                    if (needsCollapse) {
                        TextButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.padding(horizontal = 4.dp),
                        ) {
                            Icon(
                                imageVector = if (expanded) {
                                    Icons.Filled.KeyboardArrowUp
                                } else {
                                    Icons.Filled.KeyboardArrowDown
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(if (expanded) "Show less" else "Read more")
                        }
                    }
                }

                else -> Text(
                    text = "Release notes live on the GitHub page.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }

            TextButton(
                onClick = onOpenReleasePage,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text("View on GitHub")
            }
        }
    }
}

@Composable
private fun DownloadProgressRow(state: DownloadState.Running) {
    val pct = state.totalBytes?.let { if (it > 0) state.bytes.toFloat() / it else null }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = when (val v = state.versionName) {
                        null -> if (pct != null) "Downloading… ${(pct * 100).toInt()}%" else "Downloading…"
                        else -> if (pct != null) "Downloading v$v… ${(pct * 100).toInt()}%" else "Downloading v$v…"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (state.totalBytes != null && state.totalBytes > 0) {
                        "${state.bytes / 1_000} kB / ${state.totalBytes / 1_000} kB"
                    } else {
                        "${state.bytes / 1_000} kB"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { pct ?: 0f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
