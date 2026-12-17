package dev.omaxr

import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import android.os.Bundle
import android.view.View
import java.io.File
import kotlinx.coroutines.launch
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
import com.meta.spatial.toolkit.Visible
import com.meta.spatial.toolkit.UIPanelSettings
import com.meta.spatial.toolkit.ViewPanelRegistration
import com.meta.spatial.toolkit.createPanelEntity
import com.meta.spatial.vr.VRFeature
import dev.omaxr.room.MenuButton
import dev.omaxr.room.Placement
import dev.omaxr.room.UntilDone
import dev.omaxr.owl.GalleryPanel
import dev.omaxr.owl.OmaxrServices
import dev.omaxr.owl.OwlPanel
import dev.omaxr.owl.OwlWidgets
import dev.omaxr.theme.Themes
import dev.omaxr.workspace.ControlPanel
import dev.omaxr.workspace.TerminalPanel
import dev.omaxr.workspace.Workspace

/**
 * The AR workspace: passthrough on, no skybox, the terminal floating in front of the user and Owl
 * widgets standing on their real desk, found in the room scan (Space Setup) through MRUK. Grab a
 * panel's edge to move it, or a corner to resize it: the panel lays itself out again at the new size,
 * so a bigger terminal shows more lines and a widget reflows.
 */
