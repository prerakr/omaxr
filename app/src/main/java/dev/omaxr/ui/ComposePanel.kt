package dev.omaxr.ui

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * A Spatial SDK panel drawn with Compose. The workspace activity is a plain Activity, not a
 * ComponentActivity, so the panel is its own lifecycle and saved-state owner: resumed while attached.
 */
abstract class ComposePanel(context: Context) : FrameLayout(context), LifecycleOwner, SavedStateRegistryOwner {
  private val registry = LifecycleRegistry(this)
  private val saved = SavedStateRegistryController.create(this)
  override val lifecycle: Lifecycle
    get() = registry

  override val savedStateRegistry: SavedStateRegistry
    get() = saved.savedStateRegistry

  init {
    saved.performAttach()
    saved.performRestore(null)
    registry.currentState = Lifecycle.State.CREATED
    setViewTreeLifecycleOwner(this)
    setViewTreeSavedStateRegistryOwner(this)
    // Not named Content: inside ComposeView's apply that would be ComposeView.Content(), itself.
    addView(ComposeView(context).apply { setContent { Body() } }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  @Composable protected abstract fun Body()

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    registry.currentState = Lifecycle.State.RESUMED
  }

  override fun onDetachedFromWindow() {
    registry.currentState = Lifecycle.State.CREATED
    super.onDetachedFromWindow()
  }
}
