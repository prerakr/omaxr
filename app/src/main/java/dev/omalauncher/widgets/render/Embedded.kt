// omaxr stand-ins for Omalauncher's EmbeddedTerminal (a Wayland window in a tile) and EmbeddedBrowser (a
// WebView in a tile). omaxr draws a placeholder for both nodes for now; a Terminal node's tap opens a tab.
package dev.omalauncher.widgets.render

import androidx.compose.foundation.background

class EmbeddedTerminal(
    val appId: String,
    val command: String?,
    val fontSize: Double?,
) {
    fun close() {}
}

class EmbeddedBrowser(
    val url: String,
    val js: Boolean,
    val zoom: Double?,
) {
    fun back() {}

    fun forward() {}

    fun reload() {}

    fun stop() {}

    fun close() {}
}

@androidx.compose.runtime.Composable
internal fun TerminalView(
    term: EmbeddedTerminal,
    modifier: androidx.compose.ui.Modifier,
) = Placeholder("terminal: ${term.command.orEmpty()}", modifier)

@androidx.compose.runtime.Composable
internal fun BrowserView(
    page: EmbeddedBrowser,
    modifier: androidx.compose.ui.Modifier,
    onTitle: ((String) -> Unit)? = null,
    onNavigate: ((String) -> Unit)? = null,
    onProgress: ((Double) -> Unit)? = null,
) = Placeholder(page.url, modifier)

@androidx.compose.runtime.Composable
private fun Placeholder(
    text: String,
    modifier: androidx.compose.ui.Modifier,
) {
    androidx.compose.foundation.layout.Box(
        modifier.then(androidx.compose.ui.Modifier.background(dev.omalauncher.theme.Palette.surface)),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        androidx.compose.foundation.text.BasicText(
            text,
            style = dev.omalauncher.ui.Mono.copy(color = dev.omalauncher.theme.Palette.muted),
            maxLines = 2,
        )
    }
}