class WorkspaceActivity :
    AppSystemActivity(), Workspace.PanelListener, ControlPanel.Actions, GalleryPanel.Actions, OwlWidgets.Listener {
  private lateinit var mruk: MRUKFeature
  /** Each terminal panel's entity, by [Workspace.Tabs.id]. */
  private val terminals = LinkedHashMap<Int, Entity>()
  /** Each Owl widget's panel entity and view, by file name. */
  private val widgets = LinkedHashMap<String, Entity>()
  private val widgetViews = HashMap<String, OwlPanel>()
  /** The size each widget's panel was made at, to make it again when its `size:` changes. */
  private val widgetSizes = HashMap<String, Pair<Float, Float>>()
  private val owlServices by lazy { OmaxrServices(applicationContext) }
  private var control: Entity? = null
  private var controlShown = false
  private var gallery: Entity? = null
  private var galleryShown = false
  private val onWorkspace = { if (Workspace.phase == Workspace.Phase.Ready) OwlWidgets.start(this) }
  private val onTheme = { restyle() }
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
    Themes.load(this)
    super.onCreate(savedInstanceState)
    systemManager.registerSystem(placement)
    systemManager.registerSystem(MenuButton { toggleControlPanel() })
    Workspace.openControlPanel = { showControlPanel() }
    // The widgets folder, its docs and the note for agents, whether or not the scene is up yet.
    Workspace.stateListeners += onWorkspace
    Themes.listeners += onTheme
    OwlWidgets.start(this)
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
    // Nothing to type in (all closed earlier): start where new terminals come from.
    if (!terminalPlaced && terminals.isEmpty() && !controlShown) showControlPanel(head)
    if (!terminalPlaced && terminals.isNotEmpty()) {
      Log.i(TAG, "placing ${terminals.size} terminal panel(s) in front of the head at ${head.t}")
      // A comfortable reading distance at eye level, so it clears the desk widget below and right;
      // any other panels in a row to its right, each turned to face the user.
      var previous: Pose? = null
      for (entity in terminals.values) {
        val pose = previous?.let { beside(it, head) } ?: Placement.facing(head, head.t + forward * 1.0f)
        entity.setComponent(Transform(pose))
        previous = pose
      }
      terminalPlaced = true
    }
    if (widgetPlaced) return true
    val result = scan
    if (result == null && !scanDenied) return false
    // In a row along the desk, from front right of where the user sits: out of the way of a laptop or
    // keyboard in the middle.
    val table = if (result == MRUKLoadDeviceResult.SUCCESS) Placement.nearestTable(mruk, head) else null
    var along = 0f
    for ((name, entity) in widgets) {
      val (w, h) = widgetSize(name)
      val target = head.t + forward * 0.45f + right * (0.32f + along + w / 2)
      val position = if (table != null) Placement.onTable(table, target, h) else target + forward * 0.15f + Vector3(0f, -0.35f, 0f)
      entity.setComponent(Transform(Placement.facing(head, position, tilt = true)))
      along += w + WIDGET_GAP_M
    }
    widgetPlaced = true
    Log.i(TAG, "${widgets.size} widget(s) placed ${if (table != null) "on the table" else "in the air (scan: $result)"}")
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
   * `--ez place true` places the panels again around where the headset is now; `--ez tab true` and
   * `--ez panel true` open a tab or a panel next to the terminal last used; `--ez menu true` toggles
   * the control panel, as ☰ does; `--es control shell|claude|bring|widget-here|widget-desk|arrange|close-all|theme|gallery`
   * does what the control panel's buttons do; `--es theme gruvbox` picks a theme; `--es add-widget author/name`
   * adds a store widget and `--es remove-widget file.owl` removes one, as the gallery does.
   */
  private fun handleDebugIntent(intent: Intent?) {
    if (!BuildConfig.DEBUG || intent == null) return
    if (intent.getBooleanExtra("install", false)) Workspace.installLinux()
    if (intent.getBooleanExtra("restart", false)) Workspace.restartSession(Workspace.active)
    intent.getStringExtra("prompt")?.let { Workspace.sendPrompt(Workspace.active, it) }
    val panelOfActive = Workspace.panels.firstOrNull { Workspace.active in it.terminals }
    if (intent.getBooleanExtra("tab", false)) panelOfActive?.let { Workspace.newTab(it) }
    if (intent.getBooleanExtra("panel", false)) Workspace.newPanel(panelOfActive)
    if (intent.getBooleanExtra("menu", false)) toggleControlPanel()
    intent.getStringExtra("control")?.let { action ->
      when (action) {
        "shell" -> newTerminal(Workspace.TabType.Shell)
        "claude" -> newTerminal(Workspace.TabType.Claude)
        "bring" -> Workspace.panels.firstOrNull()?.let { bringHere(it) }
        "widget-here" -> OwlWidgets.files.values.firstOrNull()?.let { bringWidgetHere(it) }
        "widget-desk" -> widgetsToDesk()
        "theme" -> Themes.next(this)
        "gallery" -> openGallery()
        "arrange" -> arrange()
        "close-all" -> Workspace.panels.toList().forEach { Workspace.closePanel(it) }
      }
    }
    intent.getStringExtra("theme")?.let { setTheme(it) }
    intent.getStringExtra("add-widget")?.let { id ->
      kotlinx.coroutines.MainScope().launch {
        dev.omaxr.owl.Store.refreshIfStale()
        val e = dev.omaxr.owl.Store.entries.firstOrNull { it.id == id }
        Log.i(TAG, "add-widget $id: " + (if (e == null) "not in the store" else dev.omaxr.owl.Store.install(e) ?: "added"))
      }
    }
    intent.getStringExtra("remove-widget")?.let { name -> OwlWidgets.files[name]?.let { removeWidget(it) } }
    if (intent.getBooleanExtra("listen", false)) Workspace.listenRequest?.invoke()
    if (intent.getBooleanExtra("place", false)) {
      terminalPlaced = false
      widgetPlaced = false
      placement.reset()
    }
    intent.getStringExtra("type")?.let { text ->
      Workspace.noteInput(Workspace.active)
      Workspace.session(Workspace.active).write(text.replace("\\n", "\r"))
    }
  }

  override fun registerPanels(): List<PanelRegistration> =
      listOf(
          ViewPanelRegistration(
              R.id.gallery_panel,
              { _, context -> GalleryPanel(context, this) },
              {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = GALLERY_WIDTH_M, height = GALLERY_HEIGHT_M),
                    display = DpPerMeterDisplayOptions(dpPerMeter = 1000f),
                )
              },
          ),
          ViewPanelRegistration(
              R.id.control_panel,
              { _, context -> ControlPanel(context, this) },
              {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = CONTROL_WIDTH_M, height = CONTROL_HEIGHT_M),
                    display = DpPerMeterDisplayOptions(dpPerMeter = 1000f),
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
    Workspace.ensurePanel()
    Workspace.panels.forEach { spawnTerminal(it, Pose(Vector3(0f, 1.25f, 1.1f), Quaternion(-8f, 0f, 0f))) }
    Workspace.panelListeners += this
    control = createControl(HIDDEN, shown = false)
    gallery = createGallery(HIDDEN, shown = false)
    // Widgets: one panel per .owl file, now and as agents write more.
    OwlWidgets.listeners += this
    OwlWidgets.files.values.forEach { added(it) }
  }

  private fun createGallery(pose: Pose, shown: Boolean) =
      Entity.createPanelEntity(
          R.id.gallery_panel,
          Transform(pose),
          Grabbable(),
          Visible(shown),
          resizable(min = Vector2(0.7f, 0.5f), max = Vector2(2.0f, 1.3f)),
      )

  // GalleryPanel.Actions
  /** In front of the user at about arm's length, just below eye level. */
  override fun openGallery() {
    val head = Placement.head(systemManager) ?: return
    closeControlPanel()
    val g = gallery ?: return
    val forward = Placement.forward(head)
    g.setComponent(Transform(Placement.facing(head, head.t + forward * 0.95f + Vector3(0f, -0.08f, 0f))))
    g.setComponent(Visible(true))
    galleryShown = true
  }

  override fun closeGallery() {
    val g = gallery ?: return
    g.setComponent(Visible(false))
    g.setComponent(Transform(HIDDEN))
    galleryShown = false
  }

  private fun createControl(pose: Pose, shown: Boolean) =
      Entity.createPanelEntity(R.id.control_panel, Transform(pose), Grabbable(), Visible(shown))

  override fun onDestroy() {
    Workspace.panelListeners -= this
    OwlWidgets.listeners -= this
    Workspace.stateListeners -= onWorkspace
    Themes.listeners -= onTheme
    Workspace.openControlPanel = null
    super.onDestroy()
  }

  /**
   * A terminal panel's entity. Panels come and go while the app runs, so each gets its own view id,
   * registered then.
   */
  private fun spawnTerminal(tabs: Workspace.Tabs, pose: Pose) {
    val viewId = View.generateViewId()
    registerPanel(
        ViewPanelRegistration(
            viewId,
            { _, context -> TerminalPanel(context, tabs) },
            {
              UIPanelSettings(
                  shape = QuadShapeOptions(width = TERMINAL_WIDTH_M, height = TERMINAL_HEIGHT_M),
                  // Denser than the default 500 dp/m: more terminal lines in the same space.
                  display = DpPerMeterDisplayOptions(dpPerMeter = TERMINAL_DP_PER_METER),
              )
            },
        ))
    terminals[tabs.id] =
        Entity.createPanelEntity(
            viewId,
            Transform(pose),
            Grabbable(),
            resizable(min = Vector2(0.5f, 0.35f), max = Vector2(2.6f, 1.7f)),
        )
  }

  override fun added(panel: Workspace.Tabs, from: Workspace.Tabs?) {
    val source = from?.let { terminals[it.id] }?.getComponent<Transform>()?.transform
    val head = Placement.head(systemManager)
    val pose =
        when {
          source != null && head != null -> beside(source, head)
          source != null -> Pose(source.t + source.q * Vector3(TERMINAL_WIDTH_M + PANEL_GAP_M, 0f, 0f), source.q)
          head != null -> freeSpot(Placement.facing(head, head.t + Placement.forward(head) * 1.0f), head)
          else -> Pose(Vector3(0f, 1.25f, 1.1f))
        }
    spawnTerminal(panel, pose)
  }

  /** A widget's first size: its `size: 3x4` in cells of [CELL_M], 3x3 without one. */
  private fun widgetSize(name: String): Pair<Float, Float> {
    val text = runCatching { OwlWidgets.files[name]?.readText() }.getOrNull().orEmpty()
    val m = Regex("""(?m)^\s*size:\s*(\d+)\s*x\s*(\d+)""").find(text)
    val cols = m?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 8) ?: 3
    val rows = m?.groupValues?.get(2)?.toIntOrNull()?.coerceIn(1, 8) ?: 3
    return cols * CELL_M to rows * CELL_M
  }

  private fun spawnWidget(file: File, pose: Pose) {
    val (w, h) = widgetSize(file.name)
    widgetSizes[file.name] = w to h
    val viewId = View.generateViewId()
    registerPanel(
        ViewPanelRegistration(
            viewId,
            { _, context -> OwlPanel(context, owlServices, file).also { widgetViews[file.name] = it } },
            {
              UIPanelSettings(
                  shape = QuadShapeOptions(width = w, height = h),
                  // Twice the default density: seen from arm's length on a desk, text can be
                  // physically smaller than on the terminal a metre away.
                  display = DpPerMeterDisplayOptions(dpPerMeter = WIDGET_DP_PER_METER),
              )
            },
        ))
    widgets[file.name] =
        Entity.createPanelEntity(viewId, Transform(pose), Grabbable(), resizable(min = Vector2(0.1f, 0.08f), max = Vector2(1.2f, 1.0f)))
  }

  // OwlWidgets.Listener
  override fun added(file: File) {
    val head = Placement.head(systemManager)
    // Before placement, wherever; placement lines them up on the desk. After it, a new widget (an agent
    // just wrote it) appears in front of the user.
    val pose =
        when {
          galleryShown && head != null -> widgetSpotBesideGallery(head, file.name)
          widgetPlaced && head != null -> widgetSpotInFront(head, file.name)
          else -> Pose(Vector3(0.4f, 0.9f, 0.6f))
        }
    spawnWidget(file, pose)
  }

  override fun removed(file: File) {
    widgets.remove(file.name)?.destroy()
    widgetViews.remove(file.name)
    widgetSizes.remove(file.name)
  }

  override fun changed(file: File) {
    val entity = widgets[file.name]
    if (entity != null && widgetSize(file.name) != widgetSizes[file.name]) {
      // A new size: a panel's size is set when it's made, so make it again where it stands.
      val pose = entity.getComponent<Transform>().transform
      entity.destroy()
      widgetViews.remove(file.name)
      spawnWidget(file, pose)
    } else {
      widgetViews[file.name]?.reload()
    }
  }

  /** To the right of the open gallery, nearer the user, stepping down past any widget already there. */
  private fun widgetSpotBesideGallery(head: Pose, name: String): Pose {
    val g = gallery?.getComponent<Transform>()?.transform ?: return widgetSpotInFront(head, name)
    val (w, h) = widgetSize(name)
    val toGallery = (g.t - head.t).setY(0f).normalize()
    val right = Placement.right(toGallery)
    var position = g.t + right * (GALLERY_WIDTH_M / 2 + w / 2 + WIDGET_GAP_M) - toGallery * 0.2f + Vector3(0f, GALLERY_HEIGHT_M / 2 - h / 2, 0f)
    repeat(6) {
      val taken = widgets.filterKeys { it != name }.values.any { (it.getComponent<Transform>().transform.t - position).length() < maxOf(w, h) * 0.7f }
      if (!taken) return Placement.facing(head, position)
      position += Vector3(0f, -(h + WIDGET_GAP_M), 0f)
    }
    return Placement.facing(head, position)
  }

  /** In front of the user, below eye level, stepping right past any widget already there. */
  private fun widgetSpotInFront(head: Pose, name: String): Pose {
    val forward = Placement.forward(head)
    val right = Placement.right(forward)
    val (w, _) = widgetSize(name)
    var position = head.t + forward * 0.55f + Vector3(0f, -0.25f, 0f)
    repeat(8) {
      val taken = widgets.filterKeys { it != name }.values.any { (it.getComponent<Transform>().transform.t - position).length() < w * 0.8f }
      if (!taken) return Placement.facing(head, position, tilt = true)
      position += right * (w + WIDGET_GAP_M)
    }
    return Placement.facing(head, position, tilt = true)
  }

  /**
   * A new theme: Owl widgets follow by themselves (Compose reads the palette); terminals take the new
   * colours, and omaxr's own panels are made again where they stand, since a view reads its colours
   * once.
   */
  private fun restyle() {
    Workspace.recolor()
    for (panel in Workspace.panels) {
      val old = terminals.remove(panel.id) ?: continue
      val pose = old.getComponent<Transform>().transform
      old.destroy()
      spawnTerminal(panel, pose)
    }
    control?.let { old ->
      val pose = old.getComponent<Transform>().transform
      old.destroy()
      control = createControl(pose, controlShown)
    }
  }

  override fun removed(panel: Workspace.Tabs) {
    terminals.remove(panel.id)?.destroy()
    // Closed the last one: show where to get a new one.
    if (terminals.isEmpty()) showControlPanel()
  }

  private fun toggleControlPanel() {
    Log.i(TAG, "menu button: control panel ${if (controlShown) "closes" else "opens"}")
    if (controlShown) closeControlPanel() else showControlPanel()
  }

  /** In front of the user, a little below eye level and nearer than the terminals, tilted to face them. */
  private fun showControlPanel(at: Pose? = Placement.head(systemManager)) {
    val c = control ?: return
    val head = at ?: return
    val forward = Placement.forward(head)
    c.setComponent(Transform(Placement.facing(head, head.t + forward * 0.65f + Vector3(0f, -0.12f, 0f), tilt = true)))
    c.setComponent(Visible(true))
    controlShown = true
  }

  // ControlPanel.Actions
  override fun closeControlPanel() {
    val c = control ?: return
    c.setComponent(Visible(false))
    // Out of the way too, so a hidden panel can't catch a pointer.
    c.setComponent(Transform(HIDDEN))
    controlShown = false
  }

  override fun newTerminal(type: Workspace.TabType) {
    closeControlPanel()
    Workspace.newPanel(null, type)
  }

  override fun bringHere(panel: Workspace.Tabs) {
    val head = Placement.head(systemManager) ?: return
    closeControlPanel()
    val entity = terminals[panel.id] ?: return
    // Step aside from the others, so it doesn't land inside one already there.
    val others = terminals.filterKeys { it != panel.id }.values
    var pose = Placement.facing(head, head.t + Placement.forward(head) * 1.0f)
    repeat(6) {
      if (others.none { (it.getComponent<Transform>().transform.t - pose.t).length() < TERMINAL_WIDTH_M * 0.8f }) return@repeat
      pose = beside(pose, head)
    }
    entity.setComponent(Transform(pose))
  }

  override fun bringWidgetHere(file: File) {
    val head = Placement.head(systemManager) ?: return
    closeControlPanel()
    widgets[file.name]?.setComponent(Transform(widgetSpotInFront(head, file.name)))
  }

  override fun removeWidget(file: File) {
    OwlWidgets.remove(file)
  }

  override fun setTheme(name: String) = Themes.set(this, name)

  override fun widgetsToDesk() {
    closeControlPanel()
    widgetPlaced = false
    placement.reset()
  }

  override fun arrange() {
    closeControlPanel()
    terminalPlaced = false
    widgetPlaced = false
    placement.reset()
  }

  /** [pose], or the first place to its right (as seen from [head]) that no terminal panel already takes. */
  private fun freeSpot(pose: Pose, head: Pose): Pose {
    var p = pose
    repeat(6) {
      val taken = terminals.values.any { e ->
        (e.getComponent<Transform>().transform.t - p.t).length() < TERMINAL_WIDTH_M * 0.8f
      }
      if (!taken) return p
      p = beside(p, head)
    }
    return p
  }

  /** To the user's right of a panel at [pose], as seen from [head], turned to face them. */
  private fun beside(pose: Pose, head: Pose): Pose {
    val toPanel = (pose.t - head.t).setY(0f)
    val forward = if (toPanel.length() < 1e-3f) Placement.forward(head) else toPanel.normalize()
    val position = pose.t + Placement.right(forward) * (TERMINAL_WIDTH_M + PANEL_GAP_M)
    return Placement.facing(head, position)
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
    const val PANEL_GAP_M = 0.08f
    const val GALLERY_WIDTH_M = 1.15f
    const val GALLERY_HEIGHT_M = 0.75f
    const val CONTROL_WIDTH_M = 0.5f
    const val CONTROL_HEIGHT_M = 0.46f
    private val HIDDEN = Pose(Vector3(0f, -50f, 0f))
    const val WIDGET_DP_PER_METER = 1000f
    /** An Owl grid cell: 90 dp at [WIDGET_DP_PER_METER], about a phone launcher's. */
    const val CELL_M = 0.09f
    const val WIDGET_GAP_M = 0.04f
  }
}
