package dev.omaxr.workspace

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The app's control panel, opened from ☰ on the left controller or the left-palm menu wherever you
 * are: start terminals (also after closing them all), find panels and bring them to you, put the
 * desk widget back. The place for an app launcher, widgets and settings as they arrive.
 */
class ControlPanel(context: Context, private val actions: Actions) : LinearLayout(context) {
  /** What the panel asks the activity to do in the room. */
  interface Actions {
    fun newTerminal(type: Workspace.TabType)

    fun bringHere(panel: Workspace.Tabs)

    fun bringWidgetHere()

    fun widgetToDesk()

    fun arrange()

    fun closeControlPanel()
  }

  private val status = TextView(context)
  private val body = LinearLayout(context).apply { orientation = VERTICAL }
  private val onState = { render() }
  private val closeArmed = HashSet<Int>()
  private var shown = ""

  init {
    orientation = VERTICAL
    background =
        GradientDrawable().apply {
          cornerRadius = dp(20).toFloat()
          // Opaque: a translucent panel lets whatever stands behind it show through the text.
          setColor(Color.rgb(16, 16, 22))
          setStroke(dp(1), Color.argb(110, 120, 200, 255))
        }
    setPadding(dp(18), dp(14), dp(18), dp(14))
    val header = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    header.addView(
        TextView(context).apply {
          text = "omaxr"
          textSize = 22f
          typeface = Typeface.DEFAULT_BOLD
          setTextColor(Color.WHITE)
        })
    status.apply {
      textSize = 14f
      setTextColor(Color.rgb(150, 156, 172))
      setPadding(dp(12), 0, 0, 0)
      isSingleLine = true
      ellipsize = android.text.TextUtils.TruncateAt.END
    }
    header.addView(status, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    header.addView(button("✕") { actions.closeControlPanel() })
    addView(header)
    val scroll = ScrollView(context)
    scroll.addView(body)
    addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
    render()
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    Workspace.stateListeners += onState
    render()
  }

  override fun onDetachedFromWindow() {
    Workspace.stateListeners -= onState
    super.onDetachedFromWindow()
  }

  fun render() {
    // Titles change often while programs run; rebuild only when what's shown would change.
    val now =
        "${Workspace.status} ${Workspace.phase} $closeArmed " +
            Workspace.panels.joinToString("|") { p -> p.terminals.joinToString(",") { "${Workspace.title(it)} ${Workspace.alert(it)}" } }
    if (now == shown) return
    shown = now
    status.text = Workspace.status
    body.removeAllViews()

    section("New terminal")
    row(*Workspace.TabType.entries.map { type -> button(type.label, accent = true) { actions.newTerminal(type) } }.toTypedArray())
    if (Workspace.phase == Workspace.Phase.NotInstalled && Workspace.proot.available) {
      row(button("Install Arch Linux") { Workspace.installLinux() })
    }

    section("Open terminals")
    if (Workspace.panels.isEmpty()) {
      body.addView(note("None open. Start one above."))
    }
    for (panel in Workspace.panels) {
      val needsYou = panel.terminals.any { Workspace.alert(it) == Workspace.Alert.Waiting }
      val count = panel.terminals.size
      val tabs = "${if (count == 1) "1 tab" else "$count tabs"}: " + panel.terminals.joinToString(" · ") { Workspace.title(it) }
      val label =
          TextView(context).apply {
            text = (if (needsYou) "● " else "") + tabs
            textSize = 15f
            setTextColor(if (needsYou) Color.rgb(240, 150, 50) else Color.rgb(220, 226, 240))
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
          }
      val armed = panel.id in closeArmed
      val close =
          button(if (armed) "Close?" else "Close") {
            if (panel.id in closeArmed) {
              closeArmed -= panel.id
              Workspace.closePanel(panel)
            } else {
              closeArmed += panel.id
              render()
              postDelayed({ if (closeArmed.remove(panel.id)) render() }, 3000)
            }
          }
      if (armed) close.background = rounded(Color.rgb(200, 60, 70))
      val line = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(3), 0, dp(3))
      }
      line.addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
      line.addView(button("Bring here") { actions.bringHere(panel) }, buttonParams())
      line.addView(close, buttonParams())
      body.addView(line)
    }

    section("Desk widget")
    row(button("Bring here") { actions.bringWidgetHere() }, button("Put on desk") { actions.widgetToDesk() })

    section("Layout")
    row(button("Arrange everything in front of me") { actions.arrange() })
  }

  private fun section(title: String) {
    body.addView(
        TextView(context).apply {
          text = title.uppercase()
          textSize = 12f
          letterSpacing = 0.08f
          setTextColor(Color.rgb(120, 200, 255))
          setPadding(0, dp(12), 0, dp(4))
        })
  }

  private fun note(text: String) =
      TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(Color.rgb(140, 146, 162))
      }

  private fun row(vararg views: View) {
    val line = LinearLayout(context).apply { orientation = HORIZONTAL }
    views.forEach { line.addView(it, buttonParams()) }
    body.addView(line)
  }

  private fun button(label: String, accent: Boolean = false, onClick: () -> Unit) =
      Button(context).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        isSingleLine = true
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        stateListAnimator = null
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setTextColor(if (accent) Color.rgb(10, 20, 30) else Color.rgb(220, 226, 240))
        background = rounded(if (accent) Color.rgb(120, 200, 255) else Color.rgb(44, 46, 58))
        setOnClickListener { onClick() }
      }

  private fun buttonParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }

  private fun rounded(color: Int) =
      GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
      }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
