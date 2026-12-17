package dev.omaxr.owl

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.theme.Palette
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import dev.omaxr.theme.Themes
import dev.omaxr.ui.ComposePanel
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The widget gallery: the community's widgets from the omarchy-widgets store, searchable and by
 * category, each previewed in the current theme. Add puts one in the room; "In your room" lists every
 * widget there, from the store, from an agent or your own, to remove it or put back one removed.
 */
@SuppressLint("ViewConstructor")
class GalleryPanel(context: Context, private val actions: Actions) : ComposePanel(context) {
  interface Actions {
    fun closeGallery()
  }

  private var query by mutableStateOf("")
  private var filter by mutableStateOf(ALL)
  private var selected by mutableStateOf<CatalogEntry?>(null)
  private var message by mutableStateOf<String?>(null)

  @Composable
  override fun Body() {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { Store.refreshIfStale() }
    // Read so a theme change redraws everything in its colours, previews included.
    val theme = Palette.current.let { Themes.current }
    Column(
        Modifier.fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(Palette.background)
            .border(1.dp, Palette.border, RoundedCornerShape(20.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
      Header()
      Spacer(Modifier.height(10.dp))
      Filters()
      Spacer(Modifier.height(10.dp))
      message?.let {
        Note(it, Palette.accent)
        LaunchedEffect(it) {
          delay(6000)
          if (message == it) message = null
        }
      }
      Store.error?.let { Note(it, Palette.red) }
      Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
          if (filter == ROOM) Room(theme) else Grid(theme)
        }
        selected?.let { e ->
          Spacer(Modifier.width(16.dp))
          Detail(e, theme) { add ->
            scope.launch {
              if (add) {
                val failed = Store.install(e)
                message = failed ?: "Added ${e.name}: it's in front of you."
              } else {
                Store.fileOf(e)?.let { OwlWidgets.remove(it) }
                message = "Removed ${e.name}. \"In your room\" can put it back."
              }
            }
          }
        }
      }
    }
  }

