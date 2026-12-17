package dev.omaxr.workspace

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * The desk widget panel: renders ~/widgets/desk.json and refreshes it on its own schedule. Its text
 * scales with the panel, so resizing it makes a compact widget or a big glanceable one, never a cut-off one.
 */
class DeskWidget(context: Context) : LinearLayout(context) {
  private val title = TextView(context)
  private val note = TextView(context)
  private val rows = LinearLayout(context).apply { orientation = VERTICAL }
  @Volatile private var attached = false
  private var refreshMs = 10_000L
  private var scale = 1f
  private var fitPending = false

  init {
    orientation = VERTICAL
    background =
        GradientDrawable().apply {
          cornerRadius = dp(18).toFloat()
          setColor(Color.argb(240, 18, 18, 24))
          setStroke(dp(1), Color.argb(90, 120, 200, 255))
        }
    title.apply {
      setTextColor(Color.rgb(120, 200, 255))
      tag = 15f
      typeface = Typeface.DEFAULT_BOLD
      letterSpacing = 0.08f
    }
    addView(title)
    addView(rows, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    note.apply {
      setTextColor(Color.rgb(130, 136, 152))
      tag = 11f
      visibility = GONE
    }
    addView(note)
    applyScale(scale)
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    requestFit()
  }

  private fun requestFit() {
    if (fitPending) return
    fitPending = true
    post {
      fitPending = false
      fit()
    }
  }

  /** The largest text scale at which everything fits the panel as it is now. */
  private fun fit() {
    val w = width
    val h = height
    if (w == 0 || h == 0) return
    fun fits(s: Float): Boolean {
      applyScale(s)
      measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
      return measuredHeight <= h
    }
    var lo = MIN_SCALE
    var hi = MAX_SCALE
    if (fits(hi)) lo = hi
    else repeat(8) {
      val mid = (lo + hi) / 2
      if (fits(mid)) lo = mid else hi = mid
    }
    scale = lo
    applyScale(scale)
    requestLayout()
  }

  /** Sets every text and gap from its size at scale 1, kept in each TextView's tag. */
  private fun applyScale(s: Float) {
    setPadding(px(18 * s), px(14 * s), px(18 * s), px(14 * s))
    (rows.layoutParams as LayoutParams).topMargin = px(6 * s)
    fun walk(v: View) {
      if (v is TextView) (v.tag as? Float)?.let { v.textSize = it * s }
      if (v.tag == LINE) v.setPadding(0, px(3 * s), 0, px(3 * s))
      if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
    }
    walk(this)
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
        tag = LINE
      }
      line.addView(text(row.label, 15f, Color.rgb(160, 166, 184)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
      line.addView(text(row.value, 15f, Color.WHITE).apply { gravity = Gravity.END })
      rows.addView(line)
    }
    applyScale(scale)
    requestFit()
  }

  private fun text(s: String, size: Float, color: Int) =
      TextView(context).apply {
        text = s
        tag = size
        setTextColor(color)
        maxLines = 2
      }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

  private fun px(v: Float) = (v * resources.displayMetrics.density).toInt()

  private companion object {
    const val LINE = "line"
    const val MIN_SCALE = 0.35f
    const val MAX_SCALE = 3f
  }
}
