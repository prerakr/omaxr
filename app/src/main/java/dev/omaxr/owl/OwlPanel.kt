package dev.omaxr.owl

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Source
import dev.omalauncher.widgets.render.WidgetContent
import dev.omalauncher.widgets.render.WidgetScreen
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.upgrade.writeAtomically
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * One Owl widget, drawn by Omalauncher's renderer in a Compose view, as a tile in the theme's colours.
 * Spatial SDK panels are plain views, so this panel is its own lifecycle and saved-state owner.
 */
@SuppressLint("ViewConstructor")
class OwlPanel(context: Context, private val services: OmaxrServices, val file: File) :
    FrameLayout(context), LifecycleOwner, SavedStateRegistryOwner {
  private val registry = LifecycleRegistry(this)
  private val saved = SavedStateRegistryController.create(this)
  override val lifecycle: Lifecycle
    get() = registry

  override val savedStateRegistry: SavedStateRegistry
    get() = saved.savedStateRegistry

  private sealed interface Shown {
    data object Loading : Shown

    class Failed(val message: String) : Shown

    class Running(val inst: WidgetInstance) : Shown
  }

  private var shown by mutableStateOf<Shown>(Shown.Loading)
  /** The last problem the running widget reported, under it. */
  private var problem by mutableStateOf<String?>(null)
  private var scope: CoroutineScope? = null
  private var attached = false
  private var generation = 0

  init {
    saved.performAttach()
    saved.performRestore(null)
    registry.currentState = Lifecycle.State.CREATED
    setViewTreeLifecycleOwner(this)
    setViewTreeSavedStateRegistryOwner(this)
    addView(ComposeView(context).apply { setContent { Tile() } }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    attached = true
    registry.currentState = Lifecycle.State.RESUMED
    load()
  }

  override fun onDetachedFromWindow() {
    attached = false
    stop()
    registry.currentState = Lifecycle.State.CREATED
    super.onDetachedFromWindow()
  }

  /** The file changed: compile it again and restart the widget. */
  fun reload() {
    if (attached) load()
  }

  private fun load() {
    val mine = ++generation
    thread(name = "owl-compile") {
      val result =
          try {
            val src = file.readText()
            val program = Compiler.compile(src)
            writeError(null)
            program
          } catch (e: CompileError) {
            val (line, col) = runCatching { Source(file.readText()).lineCol(e.pos) }.getOrDefault(0 to 0)
            "${file.name}:$line:$col: ${e.message}".also(::writeError)
          } catch (e: Exception) {
            "${file.name}: ${e.message ?: e.javaClass.simpleName}".also(::writeError)
          }
      post {
        if (mine != generation || !attached) return@post
        stop()
        when (result) {
          is Program -> start(result)
          else -> shown = Shown.Failed(result.toString())
        }
      }
    }
  }

  private fun start(program: Program) {
    when (program.kind) {
      OwlKind.Widget, OwlKind.Face, OwlKind.App, OwlKind.Panel -> {}
      else -> {
        shown = Shown.Failed("${file.name}: a ${program.kind.word} is a phone launcher's, and isn't shown in the room")
        return
      }
    }
    val stateFile = File(File(file.parentFile, ".state"), file.name + ".json")
    val inst =
        WidgetInstance(
            program,
            services,
            onError = { message ->
              Log.i(TAG, "${file.name}: $message")
              writeError(message, append = true)
              post { problem = message }
            },
            savedFile = stateFile,
            foreground = { attached },
        )
    val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    scope = s
    inst.start(s) { attached }
    problem = null
    shown = Shown.Running(inst)
  }

  private fun stop() {
    val running = shown as? Shown.Running
    scope?.cancel()
    scope = null
    if (running != null) {
      val save = running.inst.stop()
      thread(name = "owl-save") { runCatching(save) }
    }
  }

  private fun writeError(message: String?, append: Boolean = false) {
    val target = OwlWidgets.errorFile(file)
    runCatching {
      when {
        message == null -> target.delete()
        append -> {
          target.parentFile?.mkdirs()
          target.appendText(message + "\n")
          if (target.length() > 32_000) writeAtomically(target, target.readText().takeLast(16_000).toByteArray())
        }
        else -> writeAtomically(target, (message + "\n").toByteArray())
      }
    }
  }

  @Composable
  private fun Tile() {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxSize()
            .clip(shape)
            .background(Palette.background)
            .border(1.dp, Palette.border, shape),
    ) {
      when (val s = shown) {
        Shown.Loading -> {}
        is Shown.Failed -> Message(s.message, error = true)
        is Shown.Running -> {
          val program = s.inst.program
          val tap = program.onTap
          val tile =
              Modifier.fillMaxSize().then(
                  if (tap != null) {
                    Modifier.clickable(interactionSource = MutableInteractionSource(), indication = null) { tap.run(s.inst.root, emptyList()) }
                  } else {
                    Modifier
                  },
              )
          Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
              if (program.kind == OwlKind.App || program.kind == OwlKind.Panel) WidgetScreen(s.inst, tile) else WidgetContent(s.inst, tile)
            }
            problem?.let { Message(it, error = true, small = true) }
          }
        }
      }
      CloseButton(Modifier.align(androidx.compose.ui.Alignment.TopEnd))
    }
  }

  private var closeArmed by mutableStateOf(false)

  /** ✕ in the corner: a first tap asks, a second within 3 s removes the widget (to .removed/). */
  @Composable
  private fun CloseButton(modifier: Modifier) {
    androidx.compose.runtime.LaunchedEffect(closeArmed) {
      if (closeArmed) {
        kotlinx.coroutines.delay(3000)
        closeArmed = false
      }
    }
    Box(
        modifier.padding(4.dp)
            .clip(RoundedCornerShape(50))
            .background(if (closeArmed) Palette.red else Palette.surface.copy(alpha = 0.75f))
            .clickable { if (closeArmed) OwlWidgets.remove(file) else closeArmed = true }
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
      BasicText(
          if (closeArmed) "Remove?" else "✕",
          style = TextStyle(color = if (closeArmed) Palette.background else Palette.muted, fontSize = 13.sp),
      )
    }
  }

  @Composable
  private fun Message(text: String, error: Boolean, small: Boolean = false) {
    BasicText(
        text,
        Modifier.padding(if (small) 6.dp else 14.dp),
        style = (Mono as TextStyle).copy(color = if (error) Palette.red else Palette.muted, fontSize = if (small) 10.sp else 13.sp),
        maxLines = if (small) 2 else 12,
    )
  }

  private companion object {
    const val TAG = "omaxr-owl"
  }
}

