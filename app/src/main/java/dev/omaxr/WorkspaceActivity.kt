package dev.omaxr

import android.content.Intent
import android.os.Bundle
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.ReferenceSpace
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.DpPerMeterDisplayOptions
import com.meta.spatial.toolkit.Grabbable
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.UIPanelSettings
import com.meta.spatial.toolkit.ViewPanelRegistration
import com.meta.spatial.toolkit.createPanelEntity
import com.meta.spatial.vr.VRFeature
import dev.omaxr.workspace.TerminalPanel
import dev.omaxr.workspace.Workspace

/**
 * The AR workspace: passthrough on, no skybox, and the terminal floating in the user's room.
 * Grab a panel's edge to move it.
 */
class WorkspaceActivity : AppSystemActivity() {

  override fun registerFeatures(): List<SpatialFeature> =
      listOf(VRFeature(this))

  override fun onCreate(savedInstanceState: Bundle?) {
    Workspace.init(this)
    super.onCreate(savedInstanceState)
    handleDebugIntent(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleDebugIntent(intent)
  }

  /**
   * Debug builds only: lets a developer drive the workspace over adb, since `adb shell input` can't
   * reach panels in an immersive scene. `am start -n dev.omaxr/.WorkspaceActivity --ez install true`
   * starts the Arch Linux install; `--es type 'uname -a\n'` types into the terminal (\n is Enter).
   */
  private fun handleDebugIntent(intent: Intent?) {
    if (!BuildConfig.DEBUG || intent == null) return
    if (intent.getBooleanExtra("install", false)) Workspace.installLinux()
    if (intent.getBooleanExtra("restart", false)) Workspace.restartSession()
    intent.getStringExtra("prompt")?.let { Workspace.sendPrompt(it) }
    if (intent.getBooleanExtra("listen", false)) Workspace.listenRequest?.invoke()
    intent.getStringExtra("type")?.let { text ->
      Workspace.sessionOrStart().write(text.replace("\\n", "\r"))
    }
  }

  override fun registerPanels(): List<PanelRegistration> =
      listOf(
          ViewPanelRegistration(
              R.id.terminal_panel,
              { _, context -> TerminalPanel(context) },
              {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = TERMINAL_WIDTH_M, height = TERMINAL_HEIGHT_M),
                    display = DpPerMeterDisplayOptions(),
                )
              },
          ),
      )

  override fun onSceneReady() {
    super.onSceneReady()
    scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
    // AR first: the room is the background.
    scene.enablePassthrough(true)

    // About an arm and a half away, a little below eye level, tilted back slightly for reading.
    Entity.createPanelEntity(
        R.id.terminal_panel,
        Transform(Pose(Vector3(0f, 1.25f, 1.1f), Quaternion(-8f, 0f, 0f))),
        Grabbable(),
    )
  }

  companion object {
    const val TERMINAL_WIDTH_M = 1.2f
    const val TERMINAL_HEIGHT_M = 0.85f
  }
}
