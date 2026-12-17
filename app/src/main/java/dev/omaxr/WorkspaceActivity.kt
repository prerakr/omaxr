package dev.omaxr

import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import android.os.Bundle
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.SpatialFeature
import com.meta.spatial.core.Vector2
import com.meta.spatial.core.Vector3
import com.meta.spatial.isdk.IsdkPanelResize
import com.meta.spatial.isdk.ResizeMode
import com.meta.spatial.mruk.MRUKFeature
import com.meta.spatial.mruk.MRUKLoadDeviceResult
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
import dev.omaxr.room.Placement
import dev.omaxr.room.UntilDone
import dev.omaxr.workspace.DeskWidget
import dev.omaxr.workspace.TerminalPanel
import dev.omaxr.workspace.Workspace

/**
 * The AR workspace: passthrough on, no skybox, the terminal floating in front of the user and a
 * widget standing on their real desk, found in the room scan (Space Setup) through MRUK. Grab a
 * panel's edge to move it, or a corner to resize it: the panel lays itself out again at the new size,
 * so a bigger terminal shows more lines and a smaller widget stays readable.
 */
class WorkspaceActivity : AppSystemActivity() {
  private lateinit var mruk: MRUKFeature
  private var terminal: Entity? = null
  private var widget: Entity? = null
  private var deskView: DeskWidget? = null
  private val placement = UntilDone { place() }
  private var terminalPlaced = false
  private var widgetPlaced = false
  private var waitingFrames = 0

  /** Null while the room scan is loading or waiting for permission. */
  @Volatile private var scan: MRUKLoadDeviceResult? = null
  @Volatile private var scanDenied = false

  override fun registerFeatures(): List<SpatialFeature> {
    mruk = MRUKFeature(this, systemManager)
    return listOf(VRFeature(this), mruk)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    Workspace.init(this)
    super.onCreate(savedInstanceState)
    systemManager.registerSystem(placement)
    if (checkSelfPermission(USE_SCENE) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(arrayOf(USE_SCENE), REQUEST_SCENE)
    }
    handleDebugIntent(intent)
  }

  override fun onResume() {
    super.onResume()
    // A load attempted while the headset slept or lost tracking fails; try again on the way back.
    if (sceneReady && scan != MRUKLoadDeviceResult.SUCCESS && hasScenePermission()) loadRoom()
  }

  private var sceneReady = false

