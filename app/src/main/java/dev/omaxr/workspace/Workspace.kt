package dev.omaxr.workspace

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import dev.omaxr.linux.Bootstrap
import dev.omaxr.linux.Proot
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread

/**
 * Process-wide state: the Linux install, the terminal panels and their tabs, and each tab's shell. It
 * outlives activities, so agents keep running while the immersive activity pauses; [WorkspaceService]
 * keeps the process in the foreground for that.
 */
object Workspace : TerminalSessionClient {
  private const val TAG = "omaxr"
  private val main = Handler(Looper.getMainLooper())

  lateinit var proot: Proot
    private set

  lateinit var bootstrap: Bootstrap
    private set

  private lateinit var app: Context

  enum class Phase { NotInstalled, Installing, Ready, Failed }

  @Volatile
  var phase = Phase.NotInstalled
    private set

  @Volatile
  var status = ""
    private set

  /** A terminal panel in the room: its tabs, each a terminal id, in order, and the one showing. */
  class Tabs(val id: Int) {
    val terminals = mutableListOf<Int>()
    var selected = 0
  }

  /** What a new tab starts with: a plain shell, or one that starts a program in it. */
  enum class TabType(val label: String, val startup: String?) {
    Shell("Shell", null),
    Claude("Claude Code", "claude"),
  }

  private val startups = HashMap<Int, String>()
  /** Startup commands waiting for their shell's first output: a session drops writes until it runs. */
  private val pendingStartups = HashMap<TerminalSession, String>()
  private var startedPanels = false

  /** Every terminal takes the theme's colours again, after [dev.omaxr.theme.Themes] changed them. */
  fun recolor() {
    sessions.values.forEach { it.emulator?.mColors?.reset() }
  }

  /** Every terminal panel, oldest first. Change it only through the functions below. */
  val panels = mutableListOf<Tabs>()
  private val sessions = HashMap<Int, TerminalSession>()
  private var nextTerminal = 1
  private var nextPanel = 1

  /**
   * What a tab has to tell you, least to most urgent. Output: something printed while it was out of
   * sight. Done: Claude Code finished, or a long command did. Waiting: Claude Code needs an answer.
   */
  enum class Alert { None, Output, Done, Waiting }

  private val alerts = HashMap<Int, Alert>()
  private val alertMessages = HashMap<Int, String>()
  private var watcher: Alerts.Watcher? = null

  fun alert(terminal: Int) = alerts[terminal] ?: Alert.None

  fun alertMessage(terminal: Int): String? = alertMessages[terminal]

  /** Showing in some panel right now. */
  private fun visible(terminal: Int) = panels.any { it.selected == terminal }

  private fun setAlert(terminal: Int, alert: Alert, message: String? = null) {
    if (alert == Alert.None) {
      if (alerts.remove(terminal) == null) return
      alertMessages.remove(terminal)
    } else {
      alerts[terminal] = alert
      if (message.isNullOrBlank()) alertMessages.remove(terminal) else alertMessages[terminal] = message
    }
    changed()
  }

  /** You typed into or sent something to [terminal]: whatever it was waiting for has its answer. */
  fun noteInput(terminal: Int) = setAlert(terminal, Alert.None)

  private fun onLinuxEvent(terminal: Int, kind: String, message: String) {
    Log.i(TAG, "terminal $terminal: $kind $message")
    if (sessions[terminal] == null) return // a tab closed since
    when (kind) {
      "waiting" -> {
        // Claude Code also nags after a minute idle at its prompt; the Done mark already says that.
        if (message.contains("waiting for your input", ignoreCase = true)) return
        setAlert(terminal, Alert.Waiting, message.ifBlank { "Claude Code needs you" })
        Alerts.Chime.waiting()
      }
      "done", "finished" -> {
        if (alert(terminal) == Alert.Waiting) setAlert(terminal, Alert.None)
        if (!visible(terminal)) setAlert(terminal, Alert.Done, message.ifBlank { "Claude Code finished" })
        Alerts.Chime.done()
      }
    }
  }

