package dev.omaxr.workspace

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Picks lines of terminal output to copy, made for a pointer rather than a finger: tap a line to
 * select it, tap another to select everything between, then Copy or send it to the prompt bar.
 * Selecting characters with drag handles is hard to aim with a ray; whole lines are big targets.
 */
class LinePicker(context: Context) : LinearLayout(context) {
  var onCopy: (String) -> Unit = {}
  var onToPrompt: (String) -> Unit = {}
  var onClose: () -> Unit = {}

  private val hint = TextView(context)
  private val list = LinearLayout(context).apply { orientation = VERTICAL }
  private val scroll = ScrollView(context)
  private val copyButton = Button(context)
  private val promptButton = Button(context)
  private var lines = emptyList<String>()
  private var anchor = -1
  private var from = -1
  private var to = -1

  init {
    orientation = VERTICAL
    setBackgroundColor(Color.rgb(14, 14, 20))
    val bar = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(0, 0, 0, dp(6))
    }
    hint.apply {
      setTextColor(Color.rgb(170, 176, 192))
      textSize = 15f
    }
    bar.addView(hint, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    copyButton.text = "Copy"
    style(copyButton, accent = true)
    copyButton.setOnClickListener { selection()?.let { onCopy(it); close() } }
    bar.addView(copyButton, buttonParams())
    promptButton.text = "To prompt"
    style(promptButton)
    promptButton.setOnClickListener { selection()?.let { onToPrompt(it); close() } }
    bar.addView(promptButton, buttonParams())
    bar.addView(Button(context).apply { text = "All"; style(this); setOnClickListener { selectAll() } }, buttonParams())
    bar.addView(Button(context).apply { text = "Cancel"; style(this); setOnClickListener { close() } }, buttonParams())
    addView(bar)
    scroll.addView(list)
    addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
  }

  /** Shows the last lines of [transcript] (wrapped lines already joined), newest at the bottom. */
  fun show(transcript: String, textSizeSp: Float) {
    lines = transcript.split('\n').map { it.trimEnd() }.dropLastWhile { it.isEmpty() }.takeLast(MAX_LINES)
    anchor = -1
    from = -1
    to = -1
    list.removeAllViews()
    lines.forEachIndexed { i, line ->
      list.addView(
          TextView(context).apply {
            text = line.ifEmpty { " " }
            typeface = Typeface.MONOSPACE
            textSize = textSizeSp
            setTextColor(Color.rgb(220, 226, 240))
            setPadding(dp(6), dp(3), dp(6), dp(3))
            setOnClickListener { tap(i) }
          })
    }
    render()
    visibility = VISIBLE
    scroll.post { scroll.fullScroll(FOCUS_DOWN) }
  }

  private fun tap(i: Int) {
    when {
      // The first tap starts a selection; later taps stretch it from there.
      anchor < 0 -> {
        anchor = i
        from = i
        to = i
      }
      // Tapping the only selected line again clears it.
      from == to && i == anchor -> {
        anchor = -1
        from = -1
        to = -1
      }
      else -> {
        from = minOf(anchor, i)
        to = maxOf(anchor, i)
      }
    }
    render()
  }

  private fun selectAll() {
    if (lines.isEmpty()) return
    anchor = 0
    from = 0
    to = lines.size - 1
    render()
  }

  private fun selection(): String? =
      if (from < 0) null else lines.subList(from, to + 1).joinToString("\n").trim('\n').ifEmpty { null }

  private fun render() {
    for (i in 0 until list.childCount) {
      list.getChildAt(i).setBackgroundColor(if (i in from..to && from >= 0) Color.rgb(40, 70, 104) else Color.TRANSPARENT)
    }
    val count = if (from < 0) 0 else to - from + 1
    hint.text =
        when {
          count == 0 -> "Tap a line to select it"
          count == 1 -> "1 line · tap another line to select a range"
          else -> "$count lines selected"
        }
    copyButton.isEnabled = count > 0
    promptButton.isEnabled = count > 0
    copyButton.alpha = if (count > 0) 1f else 0.5f
    promptButton.alpha = if (count > 0) 1f else 0.5f
  }

  private fun close() {
    visibility = GONE
    list.removeAllViews()
    onClose()
  }

  private fun style(b: Button, accent: Boolean = false) {
    b.isAllCaps = false
    b.textSize = 16f
    b.isSingleLine = true
    b.minWidth = 0
    b.minimumWidth = 0
    b.stateListAnimator = null
    b.setPadding(dp(10), dp(6), dp(10), dp(6))
    b.setTextColor(if (accent) Color.rgb(10, 20, 30) else Color.rgb(220, 226, 240))
    b.background =
        GradientDrawable().apply {
          cornerRadius = dp(8).toFloat()
          setColor(if (accent) Color.rgb(120, 200, 255) else Color.rgb(44, 46, 58))
        }
  }

  private fun buttonParams() = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { setMargins(dp(3), 0, dp(3), 0) }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

  private companion object {
    const val MAX_LINES = 400
  }
}