  private fun hasScenePermission() = checkSelfPermission(USE_SCENE) == PackageManager.PERMISSION_GRANTED

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    if (requestCode != REQUEST_SCENE) return
    if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) loadRoom() else scanDenied = true
  }

  private var loading = false

  private fun loadRoom() {
    if (loading) return
    loading = true
    mruk.loadSceneFromDevice().whenComplete { result, error ->
      Log.i(TAG, "room scan: $result ${error ?: ""}")
      runOnUiThread {
        loading = false
        val previous = scan
        scan = result ?: MRUKLoadDeviceResult.ERROR_UNKNOWN
        // A scan that arrives after the widget was put in the air moves it onto the desk.
        if (widgetPlaced && previous != MRUKLoadDeviceResult.SUCCESS && scan == MRUKLoadDeviceResult.SUCCESS) {
          widgetPlaced = false
          placement.reset()
        }
      }
    }
  }

  /** One frame of placement; true once both panels are where they belong. */
  private fun place(): Boolean {
    val head = Placement.head(systemManager)
    if (head == null) {
      if (++waitingFrames % 300 == 0) Log.i(TAG, "placement: still waiting for a head pose")
      return false
    }
    val forward = Placement.forward(head)
    val right = Placement.right(forward)
    terminal?.takeIf { !terminalPlaced }?.let {
      Log.i(TAG, "placing the terminal in front of the head at ${head.t}")
      // A comfortable reading distance at eye level, so it clears the desk widget below and right.
      it.setComponent(Transform(Placement.facing(head, head.t + forward * 1.0f)))
      terminalPlaced = true
    }
    if (widgetPlaced) return true
    val w = widget ?: return false
    val result = scan
    if (result == null && !scanDenied) return false
    // Front right of where the user sits, out of the way of a laptop or keyboard in the middle.
    val target = head.t + forward * 0.45f + right * 0.42f
    val table = if (result == MRUKLoadDeviceResult.SUCCESS) Placement.nearestTable(mruk, head) else null
    val note: String?
    val position =
        if (table != null) {
          note = null
          Placement.onTable(table, target, WIDGET_HEIGHT_M)
        } else {
          note =
              when {
                scanDenied -> "Allow spatial data to put this on your desk"
                result == MRUKLoadDeviceResult.SUCCESS -> "No desk in your room scan: mark it in Space Setup"
                result == MRUKLoadDeviceResult.ERROR_NO_ROOMS_FOUND -> "No room scan yet: run Space Setup"
                else -> "Couldn't load the room scan ($result)"
              }
          head.t + forward * 0.6f + right * 0.3f + Vector3(0f, -0.35f, 0f)
        }
    w.setComponent(Transform(Placement.facing(head, position, tilt = true)))
    deskView?.setNote(note)
    widgetPlaced = true
    Log.i(TAG, "desk widget placed ${if (table != null) "on the table" else "in the air: $note"} at $position")
    return true
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleDebugIntent(intent)
  }

  /**
   * Debug builds only: lets a developer drive the workspace over adb, since `adb shell input` can't
   * reach panels in an immersive scene. `am start -n dev.omaxr/.WorkspaceActivity --ez install true`
   * starts the Arch Linux install; `--es type 'uname -a\n'` types into the terminal (\n is Enter);
   * `--es prompt '...'` sends a prompt as the prompt bar does; `--ez listen true` taps the mic;
   * `--ez place true` places the panels again around where the headset is now.
   */
  private fun handleDebugIntent(intent: Intent?) {
    if (!BuildConfig.DEBUG || intent == null) return
    if (intent.getBooleanExtra("install", false)) Workspace.installLinux()
    if (intent.getBooleanExtra("restart", false)) Workspace.restartSession()
    intent.getStringExtra("prompt")?.let { Workspace.sendPrompt(it) }
    if (intent.getBooleanExtra("listen", false)) Workspace.listenRequest?.invoke()
    if (intent.getBooleanExtra("place", false)) {
      terminalPlaced = false
      widgetPlaced = false
      placement.reset()
    }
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
                    // Denser than the default 500 dp/m: more terminal lines in the same space.
                    display = DpPerMeterDisplayOptions(dpPerMeter = TERMINAL_DP_PER_METER),
                )
              },
          ),
          ViewPanelRegistration(
              R.id.desk_widget,
              { _, context -> DeskWidget(context).also { deskView = it } },
              {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = WIDGET_WIDTH_M, height = WIDGET_HEIGHT_M),
                    // Twice the default density: seen from arm's length on a desk, text can be
                    // physically smaller than on the terminal a metre away.
                    display = DpPerMeterDisplayOptions(dpPerMeter = WIDGET_DP_PER_METER),
                )
              },
          ),
      )

  override fun onSceneReady() {
    super.onSceneReady()
    scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR)
    // AR first: the room is the background.
    scene.enablePassthrough(true)
    sceneReady = true
    if (hasScenePermission()) loadRoom()

    // Where they start until the headset reports a pose; then [place] moves them around the user.
    terminal =
        Entity.createPanelEntity(
            R.id.terminal_panel,
            Transform(Pose(Vector3(0f, 1.25f, 1.1f), Quaternion(-8f, 0f, 0f))),
            Grabbable(),
            resizable(min = Vector2(0.5f, 0.35f), max = Vector2(2.6f, 1.7f)),
        )
    widget =
        Entity.createPanelEntity(
            R.id.desk_widget,
            Transform(Pose(Vector3(0.4f, 0.9f, 0.6f))),
            Grabbable(),
            resizable(min = Vector2(0.12f, 0.08f), max = Vector2(0.9f, 0.7f)),
        )
  }

  /** Corner handles that resize a panel; Relayout lays its views out again rather than stretching them. */
  private fun resizable(min: Vector2, max: Vector2) =
      IsdkPanelResize(resizeMode = ResizeMode.Relayout, minDimensions = min, maxDimensions = max)

  companion object {
    private const val TAG = "omaxr"
    private const val USE_SCENE = "com.oculus.permission.USE_SCENE"
    private const val REQUEST_SCENE = 2
    const val TERMINAL_WIDTH_M = 1.2f
    const val TERMINAL_HEIGHT_M = 0.85f
    const val TERMINAL_DP_PER_METER = 750f
    const val WIDGET_WIDTH_M = 0.32f
    const val WIDGET_HEIGHT_M = 0.26f
    const val WIDGET_DP_PER_METER = 1000f
  }
}