  /** Once Linux is installed: the hooks inside it, and the watch on what they report. */
  private fun startAlerts() {
    if (watcher != null) return
    val w = Alerts.Watcher(proot) { t, kind, message -> main.post { onLinuxEvent(t, kind, message) } }
    watcher = w
    w.start()
    thread(name = "alerts-install") { Alerts.install(app, proot) }
  }

  /** The terminal last touched, where debug input and voice requests go. */
  var active = 0

  /** Called on the main thread whenever [phase], [status], a tab or a session changes. */
  val stateListeners = CopyOnWriteArraySet<() -> Unit>()

  /** Called on the main thread when a panel is added (with the panel it came from) or removed. */
  interface PanelListener {
    fun added(panel: Tabs, from: Tabs?)

    fun removed(panel: Tabs)
  }

  val panelListeners = CopyOnWriteArraySet<PanelListener>()

  /** Called on the main thread when the session's screen changes. */
  val screenListeners = CopyOnWriteArraySet<(TerminalSession) -> Unit>()

  fun init(context: Context) {
    if (::app.isInitialized) return
    app = context.applicationContext
    proot = Proot(app)
    bootstrap = Bootstrap(proot, app.cacheDir)
    phase = if (bootstrap.installed) Phase.Ready else Phase.NotInstalled
    status =
        when {
          !proot.available -> "proot missing from this build: Android shell only"
          phase == Phase.Ready -> "Arch Linux"
          else -> "Android shell · Arch Linux not installed"
        }
    if (phase == Phase.Ready && proot.available) startAlerts()
  }

  fun installLinux() {
    if (phase == Phase.Installing || phase == Phase.Ready || !proot.available) return
    startService()
    phase = Phase.Installing
    update("Starting download…")
    thread(name = "arch-install") {
      try {
        bootstrap.install { line -> update(line) }
        phase = Phase.Ready
        update("Arch Linux")
        main.post { startAlerts() }
        main.post { sessions.keys.toList().forEach { restartSession(it) } }
      } catch (e: Throwable) {
        Log.e(TAG, "install failed", e)
        phase = Phase.Failed
        update("Install failed: ${e.message}")
      }
    }
  }

  private fun changed() = stateListeners.forEach { it() }

  private fun update(line: String) {
    status = line
    main.post { stateListeners.forEach { it() } }
  }

  /** Set by the activity: shows the control panel in front of the user. */
  var openControlPanel: (() -> Unit)? = null

  /** Set by the panel while it is showing; debug builds use it to start voice input over adb. */
  var listenRequest: (() -> Unit)? = null

  /**
   * Sends a prompt to whatever is in the foreground of [terminal]: Claude Code when it is running,
   * otherwise the shell. A paste, so the agent takes multi-line text as one prompt, then Enter.
   * Call on the main thread.
   */
  fun sendPrompt(terminal: Int, text: String) {
    noteInput(terminal)
    val s = session(terminal)
    if (text.isNotEmpty()) s.emulator?.paste(text) ?: s.write(text)
    // Give the app a moment to take the paste before Enter, so Enter isn't read as part of it.
    main.postDelayed({ s.write("\r") }, 120)
  }

  /** Starts Claude Code in [terminal]. Needs Arch Linux and Claude Code installed. */
  fun startClaude(terminal: Int) {
    noteInput(terminal)
    session(terminal).write("claude\r")
  }

  /**
   * Quits Claude Code with Ctrl+C presses: the first clears a half-typed prompt or stops a task, the
   * next two arm and confirm the exit. Any press that reaches the shell only cancels its empty line.
   */
  fun exitClaude(terminal: Int) {
    noteInput(terminal)
    val s = session(terminal)
    for (i in 0 until 3) main.postDelayed({ s.write("\u0003") }, i * 250L)
  }

