package dev.omaxr.owl

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.omaxr.workspace.Workspace
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Source
import java.io.File
import kotlin.concurrent.thread

/**
 * Owl widgets in the room: every `*.owl` file in `~/.config/omaxr/widgets` (inside Arch) is a panel. An
 * agent makes a widget by writing a file there and removes it by deleting the file; [listeners] hear
 * about both, and about edits, within a moment.
 */
object OwlWidgets {
  private const val TAG = "omaxr-owl"
  const val GUEST_DIR = "~/.config/omaxr/widgets"

  interface Listener {
    fun added(file: File)

    fun removed(file: File)

    fun changed(file: File)
  }

  val listeners = ArrayList<Listener>()

  /** Bumped whenever a widget comes, goes or changes, for Compose views that list them. */
  var revision by androidx.compose.runtime.mutableIntStateOf(0)
    private set

  /** The widget files shown now, by name. */
  val files = LinkedHashMap<String, File>()
  private val stamps = HashMap<String, Long>()

  private val main = Handler(Looper.getMainLooper())
  private var observer: FileObserver? = null
  private var scanQueued = false
  private lateinit var app: Context

  fun dir(): File = File(Workspace.proot.rootfs, "root/.config/omaxr/widgets")

  /** Errors for a widget, as text an agent can read: `.errors/<name>.txt` next to the widgets. */
  fun errorFile(file: File) = File(File(file.parentFile, ".errors"), file.name + ".txt")

  /**
   * Takes a widget out of the room by moving its file into `.removed/` (where it can be fetched back
   * from); its panel goes with it.
   */
  fun remove(file: File): Boolean {
    val aside = File(File(file.parentFile, ".removed"), file.name)
    aside.parentFile?.mkdirs()
    aside.delete()
    if (!file.renameTo(aside)) {
      Log.w(TAG, "couldn't move $file aside")
      return false
    }
    errorFile(file).delete()
    Store.forget(file)
    return true
  }

  /** Starts watching once Arch is installed; safe to call again. */
  fun start(context: Context) {
    app = context.applicationContext
    if (Workspace.phase != Workspace.Phase.Ready || observer != null) return
    val dir = dir()
    seed(dir)
    Store.init(app)
    observer =
        object : FileObserver(dir, CREATE or CLOSE_WRITE or DELETE or MOVED_FROM or MOVED_TO) {
              override fun onEvent(event: Int, path: String?) {
                if (path != null && path.endsWith(".owl")) queueScan()
              }
            }
            .also { it.startWatching() }
    scan()
  }

  private fun queueScan() {
    if (scanQueued) return
    scanQueued = true
    // Editors write a file in steps: look once they're done.
    main.postDelayed({
      scanQueued = false
      scan()
    }, 300)
  }

  /** Widgets removed earlier, which [putBack] can return to the room. */
  fun removed(): List<File> =
      File(dir(), ".removed").listFiles { f -> f.isFile && f.name.endsWith(".owl") }.orEmpty().sortedByDescending { it.lastModified() }

  fun putBack(file: File): Boolean {
    val back = File(dir(), file.name)
    if (back.exists()) return false
    return file.renameTo(back).also { if (it) revision++ }
  }

  private fun scan() {
    revision++
    val found = dir().listFiles { f -> f.isFile && f.name.endsWith(".owl") }.orEmpty().sortedBy { it.name }
    val names = found.map { it.name }.toSet()
    for (name in files.keys.toList()) {
      if (name !in names) {
        val f = files.remove(name)!!
        stamps.remove(name)
        listeners.toList().forEach { it.removed(f) }
      }
    }
    for (f in found) {
      val stamp = f.lastModified() xor f.length()
      when {
        f.name !in files -> {
          files[f.name] = f
          stamps[f.name] = stamp
          check(f)
          listeners.toList().forEach { it.added(f) }
        }
        stamps[f.name] != stamp -> {
          stamps[f.name] = stamp
          check(f)
          listeners.toList().forEach { it.changed(f) }
        }
      }
    }
  }

  /**
   * Compiles [file] and leaves the result where an agent looks, whether or not its panel shows (the
   * headset may be asleep): `.errors/<name>.owl.txt` with the error, or no such file.
   */
  private fun check(file: File) {
    thread(name = "owl-check") {
      val src = runCatching { file.readText() }.getOrNull() ?: return@thread
      val error =
          try {
            Compiler.compile(src)
            null
          } catch (e: CompileError) {
            val (line, col) = Source(src).lineCol(e.pos)
            "${file.name}:$line:$col: ${e.message}"
          } catch (e: Exception) {
            "${file.name}: ${e.message ?: e.javaClass.simpleName}"
          }
      val out = errorFile(file)
      runCatching {
        if (error == null) {
          out.delete()
        } else {
          out.parentFile?.mkdirs()
          out.writeText(error + "\n")
        }
      }
    }
  }

