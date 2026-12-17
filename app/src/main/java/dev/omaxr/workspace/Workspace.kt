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
 * Process-wide state: the Linux install and the terminal session. It outlives activities, so an agent
 * keeps running while the immersive activity pauses; [WorkspaceService] keeps the process in the
 * foreground for that.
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

  var session: TerminalSession? = null
    private set

  /** Called on the main thread whenever [phase], [status] or the session changes. */
  val stateListeners = CopyOnWriteArraySet<() -> Unit>()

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
        main.post { restartSession() }
      } catch (e: Throwable) {
        Log.e(TAG, "install failed", e)
        phase = Phase.Failed
        update("Install failed: ${e.message}")
      }
    }
  }

  private fun update(line: String) {
    status = line
    main.post { stateListeners.forEach { it() } }
  }

  /** Set by the panel while it is showing; debug builds use it to start voice input over adb. */
  var listenRequest: (() -> Unit)? = null

  /**
   * Sends a prompt to whatever is in the foreground of the terminal: Claude Code when it is running,
   * otherwise the shell. A paste, so the agent takes multi-line text as one prompt, then Enter.
   * Call on the main thread.
   */
  fun sendPrompt(text: String) {
    val s = sessionOrStart()
    if (text.isNotEmpty()) s.emulator?.paste(text) ?: s.write(text)
    // Give the app a moment to take the paste before Enter, so Enter isn't read as part of it.
    main.postDelayed({ s.write("\r") }, 120)
  }

  /** Starts Claude Code in the terminal. Needs Arch Linux and Claude Code installed. */
  fun startClaude() {
    sessionOrStart().write("claude\r")
  }

  /**
   * Quits Claude Code with Ctrl+C presses: the first clears a half-typed prompt or stops a task, the
   * next two arm and confirm the exit. Any press that reaches the shell only cancels its empty line.
   */
  fun exitClaude() {
    val s = sessionOrStart()
    for (i in 0 until 3) main.postDelayed({ s.write("\u0003") }, i * 250L)
  }

  /** The session, started on first use. Call on the main thread. */
  fun sessionOrStart(): TerminalSession = session ?: startSession()

  fun restartSession() {
    session?.finishIfRunning()
    session = null
    startSession()
    stateListeners.forEach { it() }
  }

  private fun startSession(): TerminalSession {
    startService()
    val s =
        if (phase == Phase.Ready && proot.available) {
          proot.prepare()
          val argv = proot.argv(listOf("/bin/sh", "-c", Bootstrap.FIRST_RUN_SCRIPT))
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
    session = s
    return s
  }

  private fun startService() {
    app.startForegroundService(Intent(app, WorkspaceService::class.java))
  }

  // TerminalSessionClient
  override fun onTextChanged(changedSession: TerminalSession) {
    screenListeners.forEach { it(changedSession) }
  }

  override fun onTitleChanged(changedSession: TerminalSession) {}

  override fun onSessionFinished(finishedSession: TerminalSession) {
    if (finishedSession == session) update("Shell exited · tap Restart")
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
