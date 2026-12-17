package dev.omaxr.workspace

import dev.omaxr.theme.Look
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

/**
 * A terminal panel: a tab bar (each tab its own shell; + adds one, ⧉ opens a new panel, ↗ moves the
 * tab to a panel of its own, × closes it), a status line while something needs saying, the terminal, a row of keys the Quest's on-screen
 * keyboard lacks or hides (Esc, Tab, Ctrl, arrows, Enter, text size), and a prompt bar: speak or type a prompt and send it to
 * Claude Code running in the terminal. Plain Android Views, so the Spatial SDK can render it as a
 * panel in the room.
 */
class TerminalPanel(context: Context, private val tabs: Workspace.Tabs) : LinearLayout(context), TerminalViewClient {
  private val terminal = TerminalView(context, null)
  private val status = TextView(context)
  private val statusRow = LinearLayout(context)
  private val tabStrip = LinearLayout(context)
  private var closeArmed = 0
  /** The panel's ✕: a first tap arms it, a second within 3 s closes every tab. */
  private val closePanel = Button(context)
  private var panelArmed = false
  private var tabsShown = ""
  private val linkBar = LinearLayout(context)
  private val linkText = TextView(context)
  private val linkCopy = Button(context)
  private var link: String? = null
  private val picker = LinePicker(context)
  private val palette = CommandPalette(context)
  private val action = Button(context)
  private var ctrl = false
  private val ctrlKey = Button(context)
  private val claude = Button(context)
  private val exit = Button(context)
  private val prefs = context.getSharedPreferences("terminal", Context.MODE_PRIVATE)
  private var fontSp = prefs.getInt(FONT_KEY, DEFAULT_FONT_SP)
  private val mic = Button(context)
  private val prompt = EditText(context)
  private val sendButton = Button(context)
  private val voice =
      Voice(
          context,
          onPartial = { setPrompt(it) },
          onFinal = { setPrompt(it) },
          onState = { listening, message -> showListening(listening, message) },
      )

  private val onState = { refresh() }
  private val onScreen = { s: TerminalSession -> if (s == terminal.currentSession) terminal.onScreenUpdated() }

