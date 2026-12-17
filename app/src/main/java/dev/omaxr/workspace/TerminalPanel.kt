package dev.omaxr.workspace

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * The terminal panel: a status line with actions, the terminal, and a row of keys the Quest's
 * on-screen keyboard lacks (Esc, Tab, Ctrl, arrows). Plain Android Views, so the Spatial SDK can
 * render it as a panel in the room.
 */
class TerminalPanel(context: Context) : LinearLayout(context), TerminalViewClient {
  private val terminal = TerminalView(context, null)
  private val status = TextView(context)
  private val action = Button(context)
  private var ctrl = false
  private val ctrlKey = Button(context)

  private val onState = { refresh() }
  private val onScreen = { s: TerminalSession -> if (s == terminal.currentSession) terminal.onScreenUpdated() }

  init {
    orientation = VERTICAL
    setBackgroundColor(BACKGROUND)
    setPadding(dp(12), dp(10), dp(12), dp(10))

    val header = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    status.setTextColor(Color.rgb(200, 210, 230))
    status.textSize = 16f
    header.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    styleButton(action, accent = true)
    action.setOnClickListener { onAction() }
    header.addView(action)
    addView(header)

    terminal.setTerminalViewClient(this)
    terminal.setTextSize(sp(20))
    terminal.setTypeface(Typeface.MONOSPACE)
    terminal.isFocusable = true
    terminal.isFocusableInTouchMode = true
    terminal.keepScreenOn = true
    terminal.setBackgroundColor(BACKGROUND)
    addView(terminal, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })

    val keys = LinearLayout(context).apply { orientation = HORIZONTAL }
    fun key(label: String, onClick: () -> Unit) =
        Button(context).apply {
          text = label
          styleButton(this)
          setOnClickListener { onClick(); terminal.requestFocus() }
          keys.addView(this, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) })
        }
    key("Esc") { send(KeyEvent.KEYCODE_ESCAPE) }
    key("Tab") { send(KeyEvent.KEYCODE_TAB) }
    ctrlKey.apply {
      text = "Ctrl"
      styleButton(this)
      setOnClickListener { ctrl = !ctrl; refreshCtrl(); terminal.requestFocus() }
      keys.addView(this, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) })
    }
    key("←") { send(KeyEvent.KEYCODE_DPAD_LEFT) }
    key("↓") { send(KeyEvent.KEYCODE_DPAD_DOWN) }
    key("↑") { send(KeyEvent.KEYCODE_DPAD_UP) }
    key("→") { send(KeyEvent.KEYCODE_DPAD_RIGHT) }
    key("⌨") { showKeyboard() }
    addView(keys)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    Workspace.stateListeners += onState
    Workspace.screenListeners += onScreen
    attach()
    refresh()
  }

  override fun onDetachedFromWindow() {
    Workspace.stateListeners -= onState
    Workspace.screenListeners -= onScreen
    super.onDetachedFromWindow()
  }

  private fun attach() {
    val session = Workspace.sessionOrStart()
    if (terminal.currentSession != session) terminal.attachSession(session)
    terminal.requestFocus()
  }

  private fun refresh() {
    status.text = Workspace.status
    attach()
    when {
      Workspace.session?.isRunning == false -> action.show("Restart")
      Workspace.phase == Workspace.Phase.NotInstalled && Workspace.proot.available -> action.show("Install Arch Linux")
      Workspace.phase == Workspace.Phase.Failed -> action.show("Retry install")
      else -> action.visibility = GONE
    }
  }

  private fun Button.show(label: String) {
    text = label
    visibility = VISIBLE
  }

  private fun onAction() {
    when {
      Workspace.session?.isRunning == false -> Workspace.restartSession()
      Workspace.phase == Workspace.Phase.NotInstalled || Workspace.phase == Workspace.Phase.Failed -> Workspace.installLinux()
    }
    refresh()
  }

  private fun refreshCtrl() {
    ctrlKey.setTextColor(if (ctrl) ACCENT else KEY_TEXT)
  }

  private fun send(keyCode: Int) {
    terminal.onKeyDown(keyCode, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
    terminal.onKeyUp(keyCode, KeyEvent(KeyEvent.ACTION_UP, keyCode))
  }

  private fun showKeyboard() {
    terminal.requestFocus()
    context.getSystemService(InputMethodManager::class.java).showSoftInput(terminal, InputMethodManager.SHOW_IMPLICIT)
  }

  private fun styleButton(b: Button, accent: Boolean = false) {
    b.isAllCaps = false
    b.textSize = 16f
    b.setTextColor(if (accent) Color.rgb(10, 20, 30) else KEY_TEXT)
    b.background =
        android.graphics.drawable.GradientDrawable().apply {
          cornerRadius = dp(8).toFloat()
          setColor(if (accent) ACCENT else Color.rgb(44, 46, 58))
        }
    b.stateListAnimator = null
    b.setPadding(dp(14), dp(6), dp(14), dp(6))
    (b.layoutParams as? MarginLayoutParams)?.setMargins(dp(3), dp(3), dp(3), dp(3))
  }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

  private fun sp(v: Int) = (v * resources.displayMetrics.scaledDensity).toInt()

  companion object {
    private val BACKGROUND = Color.rgb(18, 18, 24)
    private val ACCENT = Color.rgb(120, 200, 255)
    private val KEY_TEXT = Color.rgb(220, 226, 240)
  }

  // TerminalViewClient
  override fun onScale(scale: Float): Float = 1f

  override fun onSingleTapUp(e: MotionEvent?) = showKeyboard()

  override fun shouldBackButtonBeMappedToEscape() = false

  override fun shouldEnforceCharBasedInput() = true

  override fun shouldUseCtrlSpaceWorkaround() = false

  override fun isTerminalViewSelected() = true

  override fun copyModeChanged(copyMode: Boolean) {}

  override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false

  override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false

  override fun onLongPress(event: MotionEvent?) = false

  override fun readControlKey(): Boolean {
    val down = ctrl
    if (down) {
      ctrl = false
      post { refreshCtrl() }
    }
    return down
  }

  override fun readAltKey() = false

  override fun readShiftKey() = false

  override fun readFnKey() = false

  override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?) = false

  override fun onEmulatorSet() {}

  override fun logError(tag: String?, message: String?) = Workspace.logError(tag, message)

  override fun logWarn(tag: String?, message: String?) = Workspace.logWarn(tag, message)

  override fun logInfo(tag: String?, message: String?) = Workspace.logInfo(tag, message)

  override fun logDebug(tag: String?, message: String?) {}

  override fun logVerbose(tag: String?, message: String?) {}

  override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) =
      Workspace.logStackTraceWithMessage(tag, message, e)

  override fun logStackTrace(tag: String?, e: Exception?) = Workspace.logStackTrace(tag, e)
}
