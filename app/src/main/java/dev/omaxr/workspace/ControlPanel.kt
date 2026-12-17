package dev.omaxr.workspace

import dev.omaxr.theme.Look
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
import dev.omaxr.owl.OwlWidgets
import dev.omaxr.theme.Themes
import java.io.File

/**
 * The app's control panel, opened from ☰ on the left controller or the left-palm menu wherever you
 * are: start terminals (also after closing them all), find panels and widgets and bring them to you,
 * and pick the theme. The place for an app launcher and settings as they arrive.
 */
class ControlPanel(context: Context, private val actions: Actions) : LinearLayout(context) {
  /** What the panel asks the activity to do in the room. */
  interface Actions {
    fun newTerminal(type: Workspace.TabType)

    fun bringHere(panel: Workspace.Tabs)

    fun bringWidgetHere(file: File)

    /** Moves a widget's file aside, into .removed/, which takes its panel away. */
    fun removeWidget(file: File)

    fun widgetsToDesk()

    fun openGallery()

    fun setTheme(name: String)

    fun arrange()

    fun closeControlPanel()
  }

  private val status = TextView(context)
  private val body = LinearLayout(context).apply { orientation = VERTICAL }
  private val onState = { render() }
  private val closeArmed = HashSet<Int>()
  private val removeArmed = HashSet<String>()
  private val onWidgets =
      object : OwlWidgets.Listener {
        override fun added(file: File) = render()

        override fun removed(file: File) = render()

        override fun changed(file: File) {}
      }
  private var shown = ""

  init {
    orientation = VERTICAL
    background =
        GradientDrawable().apply {
          cornerRadius = dp(20).toFloat()
          // Opaque: a translucent panel lets whatever stands behind it show through the text.
          setColor(Look.background)
          setStroke(dp(1), Look.alpha(Look.accent, 110))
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
          setTextColor(Look.foreground)
        })
    status.apply {
      textSize = 14f
      setTextColor(Look.muted)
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
    OwlWidgets.listeners += onWidgets
    render()
  }

  override fun onDetachedFromWindow() {
    Workspace.stateListeners -= onState
    OwlWidgets.listeners -= onWidgets
    super.onDetachedFromWindow()
  }

  fun render() {
    // Titles change often while programs run; rebuild only when what's shown would change.
    val now =
        "${Workspace.status} ${Workspace.phase} $closeArmed $removeArmed ${Themes.current} ${OwlWidgets.files.keys} " +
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
            setTextColor(if (needsYou) Look.attention else Look.foreground)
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
      if (armed) close.background = rounded(Look.danger)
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

    section("Widgets")
    row(button("Browse the widget gallery", accent = true) { actions.openGallery() })
    if (OwlWidgets.files.isEmpty()) {
      body.addView(note(if (Workspace.phase == Workspace.Phase.Ready) "None yet. Add one from the gallery, or ask Claude Code: every .owl file in ${OwlWidgets.GUEST_DIR} is a widget." else "Widgets arrive with Arch Linux."))
    }
    for ((name, file) in OwlWidgets.files) {
      val armed = name in removeArmed
      val remove =
          button(if (armed) "Remove?" else "Remove") {
            if (removeArmed.remove(name)) {
              actions.removeWidget(file)
            } else {
              removeArmed += name
              render()
              postDelayed({ if (removeArmed.remove(name)) render() }, 3000)
            }
          }
      if (armed) remove.background = rounded(Look.danger)
      val line = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(3), 0, dp(3))
      }
      line.addView(
          TextView(context).apply {
            text = name.removeSuffix(".owl")
            textSize = 15f
            setTextColor(Look.foreground)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
          },
          LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
      line.addView(button("Bring here") { actions.bringWidgetHere(file) }, buttonParams())
      line.addView(remove, buttonParams())
      body.addView(line)
    }
    if (OwlWidgets.files.isNotEmpty()) row(button("Put widgets on the desk") { actions.widgetsToDesk() })

    section("Theme")
    val themes = Themes.names(context)
    fun step(by: Int) = themes.getOrNull((themes.indexOf(Themes.current) + by + themes.size) % themes.size.coerceAtLeast(1))
    val themeLine = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }
    themeLine.addView(button("◀") { step(-1)?.let(actions::setTheme) }, buttonParams())
    themeLine.addView(
        TextView(context).apply {
          text = Themes.title(Themes.current)
          textSize = 16f
          gravity = Gravity.CENTER
          setTextColor(Look.foreground)
        },
        LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    themeLine.addView(button("▶") { step(1)?.let(actions::setTheme) }, buttonParams())
    body.addView(themeLine)

    section("Layout")
    row(button("Arrange everything in front of me") { actions.arrange() })
  }

  private fun section(title: String) {
    body.addView(
        TextView(context).apply {
          text = title.uppercase()
          textSize = 12f
          letterSpacing = 0.08f
          setTextColor(Look.accent)
          setPadding(0, dp(12), 0, dp(4))
        })
  }

  private fun note(text: String) =
      TextView(context).apply {
        this.text = text
        textSize = 14f
        setTextColor(Look.muted)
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
        setTextColor(if (accent) Look.onAccent else Look.foreground)
        background = rounded(if (accent) Look.accent else Look.surface)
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