  @Composable
  private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text("Widget gallery", 22.sp, bold = true)
      Spacer(Modifier.width(12.dp))
      Text(
          when {
            Store.loading && Store.entries.isEmpty() -> "loading the store…"
            else -> "${Store.entries.size} community widgets · omarchy-widgets"
          },
          13.sp,
          color = Palette.muted,
      )
      Spacer(Modifier.weight(1f))
      Search()
      Spacer(Modifier.width(10.dp))
      val scope = rememberCoroutineScope()
      Pill(if (Store.loading) "Loading…" else "Refresh") { if (!Store.loading) scope.launch { Store.refresh() } }
      Spacer(Modifier.width(6.dp))
      Pill("✕") { actions.closeGallery() }
    }
  }


  @Composable
  private fun Search() {
    Box(
        Modifier.width(260.dp).clip(RoundedCornerShape(10.dp)).background(Palette.surface).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
      if (query.isEmpty()) Text("Search widgets…", 15.sp, color = Palette.muted)
      BasicTextField(
          value = query,
          onValueChange = {
            query = it
            if (filter == ROOM) filter = ALL
          },
          singleLine = true,
          textStyle = TextStyle(color = Palette.foreground, fontSize = 15.sp),
          cursorBrush = SolidColor(Palette.accent),
          modifier = Modifier.fillMaxWidth(),
      )
    }
  }

  @Composable
  private fun Filters() {
    val counts = remember(Store.entries) { Store.entries.groupingBy { it.category }.eachCount() }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      OwlWidgets.revision
      Chip("In your room · ${OwlWidgets.files.size}", filter == ROOM) { filter = ROOM }
      Chip("All", filter == ALL) { filter = ALL }
      for (c in Catalog.CATEGORIES) {
        val n = counts[c] ?: continue
        Chip("$c $n", filter == c) { filter = c }
      }
    }
  }

  private fun shown(): List<CatalogEntry> {
    val q = query.trim().lowercase()
    return Store.entries.filter { e ->
      (filter == ALL || e.category == filter) &&
          (q.isEmpty() || e.name.lowercase().contains(q) || e.description.lowercase().contains(q) || e.author.lowercase().contains(q))
    }
  }

  @Composable
  private fun Grid(theme: String) {
    val list = shown()
    if (list.isEmpty()) {
      Note(if (Store.loading) "Loading…" else if (Store.entries.isEmpty()) "The store's list hasn't arrived yet." else "No widget matches.", Palette.muted)
      return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(190.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
    ) {
      items(list, key = { it.id }) { e -> Card(e, theme) }
    }
  }

  @Composable
  private fun Card(e: CatalogEntry, theme: String) {
    val isSelected = selected?.id == e.id
    val added = Store.installed.containsKey(e.id)
    Column(
        Modifier.clip(RoundedCornerShape(12.dp))
            .background(Palette.surface)
            .border(if (isSelected) 2.dp else 1.dp, if (isSelected) Palette.accent else Palette.border.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable { selected = if (isSelected) null else e }
            .padding(8.dp),
    ) {
      Preview(e, theme, Modifier.fillMaxWidth().aspectRatio(1.6f))
      Spacer(Modifier.height(6.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(e.name, 15.sp, bold = true, modifier = Modifier.weight(1f))
        if (added) Text(if (Store.hasUpdate(e)) "update" else "added", 11.sp, color = Palette.accent)
      }
      Text(e.description.ifEmpty { "by ${e.author}" }, 12.sp, color = Palette.muted, maxLines = 2)
    }
  }

  @Composable
  private fun Preview(e: CatalogEntry, theme: String, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, e.id, theme) { value = Store.preview(e, theme) }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Palette.background), contentAlignment = Alignment.Center) {
      val img = image
      if (img != null) Image(img, e.name, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit)
      else Text(e.size?.let { "${it.first}×${it.second}" } ?: "", 12.sp, color = Palette.muted)
    }
  }

  @Composable
  private fun Detail(e: CatalogEntry, theme: String, onAdd: (Boolean) -> Unit) {
    val added = Store.fileOf(e) != null
    val busy = Store.busy[e.id]
    Column(Modifier.width(340.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(e.name, 20.sp, bold = true, modifier = Modifier.weight(1f))
        Pill("✕") { selected = null }
      }
      Text("by ${e.author} · v${e.version}${if (e.license.isNotEmpty()) " · ${e.license}" else ""}", 12.sp, color = Palette.muted)
      Spacer(Modifier.height(8.dp))
      Preview(e, theme, Modifier.fillMaxWidth().aspectRatio(1.4f))
      Spacer(Modifier.height(10.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
          busy != null -> Text(busy, 14.sp, color = Palette.accent)
          added && Store.hasUpdate(e) -> {
            Pill("Update", accent = true) { onAdd(true) }
            Pill("Remove", danger = true) { onAdd(false) }
          }
          added -> Pill("Remove from room", danger = true) { onAdd(false) }
          else -> Pill("Add to room", accent = true) { onAdd(true) }
        }
      }
      Spacer(Modifier.height(10.dp))
      Text(e.description, 14.sp)
      e.size?.let { (w, h) -> Text("Starts at $w×$h cells, about ${w * 9}×${h * 9} cm; resize it by a corner.", 12.sp, color = Palette.muted) }
      val phone = Store.phoneOnly(e)
      if (phone.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("Parts made for a phone show as unavailable here:", 12.sp, color = Palette.red)
        phone.forEach { Text("· $it", 12.sp, color = Palette.muted) }
      }
      e.requires["pacman"]?.takeIf { it.isNotEmpty() }?.let { p ->
        Spacer(Modifier.height(8.dp))
        Text("Installs with pacman: ${p.joinToString(", ")}", 12.sp)
      }
      if (e.commands.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text("What it runs and fetches (reviewed by the store):", 12.sp, bold = true)
        e.commands.take(12).forEach { Text("· $it", 11.sp, color = Palette.muted, maxLines = 3) }
        if (e.commands.size > 12) Text("· and ${e.commands.size - 12} more", 11.sp, color = Palette.muted)
      }
    }
  }

  @Composable
  private fun Room(theme: String) {
    OwlWidgets.revision
    val files = OwlWidgets.files.values.toList()
    val removed = OwlWidgets.removed()
    var armed by remember { mutableStateOf<String?>(null) }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (files.isEmpty()) item { Note("No widgets in the room. Add one from All.", Palette.muted) }
      items(files, key = { it.name }) { f ->
        val e = Store.entryFor(f)
        RoomRow(f, e, theme, armed = armed == f.name) {
          if (armed == f.name) {
            armed = null
            OwlWidgets.remove(f)
          } else {
            armed = f.name
          }
        }
        if (armed == f.name) LaunchedEffect(f.name) { delay(3000); if (armed == f.name) armed = null }
      }
      if (removed.isNotEmpty()) {
        item { Text("Removed earlier", 13.sp, color = Palette.accent, modifier = Modifier.padding(top = 10.dp)) }
        items(removed, key = { "removed/" + it.name }) { f ->
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(title(f), 14.sp, color = Palette.muted, modifier = Modifier.weight(1f))
            Pill("Put back") { if (!OwlWidgets.putBack(f)) message = "A widget named ${f.name} is already in the room." }
          }
        }
      }
    }
  }

  /** One widget in the room; the first tap on Remove arms it, a second within 3 s removes it. */
  @Composable
  private fun RoomRow(f: File, e: CatalogEntry?, theme: String, armed: Boolean, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.surface).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
      if (e != null) Preview(e, theme, Modifier.width(120.dp).height(72.dp))
      else Box(Modifier.size(width = 120.dp, height = 72.dp).clip(RoundedCornerShape(8.dp)).background(Palette.background), contentAlignment = Alignment.Center) {
        Text("owl", 13.sp, color = Palette.muted)
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Text(e?.name ?: title(f), 15.sp, bold = true)
        val errors = OwlWidgets.errorFile(f).takeIf { it.exists() }?.let { runCatching { it.readLines().lastOrNull() }.getOrNull() }
        Text(
            when {
              errors != null -> errors
              e != null -> "from the store, by ${e.author}"
              else -> "~/.config/omaxr/widgets/${f.name}"
            },
            12.sp,
            color = if (errors != null) Palette.red else Palette.muted,
            maxLines = 2,
        )
      }
      Pill(if (armed) "Remove?" else "Remove", danger = armed) { onRemove() }
    }
  }

  private fun title(f: File) = f.name.removeSuffix(".owl").removePrefix("market-")

  @Composable
  private fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(if (on) Palette.accent else Palette.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
      Text(label, 13.sp, color = if (on) Palette.background else Palette.foreground)
    }
  }

  @Composable
  private fun Pill(label: String, accent: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
    val bg = when {
      danger -> Palette.red
      accent -> Palette.accent
      else -> Palette.surface
    }
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp)) {
      Text(label, 14.sp, color = if (accent || danger) Palette.background else Palette.foreground)
    }
  }

  @Composable
  private fun Note(text: String, color: Color) {
    Text(text, 13.sp, color = color, modifier = Modifier.padding(bottom = 8.dp), maxLines = 3)
  }

  @Composable
  private fun Text(
      text: String,
      size: TextUnit,
      modifier: Modifier = Modifier,
      color: Color = Palette.foreground,
      bold: Boolean = false,
      maxLines: Int = 1,
  ) {
    BasicText(
        text,
        modifier,
        style = TextStyle(color = color, fontSize = size, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
  }

  private companion object {
    const val ALL = "all"
    const val ROOM = "room"
  }
}