  /** The first time: the desk widget, the docs agents read, and a note in ~/CLAUDE.md pointing at them. */
  private fun seed(dir: File) {
    dir.mkdirs()
    val seeded = File(dir, ".seeded")
    try {
      if (!seeded.exists()) {
        copyAsset("owl/defaults/desk.owl", File(dir, "desk.owl"))
        seeded.writeText("Widgets omaxr put here once. Delete one and it stays deleted.\n")
      }
      // The docs follow the app's version every start.
      val docs = File(dir, "docs")
      for (name in app.assets.list("owl/docs").orEmpty()) copyAsset("owl/docs/$name", File(docs, name))
      val examples = File(dir, "examples")
      for (name in app.assets.list("owl/examples").orEmpty()) copyAsset("owl/examples/$name", File(examples, name))
      File(dir, "README.md").writeText(README)
      // Store widgets keep their files under Omalauncher's folder: let it be ours.
      val config = dir.parentFile!!.parentFile!!
      val legacy = File(config, "omalauncher")
      if (!legacy.exists() && java.nio.file.Files.notExists(legacy.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
        runCatching { java.nio.file.Files.createSymbolicLink(legacy.toPath(), java.nio.file.Paths.get("omaxr")) }
            .onFailure { Log.w(TAG, "couldn't link $legacy", it) }
      }
      val claudeMd = File(Workspace.proot.rootfs, "root/CLAUDE.md")
      val old = if (claudeMd.exists()) claudeMd.readText() else ""
      val kept = old.lines().filterNot { it.startsWith("Desk widget: ~/widgets/desk.json") }.joinToString("\n").trimEnd()
      if (!kept.contains(GUEST_DIR)) {
        claudeMd.writeText((if (kept.isEmpty()) "" else "$kept\n\n") + CLAUDE_NOTE)
      } else if (kept != old.trimEnd()) {
        claudeMd.writeText(kept + "\n")
      }
    } catch (e: Exception) {
      Log.w(TAG, "couldn't set up $dir", e)
    }
  }

  private fun copyAsset(path: String, to: File) {
    to.parentFile?.mkdirs()
    app.assets.open(path).use { input -> to.outputStream().use { input.copyTo(it) } }
  }

  private val CLAUDE_NOTE =
      """
      Widgets: every .owl file in $GUEST_DIR is a panel in the user's real room, seen through their Meta
      Quest headset; write one to add a widget, edit it to change it, delete it to remove it. They are
      written in OWL; read $GUEST_DIR/README.md first. A widget's errors are in
      $GUEST_DIR/.errors/<name>.owl.txt.

      """
          .trimIndent()

  private val README =
      """
      # Widgets in the room (omaxr)

      Every `*.owl` file in this folder is a widget: a panel in the user's room, seen through their Meta
      Quest headset. Write a file to add one, edit it and the panel follows within a second, delete it
      to take it away. The user moves and resizes the panels with their hands.

      Widgets are written in OWL, the widget language of Omalauncher. `docs/` is its documentation
      (start with `docs/nodes.md` and `docs/declarations.md`), and `examples/` holds working widgets to
      start from. Those docs are written for a phone launcher; on the headset:

      - `size: 3x4` sets a widget's first size in cells of about 9 cm; the user resizes it afterwards.
      - `cmd("...")`, `stream`, `file` and `http` work as documented: commands run in this Arch system.
      - `android.battery` (the headset's), `android.system`, `android.device`, `android.network`,
        `android.apps` and `android.agents` work. Phone-only sources (calls, sms, airpods, steps,
        location, notifications, media...) answer `{available: false}`.
      - Actions: `terminal("cmd")` opens a terminal tab running it; `url(...)`, `app(...)`,
        `androidApp(...)`, `copy(...)`, `run(...)` and `launcher(...)` (opens the control panel) work.
      - `Terminal` and `Browser` nodes are shown as placeholders for now.
      - Faces, wallpapers, the strip and the keybar are phone things and aren't shown.

      There's no `owl-check` here. Each time a widget file is written it is compiled: a compile error
      goes to `.errors/<name>.owl.txt` within a second or two (no such file means it compiled), and the
      panel shows it too. Problems while it runs (a failing command, a bad value) are added to the same
      file. Where the docs name `~/.config/omalauncher/...` (home layout, style, previews, scripts),
      that's the phone launcher's and doesn't exist here.
      """
          .trimIndent() + "\n"
}