  /** [terminal]'s shell, started on first use. Call on the main thread. */
  fun session(terminal: Int): TerminalSession = sessions[terminal] ?: startSession(terminal)

  /** The shell if it has started; null otherwise. */
  fun sessionIfStarted(terminal: Int): TerminalSession? = sessions[terminal]

  /** A short tab label: the title the program set (a path for the shell), else "Terminal n". */
  fun title(terminal: Int): String {
    val t = sessions[terminal]?.title?.trim().orEmpty()
    // Arch's bash titles the window user@host:path; the path is the part that tells tabs apart.
    val label = Regex("^[^@\\s]+@[^:\\s]+:(.*)$").find(t)?.groupValues?.get(1)?.trim() ?: t
    return if (label.isEmpty()) "Terminal $terminal" else if (label.length > 22) label.take(21) + "…" else label
  }

  /**
   * One panel the first time the app starts in this process. After that an empty room stays empty
   * (you closed them all): the control panel opens new ones.
   */
  fun ensurePanel() {
    if (startedPanels) return
    startedPanels = true
    if (panels.isEmpty()) newPanel(null)
  }

  /**
   * Runs [command] in a new tab of the panel last used (a new panel if none is open), leaving a shell
   * when it ends: what a widget's terminal("...") does.
   */
  fun openCommand(command: String) {
    val panel = panels.firstOrNull { active in it.terminals } ?: panels.lastOrNull()
    if (panel == null) {
      startedPanels = true
      val p = Tabs(nextPanel++)
      panels += p
      newTab(p, startup = command)
      panelListeners.forEach { it.added(p, null) }
    } else {
      newTab(panel, startup = command)
    }
  }

  /** A new panel with one fresh tab of [type], placed beside [from] (or in front of you) by whoever listens. */
  fun newPanel(from: Tabs?, type: TabType = TabType.Shell): Tabs {
    startedPanels = true
    val panel = Tabs(nextPanel++)
    panels += panel
    newTab(panel, type)
    panelListeners.forEach { it.added(panel, from) }
    return panel
  }

  fun closePanel(panel: Tabs) {
    panel.terminals.forEach {
      sessions.remove(it)?.finishIfRunning()
      alerts.remove(it)
      alertMessages.remove(it)
    }
    panel.terminals.clear()
    panels.remove(panel)
    panelListeners.forEach { it.removed(panel) }
    changed()
  }

  /** Opens a new tab of [type] in [panel] and shows it. Its shell starts when the panel shows it. */
  fun newTab(panel: Tabs, type: TabType = TabType.Shell, startup: String? = type.startup): Int {
    val terminal = nextTerminal++
    startup?.let { startups[terminal] = it }
    panel.terminals += terminal
    panel.selected = terminal
    active = terminal
    changed()
    return terminal
  }

  fun selectTab(panel: Tabs, terminal: Int) {
    if (terminal !in panel.terminals) return
    panel.selected = terminal
    active = terminal
    // Seen now; only an answer clears Waiting.
    if (alert(terminal) != Alert.Waiting) setAlert(terminal, Alert.None)
    changed()
  }

  /** Closes a tab and ends its shell. A panel left with no tabs closes too. */
  fun closeTab(panel: Tabs, terminal: Int) {
    val index = panel.terminals.indexOf(terminal)
    if (index < 0) return
    sessions.remove(terminal)?.finishIfRunning()
    alerts.remove(terminal)
    alertMessages.remove(terminal)
    panel.terminals.removeAt(index)
    when {
      panel.terminals.isNotEmpty() -> {
        if (panel.selected == terminal) panel.selected = panel.terminals[minOf(index, panel.terminals.size - 1)]
        active = panel.selected
        if (alert(panel.selected) != Alert.Waiting) setAlert(panel.selected, Alert.None)
        changed()
      }
      else -> closePanel(panel)
    }
  }

