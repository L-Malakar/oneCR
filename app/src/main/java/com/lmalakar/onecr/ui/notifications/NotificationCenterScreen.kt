package com.lmalakar.onecr.ui.notifications

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack

import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.core.designsystem.component.EmptyState
import com.lmalakar.onecr.core.designsystem.component.IconTile
import com.lmalakar.onecr.core.designsystem.component.KindChip
import com.lmalakar.onecr.core.designsystem.component.SectionHeader
import com.lmalakar.onecr.notify.NotificationItem
import com.lmalakar.onecr.notify.NotificationModel
import com.lmalakar.onecr.notify.NotificationSeverity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v0.3.16: the notification center's category tabs. The user asked for the
 * feed to be SEPARATED into groups, each with its own tab — these are the
 * four categories:
 *
 *  - [ALL] — everything, exactly the pre-0.3.16 feed;
 *  - [ACTION] — items that need the user (permissions, bridge, detection);
 *  - [ERRORS] — everything that went wrong;
 *  - [ACTIVITY] — the detection/service event stream.
 *
 * The selected tab and the list's scroll position are owned by the caller
 * (hoisted above the overlay), so closing and reopening the center — and
 * switching tabs — behaves like any modern app: tabs keep their place.
 */
enum class NotifTab(val label: String) {
    ALL("All"),
    ACTION("Action needed"),
    ERRORS("Errors"),
    ACTIVITY("Activity"),
}

