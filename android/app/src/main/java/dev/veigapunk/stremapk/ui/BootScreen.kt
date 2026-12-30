package dev.veigapunk.stremapk.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

enum class BootState { Starting, Failed, WebViewOutdated, Ready }

/**
 * Shown over the WebView until the local streaming server answers `/settings`.
 * [detail] is the failure reason or, for [BootState.WebViewOutdated], the installed version.
 */
@Composable
fun BootScreen(
    state: BootState,
    detail: String?,
    onRetry: () -> Unit,
    onContinue: () -> Unit,
    onOpenStore: () -> Unit,
) = StremapkTheme {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize().background(Stremapk.Black),
    ) {
        when (state) {
            BootState.Starting -> Starting()
            BootState.Failed -> Failed(detail, onRetry, onContinue)
            BootState.WebViewOutdated -> Outdated(detail, onRetry, onOpenStore, onContinue)
            BootState.Ready -> Unit
        }
    }
}

@Composable
private fun Starting() {
    // Most starts finish in well under a second; avoid flashing a spinner.
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(600)
        visible = true
    }
    AnimatedVisibility(visible = visible, enter = fadeIn()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                modifier = Modifier.size(32.dp),
                color = Stremapk.Accent,
                trackColor = Color.Transparent,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.height(16.dp))
            Text("STARTING STREAMING SERVER", style = Stremapk.Caps, color = Stremapk.Dim)
        }
    }
}

/** Announced by a screen reader when it replaces the spinner. */
@Composable
private fun Headline(text: String) {
    Text(
        text = text,
        style = Stremapk.Caps,
        color = Stremapk.Accent,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
        },
    )
}

@Composable
private fun Failed(detail: String?, onRetry: () -> Unit, onContinue: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Headline("STREAMING SERVER UNAVAILABLE")
        Spacer(Modifier.height(12.dp))
        Text(
            text = "The local torrent server did not answer on 127.0.0.1:11470. " +
                (detail?.let { "$it " } ?: "") +
                "Torrent streams need it; direct streams still work if you continue.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton("RETRY", primary = true, onClick = onRetry)
            PillButton("CONTINUE", primary = false, onClick = onContinue)
        }
    }
}

@Composable
private fun Outdated(version: String?, onRetry: () -> Unit, onOpenStore: () -> Unit, onContinue: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Headline("ANDROID SYSTEM WEBVIEW TOO OLD")
        Spacer(Modifier.height(12.dp))
        Text(
            text = "This app needs Android System WebView ${WebViewSupport.MIN_MAJOR} or newer" +
                (version?.let { "; version $it is installed" } ?: "") +
                ". Update it from your app store, then check again.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        PillButton("CHECK AGAIN", primary = true, onClick = onRetry)
        Spacer(Modifier.height(12.dp))
        PillButton("OPEN APP STORE", primary = false, onClick = onOpenStore)
        Spacer(Modifier.height(12.dp))
        PillButton("CONTINUE ANYWAY", primary = false, onClick = onContinue)
    }
}
