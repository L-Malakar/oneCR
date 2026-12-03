package com.lmalakar.onecr.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.lmalakar.onecr.core.designsystem.component.EmptyState

/**
 * M1 placeholder for the recordings library (implemented in M4 on top of the
 * Room schema, Media3 player and FTS search). Call capture itself is live
 * since M3 — the copy below says so instead of promising it.
 */
@Composable
fun LibraryScreen(modifier: Modifier = Modifier) {
    // Paint the scheme background so the screen follows dark mode end-to-end.
    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        EmptyState(
            icon = Icons.Filled.PlayArrow,
            title = "No recordings yet",
            description = "Captured calls are already being saved on this device — " +
                "browsing, search and export land here with the library (M4).",
            modifier = Modifier.fillMaxSize(),
        )
    }
}
