package dev.omaxr.workspace

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/** The desk widget panel: renders ~/widgets/desk.json and refreshes it on its own schedule. */
class DeskWidget(context: Context) : LinearLayout(context) {
  private val title = TextView(context)
  private val note = TextView(context)
  private val rows = LinearLayout(context).apply { orientation = VERTICAL }
  @Volatile private var attached = false
  private var refreshMs = 10_000L

  init {
    orientation = VERTICAL
    background =
        GradientDrawable().apply {
          cornerRadius = dp(18).toFloat()
          setColor(Color.argb(240, 18, 18, 24))
          setStroke(dp(1), Color.argb(90, 120, 200, 255))
        }
    setPadding(dp(18), dp(14), dp(18), dp(14))
    title.apply {
      setTextColor(Color.rgb(120, 200, 255))
      textSize = 15f
      typeface = Typeface.DEFAULT_BOLD
      letterSpacing = 0.08f
    }
    addView(title)
    addView(rows, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(6) })
    note.apply {
      setTextColor(Color.rgb(130, 136, 152))
      textSize = 11f
      visibility = GONE
    }
    addView(note)
  }

  /** Shown under the rows, e.g. why the widget isn't on the desk. */
  fun setNote(text: String?) {
    note.text = text
    note.visibility = if (text.isNullOrEmpty()) GONE else VISIBLE
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    attached = true
    tick()
  }

  override fun onDetachedFromWindow() {
    attached = false
    super.onDetachedFromWindow()
  }

  private fun tick() {
    if (!attached) return
    thread(name = "desk-widget") {
      Widgets.ensureDefaults(context)
      val (spec, rendered) = Widgets.render(context)
      spec?.let { refreshMs = it.refreshSeconds * 1000L }
      post {
        show(rendered)
        postDelayed({ tick() }, refreshMs)
      }
    }
  }

  private fun show(r: Widgets.Rendered) {
    title.text = r.title.uppercase()
    rows.removeAllViews()
    r.error?.let { rows.addView(text(it, 14f, Color.rgb(255, 140, 140))) }
    for (row in r.rows) {
      if (row.big) {
        rows.addView(text(row.value, 44f, Color.WHITE).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) })
        continue
      }
      val line = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(3), 0, dp(3))
      }
      line.addView(text(row.label, 15f, Color.rgb(160, 166, 184)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
      line.addView(text(row.value, 15f, Color.WHITE).apply { gravity = Gravity.END })
      rows.addView(line)
    }
  }

  private fun text(s: String, size: Float, color: Int) =
      TextView(context).apply {
        text = s
        textSize = size
        setTextColor(color)
        maxLines = 2
      }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