  init {
    orientation = VERTICAL
    background = frame(waiting = false)
    setPadding(dp(12), dp(10), dp(12), dp(10))

    val header = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    tabStrip.orientation = HORIZONTAL
    tabStrip.gravity = Gravity.CENTER_VERTICAL
    val tabScroll = HorizontalScrollView(context).apply {
      isHorizontalScrollBarEnabled = false
      addView(tabStrip)
    }
    header.addView(tabScroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    header.addView(smallButton("+") { openPalette("new") }, headerParams())
    header.addView(smallButton("⧉") { Workspace.newPanel(tabs) }, headerParams())
    closePanel.text = "✕"
    styleButton(closePanel)
    closePanel.contentDescription = "Close this panel"
    closePanel.setOnClickListener { onClosePanel() }
    header.addView(closePanel, headerParams())
    addView(header)

    statusRow.orientation = HORIZONTAL
    statusRow.gravity = Gravity.CENTER_VERTICAL
    status.setTextColor(Look.foreground)
    status.textSize = 15f
    statusRow.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    styleButton(action, accent = true)
    action.setOnClickListener { onAction() }
    statusRow.addView(action)
    addView(statusRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

    terminal.setTerminalViewClient(this)
    terminal.setTextSize(sp(fontSp))
    terminal.setTypeface(Typeface.MONOSPACE)
    terminal.isFocusable = true
    terminal.isFocusableInTouchMode = true
    terminal.keepScreenOn = true
    terminal.setBackgroundColor(BACKGROUND)

    linkBar.apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      visibility = GONE
      background = rounded(Look.selected)
      setPadding(dp(10), dp(4), dp(4), dp(4))
    }
    linkText.apply {
      setTextColor(ACCENT)
      textSize = 15f
      isSingleLine = true
      ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
    }
    linkBar.addView(linkText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    linkBar.addView(smallButton("Open") { openLink() }, headerParams())
    linkCopy.text = "Copy"
    styleButton(linkCopy)
    linkCopy.setOnClickListener { link?.let { copy(it); linkCopy.text = "Copied" } }
    linkBar.addView(linkCopy, headerParams())
    linkBar.addView(smallButton("✕") { hideLink() }, headerParams())
    addView(linkBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

    // The line picker covers the terminal while you choose what to copy.
    val screen = android.widget.FrameLayout(context)
    screen.addView(terminal, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    picker.visibility = GONE
    picker.onCopy = { text -> copy(text) }
    picker.onToPrompt = { text -> appendToPrompt(text) }
    picker.onClose = { terminal.requestFocus() }
    screen.addView(picker, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    palette.visibility = GONE
    palette.onClose = { terminal.requestFocus() }
    screen.addView(palette, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    addView(screen, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })

    val keys = LinearLayout(context).apply { orientation = HORIZONTAL }
    fun key(label: String, onClick: () -> Unit) =
        Button(context).apply {
          text = label
          styleButton(this)
          setOnClickListener { onClick(); terminal.requestFocus() }
          keys.addView(this, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(6), dp(3), 0) })
        }
    key("⌘") { openPalette() }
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
    key("Enter") { send(KeyEvent.KEYCODE_ENTER) }
    key("Copy") { openPicker() }
    key("Paste") { paste() }
    key("A−") { setFont(fontSp - 1) }
    key("A+") { setFont(fontSp + 1) }
    key("⌨") { showKeyboard() }
    addView(keys)

    val bar = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    fun barParams(weight: Float = 0f) =
        LayoutParams(if (weight > 0f) 0 else LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, weight).apply {
          setMargins(dp(3), dp(8), dp(3), 0)
        }
    claude.text = "Claude"
    styleButton(claude)
    claude.setOnClickListener { Workspace.startClaude(tabs.selected); terminal.requestFocus() }
    bar.addView(claude, barParams())
    exit.text = "Exit"
    styleButton(exit)
    exit.setOnClickListener { Workspace.exitClaude(tabs.selected); terminal.requestFocus() }
    bar.addView(exit, barParams())
    mic.text = MIC
    styleButton(mic)
    mic.textSize = 20f
    mic.setOnClickListener { onMic() }
    bar.addView(mic, barParams())
    prompt.apply {
      hint = IDLE_HINT
      textSize = 18f
      setTextColor(Look.foreground)
      setHintTextColor(Look.muted)
      background = rounded(Look.surface)
      setPadding(dp(12), dp(10), dp(12), dp(10))
      maxLines = 3
      imeOptions = EditorInfo.IME_ACTION_SEND
      setRawInputType(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES)
      setOnEditorActionListener { _, id, _ -> (id == EditorInfo.IME_ACTION_SEND).also { if (it) submit() } }
    }
    bar.addView(prompt, barParams(1f))
    sendButton.text = "Send"
    styleButton(sendButton, accent = true)
    sendButton.setOnClickListener { submit() }
    bar.addView(sendButton, barParams())
    addView(bar)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    Workspace.stateListeners += onState
    Workspace.screenListeners += onScreen
    claimVoice()
    attach()
    refresh()
  }

  override fun onDetachedFromWindow() {
    Workspace.stateListeners -= onState
    Workspace.screenListeners -= onScreen
    if (Workspace.listenRequest == listen) Workspace.listenRequest = null
    voice.destroy()
    super.onDetachedFromWindow()
  }

  private val listen = { onMic() }

  /** Voice requests over adb go to the panel last touched. */
  private fun claimVoice() {
    Workspace.listenRequest = listen
  }

  override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
      Workspace.active = tabs.selected
      claimVoice()
    }
    return false
  }

  private fun attach() {
    if (tabs.terminals.isEmpty()) return // closing: the activity is about to remove this panel
    val session = Workspace.session(tabs.selected)
    if (terminal.currentSession != session) terminal.attachSession(session)
    terminal.requestFocus()
  }

  private fun refresh() {
    if (tabs.terminals.isEmpty()) return
    attach()
    renderTabs()
    val exited = Workspace.sessionIfStarted(tabs.selected)?.isRunning == false
    when {
      exited -> action.show("Restart")
      Workspace.phase == Workspace.Phase.NotInstalled && Workspace.proot.available -> action.show("Install Arch Linux")
      Workspace.phase == Workspace.Phase.Failed -> action.show("Retry install")
      else -> action.visibility = GONE
    }
    // Once Linux is ready the status line only takes room when there is something to say.
    val waiting = Workspace.alert(tabs.selected) == Workspace.Alert.Waiting
    val quiet = Workspace.phase == Workspace.Phase.Ready && !exited && !waiting
    status.text =
        when {
          exited -> "Shell exited"
          waiting -> Workspace.alertMessage(tabs.selected) ?: "Claude Code needs you"
          else -> Workspace.status
        }
    status.setTextColor(if (waiting) WAITING else Look.foreground)
    statusRow.visibility = if (quiet) GONE else VISIBLE
    // A panel with any tab waiting on you stands out from across the room.
    background = frame(tabs.terminals.any { Workspace.alert(it) == Workspace.Alert.Waiting })
    val ready = if (Workspace.phase == Workspace.Phase.Ready) VISIBLE else GONE
    claude.visibility = ready
    exit.visibility = ready
  }

  private fun onMic() {
    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
      val activity = context.findActivity()
      if (activity != null) activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
      prompt.hint = "Allow the microphone, then tap $MIC again"
      return
    }
    voice.toggle()
  }

