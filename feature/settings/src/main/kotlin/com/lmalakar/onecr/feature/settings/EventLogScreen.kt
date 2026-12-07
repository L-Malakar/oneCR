package com.lmalakar.onecr.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.lmalakar.onecr.core.designsystem.component.EmptyState
import com.lmalakar.onecr.core.designsystem.component.KindChip
import com.lmalakar.onecr.data.files.EventLogEntry
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The M2 debug Event Log: every detection/privilege/service event, newest last,
 * straight from filesDir/logs/events.jsonl. Purely local.
 *
 * v0.3.16: two changes the user asked for —
 *
 *  - **Clear asks first.** The clear button no longer wipes on touch: a red
 *    confirmation dialog restates what is being deleted, and the log only
 *    goes when the destructive "Clear" is confirmed there.
 *  - **The list keeps its place.** The LazyListState is owned by the caller
 *    (hoisted above the settings page switch), so scrolling the log, opening
 *    a system dialog or leaving and coming back never snaps it to the top.
 */
@Composable
fun EventLogScreen(
    events: StateFlow<List<EventLogEntry>>,
    listState: LazyListState,
    onClear: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries by events.collectAsState()
    val timeFormat = rememberFormat()
    // v0.3.16: the clear confirmation.
    var confirmClear by remember { mutableStateOf(false) }

    // System back returns to the settings root (v0.2.3).
    BackHandler { onBack() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // v0.3.11: the sub-page header matches the About/notification-center
        // language — bold titleLarge title, support line, divider under it —
        // instead of the quieter headlineSmall row only this screen used.
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Event log",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${entries.size} entries · stored only on this phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.size(8.dp))
            Text("Clear log")
        }

        // v0.3.16: the clear confirmation — red, plain-spoken, one step.
        if (confirmClear) {
            AlertDialog(
                onDismissRequest = { confirmClear = false },
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                title = { Text("Clear the event log?") },
                text = {
                    Text(
                        "This deletes all ${entries.size} entries from this phone — " +
                            "detection events, bridge events and errors. It cannot be undone.",
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmClear = false
                            onClear()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) { Text("Clear log") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmClear = false }) { Text("Keep the log") }
                },
            )
        }

        if (entries.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.ReceiptLong,
                title = "No events yet",
                description = "Start detection from the Dashboard, then make a call — " +
                    "every detected event lands here with a timestamp.",
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(entries.asReversed()) { entry ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                KindChip(entry.kind)
                                Text(
                                    timeFormat.format(Date(entry.timestampMillis)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                entry.message,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

// v0.3.11: the kind badge lives in core/designsystem (KindChip) — shared
// with the dashboard's activity feed and the notification center.

@Composable
private fun rememberFormat(): SimpleDateFormat =
    remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()) }