  /** Moves a tab out into a panel of its own, beside the one it was in. */
  fun popOut(panel: Tabs, terminal: Int) {
    if (panel.terminals.size < 2 || terminal !in panel.terminals) return
    val index = panel.terminals.indexOf(terminal)
    panel.terminals.removeAt(index)
    if (panel.selected == terminal) panel.selected = panel.terminals[minOf(index, panel.terminals.size - 1)]
    val alone = Tabs(nextPanel++)
    alone.terminals += terminal
    alone.selected = terminal
    panels += alone
    active = terminal
    panelListeners.forEach { it.added(alone, panel) }
    changed()
  }

  fun restartSession(terminal: Int) {
    sessions.remove(terminal)?.finishIfRunning()
    startSession(terminal)
    changed()
  }

  private fun startSession(terminal: Int): TerminalSession {
    startService()
    val s =
        if (phase == Phase.Ready && proot.available) {
          proot.prepare()
          val argv = proot.argv(listOf("/bin/sh", "-c", Bootstrap.FIRST_RUN_SCRIPT), listOf("OMAXR_TERMINAL=$terminal"))
          TerminalSession(
              argv[0], proot.filesDir.path, argv.toTypedArray(), proot.env().toTypedArray(), 5000, this)
        } else {
          val home = File(app.filesDir, "home").apply { mkdirs() }
          TerminalSession(
              "/system/bin/sh",
              home.path,
              arrayOf("-sh"),
              arrayOf("HOME=${home.path}", "TERM=xterm-256color", "PATH=/system/bin:/system/xbin", "TMPDIR=${app.cacheDir.path}"),
              2000,
              this)
        }
    sessions[terminal] = s
    startups.remove(terminal)?.let { if (phase == Phase.Ready) pendingStartups[s] = it }
    return s
  }

  private fun startService() {
    app.startForegroundService(Intent(app, WorkspaceService::class.java))
  }

  // TerminalSessionClient
  override fun onTextChanged(changedSession: TerminalSession) {
    // The shell is up; anything typed now waits in the terminal until it reads it.
    pendingStartups.remove(changedSession)?.let { changedSession.write("$it\r") }
    screenListeners.forEach { it(changedSession) }
    val terminal = sessions.entries.firstOrNull { it.value === changedSession }?.key ?: return
    if (!visible(terminal) && alert(terminal) == Alert.None) setAlert(terminal, Alert.Output)
  }

  override fun onTitleChanged(changedSession: TerminalSession) {
    main.post { changed() }
  }

  override fun onSessionFinished(finishedSession: TerminalSession) {
    main.post { changed() }
  }

  override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
    val cm = app.getSystemService(android.content.ClipboardManager::class.java)
    cm.setPrimaryClip(android.content.ClipData.newPlainText("terminal", text ?: ""))
  }

  override fun onPasteTextFromClipboard(session: TerminalSession?) {
    val cm = app.getSystemService(android.content.ClipboardManager::class.java)
    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString() ?: return
    session?.emulator?.paste(text)
  }

  override fun onBell(session: TerminalSession) {}

  override fun onColorsChanged(session: TerminalSession) {}

  override fun onTerminalCursorStateChange(state: Boolean) {}

  override fun getTerminalCursorStyle(): Int? = null

  override fun logError(tag: String?, message: String?) {
    Log.e(tag ?: TAG, message ?: "")
  }

  override fun logWarn(tag: String?, message: String?) {
    Log.w(tag ?: TAG, message ?: "")
  }

  override fun logInfo(tag: String?, message: String?) {
    Log.i(tag ?: TAG, message ?: "")
  }

  override fun logDebug(tag: String?, message: String?) {}

  override fun logVerbose(tag: String?, message: String?) {}

  override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
    Log.e(tag ?: TAG, message, e)
  }

  override fun logStackTrace(tag: String?, e: Exception?) {
    Log.e(tag ?: TAG, "error", e)
  }
}