/**
 * The v0.2.2 notification center — one place for everything the app needs
 * (permissions, bridge, detection), every error, and the recent activity log.
 * Opened from the bell icon in the top bar.
 *
 * v0.2.4: the hand-rolled header row became a real Material 3 top app bar.
 * The old row drew its title in the ambient content color, which defaults to
 * plain black outside a Surface — i.e. the title stayed black on the navy
 * background in dark mode. The top app bar paints with the scheme's surface
 * and onSurface colors, so the title, back arrow and status line follow the
 * theme in both modes, and the panel finally has a proper top bar with a
 * divider under it (no bottom bar, as before).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationCenterScreen(
    model: NotificationModel,
    // v0.3.16: tab + scroll state are hoisted by the caller (OneCRApp) so
    // they survive the overlay closing and the app switching tabs.
    listState: LazyListState,
    selectedTab: NotifTab,
    onSelectTab: (NotifTab) -> Unit,
    onRefreshPermissions: () -> Unit,
    onStartDetection: () -> Unit,
    onBridgeAction: () -> Unit,
    onMarkAllSeen: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // System back closes the center instead of leaving the app (v0.2.3).
    BackHandler { onBack() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onRefreshPermissions() }

    // v0.3.17 (the user's scroll-memory fix): switching category tabs starts
    // that category at the top — but REOPENING the center on the same tab
    // must NOT. The v0.3.16 code ran this effect on every fresh composition
    // (the overlay leaves composition when closed), so the hoisted list
    // state survived but was immediately scrolled back to 0 on reopen — the
    // exact "it goes to top after switching pages" bug. Remembering the tab
    // this effect last scrolled makes reopen a no-op and tab switches keep
    // the fresh-category behavior.
    var lastAutoScrolledTab by rememberSaveable { mutableStateOf<NotifTab?>(null) }
    LaunchedEffect(selectedTab) {
        if (lastAutoScrolledTab == selectedTab) return@LaunchedEffect
        lastAutoScrolledTab = selectedTab
        listState.scrollToItem(0)
    }

    fun perform(item: NotificationItem) {
        when (item.id) {
            "detection.off" -> onStartDetection()
            "perm.phone" -> permissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
            "perm.call_log" -> permissionLauncher.launch(Manifest.permission.READ_CALL_LOG)
            "perm.notifications" ->
                if (Build.VERSION.SDK_INT >= 33) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            "perm.listener" -> runCatching {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            "perm.battery" -> runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            }
            "bridge.state" -> onBridgeAction()
        }
        onRefreshPermissions()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // v0.3.10: slides over the shell edge to edge — the list ended
            // under the system navigation buttons and the footer was cut off.
            .navigationBarsPadding(),
    ) {
        // ---- Top bar (v0.2.4): themed title + back + "Mark read" ------------
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column {
                        Text("Notifications", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            text = when {
                                model.needs.isNotEmpty() && model.errors.isNotEmpty() ->
                                    "${model.needs.size} need attention · ${model.errors.size} error(s)"
                                model.needs.isNotEmpty() -> "${model.needs.size} thing(s) need attention"
                                model.errors.isNotEmpty() -> "${model.errors.size} error(s)"
                                else -> "All clear"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                TextButton(onClick = onMarkAllSeen, enabled = model.badgeCount > 0) {
                    Text("Mark read")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // ---- v0.3.16: the category tabs ---------------------------------
        // One row of chips under the top bar; every category shows its own
        // count so the user can see where things live before switching. The
        // row scrolls horizontally when four labels plus counts do not fit
        // a narrow screen — nothing is ever clipped.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NotifTab.entries.forEach { tab ->
                val count = when (tab) {
                    NotifTab.ALL -> model.items.size
                    NotifTab.ACTION -> model.needs.size
                    NotifTab.ERRORS -> model.errors.size
                    NotifTab.ACTIVITY -> model.logs.size
                }
                FilterChip(
                    selected = selectedTab == tab,
                    onClick = { onSelectTab(tab) },
                    label = { Text(text = "${tab.label} · $count", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        // v0.3.16: the tab slices the feed; every category keeps the same
        // card language, just without the noise from the others.
        val tabEmpty = when (selectedTab) {
            NotifTab.ALL -> model.isEmpty
            NotifTab.ACTION -> model.needs.isEmpty()
            NotifTab.ERRORS -> model.errors.isEmpty()
            NotifTab.ACTIVITY -> model.logs.isEmpty()
        }
        if (tabEmpty) {
            EmptyState(
                icon = Icons.Filled.Notifications,
                title = when (selectedTab) {
                    NotifTab.ACTION -> "Nothing needs you"
                    NotifTab.ERRORS -> "No errors"
                    NotifTab.ACTIVITY -> "No recent activity"
                    NotifTab.ALL -> "Nothing to show"
                },
                description = when (selectedTab) {
                    NotifTab.ACTION ->
                        "Permissions, the bridge and detection state land here when " +
                            "something needs a decision."
                    NotifTab.ERRORS ->
                        "When a capture or detection step fails, the reason shows up here."
                    NotifTab.ACTIVITY ->
                        "Calls, service events and bridge changes stream through here."
                    NotifTab.ALL ->
                        "When oneCR needs something — a permission, a restart, " +
                            "or when an error happens — it shows up here."
                },
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val showNeeds = selectedTab == NotifTab.ALL || selectedTab == NotifTab.ACTION
                val showErrors = selectedTab == NotifTab.ALL || selectedTab == NotifTab.ERRORS
                val showLogs = selectedTab == NotifTab.ALL || selectedTab == NotifTab.ACTIVITY
                if (showNeeds && model.needs.isNotEmpty()) {
                    if (selectedTab == NotifTab.ALL) {
                        item(key = "header-needs") { SectionHeader("Needs attention") }
                    }
                    model.needs.forEach { item ->
                        item(key = item.id) {
                            ActionCard(item = item, onAction = { perform(item) })
                        }
                    }
                }
                if (showErrors && model.errors.isNotEmpty()) {
                    if (selectedTab == NotifTab.ALL) {
                        item(key = "header-errors") { SectionHeader("Errors") }
                    }
                    model.errors.forEach { entry ->
                        item(key = entry.id) {
                            ActionCard(item = entry, onAction = null)
                        }
                    }
                }
                if (showLogs && model.logs.isNotEmpty()) {
                    if (selectedTab == NotifTab.ALL) {
                        item(key = "header-logs") { SectionHeader("Recent activity") }
                    }
                    model.logs.forEach { entry ->
                        item(key = entry.id) {
                            LogRow(entry)
                        }
                    }
                }
                item(key = "footer") {
                    Text(
                        "Everything here is generated on this device. The full event log " +
                            "lives in Settings → Event log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Cards
// ---------------------------------------------------------------------

@Composable
private fun ActionCard(item: NotificationItem, onAction: (() -> Unit)?) {
    val isError = item.severity == NotificationSeverity.ERROR
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // v0.3.11: the shared IconTile — the private 38 dp clone is gone.
            IconTile(
                iconFor(item),
                containerColor = if (isError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                iconColor = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = item.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (item.actionLabel != null && onAction != null) {
                    Button(
                        onClick = onAction,
                        modifier = Modifier.padding(top = 2.dp),
                    ) { Text(item.actionLabel) }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: NotificationItem) {
    val now = System.currentTimeMillis()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        KindChip(entry.kind ?: "log")
        Column {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = relativeTime(entry.timestampMillis, now),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// v0.3.11: the kind badge is the shared KindChip from core/designsystem —
// same pill, same mapping, one definition for dashboard, event log and here.

// ---------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------

private fun iconFor(item: NotificationItem): ImageVector = when {
    item.severity == NotificationSeverity.ERROR -> Icons.Filled.Warning
    item.id == "detection.off" -> Icons.Filled.PlayArrow
    item.id == "perm.phone" || item.id == "perm.call_log" -> Icons.Filled.Phone
    item.id == "perm.notifications" || item.id == "perm.listener" -> Icons.Filled.Notifications
    item.id == "perm.battery" -> Icons.Filled.Settings
    item.id == "bridge.state" -> Icons.Filled.Lock
    else -> Icons.Filled.Warning
}

private fun relativeTime(timestampMillis: Long, now: Long): String {
    if (timestampMillis <= 0) return ""
    val delta = now - timestampMillis
    return when {
        delta < 60_000 -> "just now"
        delta < 3_600_000 -> "${delta / 60_000} min ago"
        delta < 86_400_000 ->
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMillis))
        else ->
            SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestampMillis))
    }
}
