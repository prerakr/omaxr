// omaxr stand-in: Omalauncher hosts a widget's Terminal tiles and text fields on its home screen; omaxr
// has neither, so there are never any tiles (LocalHomeTiles stays null) and these are never made.
package dev.omalauncher.ui.home

import dev.omalauncher.widgets.runtime.WidgetInstance

class TerminalTiles {
    fun focused(field: TileField) {}

    fun unfocused(field: TileField) {}
}

class TileField(
    val inst: WidgetInstance,
    val done: () -> Unit,
)