  private fun setPrompt(text: String) {
    prompt.setText(text)
    prompt.setSelection(text.length)
  }

  private fun showListening(listening: Boolean, message: String?) {
    mic.text = if (listening) "■" else MIC
    mic.background = rounded(if (listening) Look.danger else KEY_BACKGROUND)
    prompt.hint = message ?: if (listening) "Listening…" else IDLE_HINT
  }

  private fun submit() {
    val text = prompt.text.toString().trim()
    if (text.isEmpty()) return
    if (voice.listening) voice.stop()
    Workspace.sendPrompt(tabs.selected, text)
    prompt.setText("")
    terminal.requestFocus()
  }

  private tailrec fun Context.findActivity(): Activity? =
      when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
      }

  private fun Button.show(label: String) {
    text = label
    visibility = VISIBLE
  }

  private fun renderTabs() {
    // Programs retitle the window often (Claude Code animates its title): rebuild only on a change.
    val shown = tabs.terminals.joinToString("|") { "$it ${Workspace.title(it)} ${Workspace.alert(it)}" } + " ${tabs.selected} $closeArmed"
    if (shown == tabsShown) return
    tabsShown = shown
    tabStrip.removeAllViews()
    for (t in tabs.terminals) {
      val selected = t == tabs.selected
      val alert = Workspace.alert(t)
      val mark =
          when (alert) {
            Workspace.Alert.Waiting -> "● "
            Workspace.Alert.Done -> "✓ "
            Workspace.Alert.Output -> "• "
            Workspace.Alert.None -> ""
          }
      val tab = smallButton(mark + Workspace.title(t)) { Workspace.selectTab(tabs, t) }
      tab.setTextColor(
          when (alert) {
            Workspace.Alert.Waiting -> Look.onAccent
            Workspace.Alert.Done -> DONE
            Workspace.Alert.Output -> ACCENT
            Workspace.Alert.None -> if (selected) Look.foreground else Look.muted
          })
      tab.background =
          rounded(
              when {
                alert == Workspace.Alert.Waiting -> WAITING
                selected -> Look.border
                else -> Look.surface
              })
      tabStrip.addView(tab, headerParams())
      if (!selected) continue
      if (tabs.terminals.size > 1) tabStrip.addView(smallButton("↗") { Workspace.popOut(tabs, t) }, headerParams())
      val armed = closeArmed == t
      val close = smallButton(if (armed) "Close?" else "×") { onClose(t) }
      if (armed) close.background = rounded(Look.danger)
      tabStrip.addView(close, headerParams())
    }
  }

  /** The first tap arms, the second (within a few seconds) closes: closing ends the tab's shell. */
  private fun onClose(t: Int) {
    if (closeArmed == t) {
      closeArmed = 0
      Workspace.closeTab(tabs, t)
      return
    }
    closeArmed = t
    renderTabs()
    postDelayed({ if (closeArmed == t) { closeArmed = 0; renderTabs() } }, 3000)
  }

  private fun onClosePanel() {
    if (panelArmed) {
      Workspace.closePanel(tabs)
      return
    }
    panelArmed = true
    val n = tabs.terminals.size
    closePanel.text = if (n == 1) "Close?" else "Close $n tabs?"
    closePanel.background = rounded(Look.danger)
    closePanel.setTextColor(Look.onAccent)
    postDelayed({
      if (panelArmed) {
        panelArmed = false
        closePanel.text = "✕"
        styleButton(closePanel)
      }
    }, 3000)
  }

  private fun smallButton(label: String, onClick: () -> Unit) =
      Button(context).apply {
        text = label
        styleButton(this)
        setOnClickListener {
          Workspace.active = tabs.selected
          onClick()
        }
      }

  private fun headerParams() =
      LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(3), 0, dp(3), 0) }

  private fun onAction() {
    when {
      Workspace.sessionIfStarted(tabs.selected)?.isRunning == false -> Workspace.restartSession(tabs.selected)
      Workspace.phase == Workspace.Phase.NotInstalled || Workspace.phase == Workspace.Phase.Failed -> Workspace.installLinux()
    }
    refresh()
  }

  private fun openPalette(query: String = "") {
    hideLink()
    picker.visibility = GONE
    palette.show(commands(), query)
  }

  /** Sends bytes to the tab as typed keys would. */
  private fun type(text: String) {
    Workspace.noteInput(tabs.selected)
    Workspace.session(tabs.selected).write(text)
  }

  private fun scrollBy(pages: Int) {
    val emulator = terminal.currentSession?.emulator ?: return
    val top = terminal.topRow + pages * (emulator.mRows - 1)
    terminal.topRow = top.coerceIn(-emulator.screen.activeTranscriptRows, 0)
    terminal.invalidate()
  }

  private fun commands(): List<CommandPalette.Command> {
    val t = tabs.selected
    val c = mutableListOf<CommandPalette.Command>()
    fun add(group: String, label: String, hint: String = "", run: () -> Unit) = c.add(CommandPalette.Command(group, label, hint, run))
    for (type in Workspace.TabType.entries) add("New", "${type.label} tab", "in this panel") { Workspace.newTab(tabs, type) }
    for (type in Workspace.TabType.entries) add("New", "${type.label} panel", "beside this one") { Workspace.newPanel(tabs, type) }
    add("Claude Code", "Start Claude Code", "claude") { Workspace.startClaude(t) }
    add("Claude Code", "Exit Claude Code", "Ctrl+C ×3") { Workspace.exitClaude(t) }
    add("Claude Code", "Switch mode", "Shift+Tab: ask · accept edits · plan") { type("\u001b[Z") }
    add("Claude Code", "Rewind to an earlier message", "Esc Esc") {
      type("\u001b")
      postDelayed({ type("\u001b") }, 120)
    }
    add("Claude Code", "Clear the conversation", "/clear") { Workspace.sendPrompt(t, "/clear") }
    add("Claude Code", "Compact the conversation", "/compact") { Workspace.sendPrompt(t, "/compact") }
    add("Claude Code", "Resume an earlier conversation", "/resume") { Workspace.sendPrompt(t, "/resume") }
    add("Terminal", "Stop what's running", "Ctrl+C") { type("\u0003") }
    add("Terminal", "Clear the screen", "Ctrl+L") { type("\u000c") }
    add("Terminal", "Scroll up a page") { scrollBy(-1) }
    add("Terminal", "Scroll down a page") { scrollBy(1) }
    add("Terminal", "Jump to the bottom") {
      terminal.topRow = 0
      terminal.invalidate()
    }
    add("Terminal", "Copy lines…") { openPicker() }
    add("Terminal", "Paste") { paste() }
    add("Terminal", "Bigger text", "now ${fontSp}sp") { setFont(fontSp + 1) }
    add("Terminal", "Smaller text", "now ${fontSp}sp") { setFont(fontSp - 1) }
    add("Tab", "Restart this tab's shell") { Workspace.restartSession(t) }
    if (tabs.terminals.size > 1) add("Tab", "Move this tab to its own panel") { Workspace.popOut(tabs, t) }
    add("Tab", "Close this tab", "ends its shell") { Workspace.closeTab(tabs, t) }
    add("App", "Open the control panel", "☰ on the left controller or palm") { Workspace.openControlPanel?.invoke() }
    return c
  }

  /** If the tap is on a link, offers to open or copy it and returns true. */
  private fun linkAt(e: MotionEvent): Boolean {
    val emulator = terminal.currentSession?.emulator ?: return false
    val (column, row) = terminal.getColumnAndRow(e, true).let { it[0] to it[1] }
    val url = Links.at(emulator.screen, emulator.mColumns, column, row) ?: return false
    link = url
    linkText.text = url
    linkCopy.text = "Copy"
    linkBar.visibility = VISIBLE
    return true
  }

  private fun hideLink() {
    link = null
    linkBar.visibility = GONE
    terminal.requestFocus()
  }

  /** In the system browser: it handles sign-ins, and reaches servers running in Linux on localhost. */
  private fun openLink() {
    val url = link ?: return
    try {
      context.startActivity(
          android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
              .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
      hideLink()
    } catch (e: Exception) {
      linkText.text = "No app opens this link · Copy it instead"
    }
  }

  private fun copy(text: String) {
    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
    cm.setPrimaryClip(android.content.ClipData.newPlainText("terminal", text))
  }

  private fun paste() {
    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: return
    if (text.isEmpty()) return
    Workspace.noteInput(tabs.selected)
    terminal.currentSession?.emulator?.paste(text)
  }

  private fun openPicker() {
    val emulator = terminal.currentSession?.emulator ?: return
    hideLink()
    palette.visibility = GONE
    picker.show(emulator.screen.transcriptTextWithFullLinesJoined, fontSp.toFloat())
  }

  private fun appendToPrompt(text: String) {
    val current = prompt.text.toString()
    setPrompt(if (current.isBlank()) text else current.trimEnd() + "\n" + text)
    prompt.requestFocus()
  }

  /** Smaller text fits more lines and columns; the size is kept for next time. */
  private fun setFont(size: Int) {
    fontSp = size.coerceIn(MIN_FONT_SP, MAX_FONT_SP)
    prefs.edit().putInt(FONT_KEY, fontSp).apply()
    terminal.setTextSize(sp(fontSp))
  }

  private fun refreshCtrl() {
    ctrlKey.setTextColor(if (ctrl) ACCENT else KEY_TEXT)
  }

  private fun send(keyCode: Int) {
    Workspace.noteInput(tabs.selected)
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
    b.setTextColor(if (accent) Look.onAccent else KEY_TEXT)
    b.background = rounded(if (accent) ACCENT else KEY_BACKGROUND)
    b.stateListAnimator = null
    b.isSingleLine = true
    b.minWidth = 0
    b.minimumWidth = 0
    b.setPadding(dp(8), dp(6), dp(8), dp(6))
    (b.layoutParams as? MarginLayoutParams)?.setMargins(dp(3), dp(3), dp(3), dp(3))
  }

  /** The panel's background, outlined while one of its tabs waits on you. */
  private fun frame(waiting: Boolean) =
      android.graphics.drawable.GradientDrawable().apply {
        setColor(BACKGROUND)
        if (waiting) setStroke(dp(5), WAITING)
      }

  private fun rounded(color: Int) =
      android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
      }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

  private fun sp(v: Int) = (v * resources.displayMetrics.scaledDensity).toInt()

  companion object {
    private val BACKGROUND get() = Look.background
    private val ACCENT get() = Look.accent
    private val KEY_TEXT get() = Look.foreground
    private val KEY_BACKGROUND get() = Look.surface
    private val WAITING get() = Look.attention
    private val DONE get() = Look.good
    private const val FONT_KEY = "font_sp"
    private const val DEFAULT_FONT_SP = 15
    private const val MIN_FONT_SP = 8
    private const val MAX_FONT_SP = 32
    private const val MIC = "🎙"
    private const val IDLE_HINT = "Ask Claude… type, or tap 🎙 and speak"
  }

  // TerminalViewClient
  override fun onScale(scale: Float): Float = 1f

  override fun onSingleTapUp(e: MotionEvent?) {
    if (e != null && linkAt(e)) return
    showKeyboard()
  }

  override fun shouldBackButtonBeMappedToEscape() = false

  override fun shouldEnforceCharBasedInput() = true

  override fun shouldUseCtrlSpaceWorkaround() = false

  override fun isTerminalViewSelected() = true

  override fun copyModeChanged(copyMode: Boolean) {}

  override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean {
    Workspace.noteInput(tabs.selected)
    return false
  }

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

  override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
    Workspace.noteInput(tabs.selected)
    return false
  }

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
