package dev.cardsigner.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/** The Play build has no camera and no scanner (see src/dev); never shown, it just goes back. */
@Composable
fun ScanScreen(onResult: (String) -> Unit, onClose: () -> Unit, error: String? = null) {
    LaunchedEffect(Unit) { onClose() }
}
