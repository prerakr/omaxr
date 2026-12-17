package dev.omaxr.workspace

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Every terminal action in one list, grouped and searchable: tap one to run it. Typing to search is
 * optional (the Quest keyboard is slow), so the list starts in full with big rows to aim at.
 */
class CommandPalette(context: Context) : LinearLayout(context) {
  /** One action: [group] heads its section, [hint] says what it does or what key it sends. */
  class Command(val group: String, val label: String, val hint: String = "", val run: () -> Unit)

  var onClose: () -> Unit = {}

  private val search = EditText(context)
  private val list = LinearLayout(context).apply { orientation = VERTICAL }
  private val scroll = ScrollView(context)
  private var commands = emptyList<Command>()

  init {
    orientation = VERTICAL
    setBackgroundColor(Color.rgb(14, 14, 20))
    val bar = LinearLayout(context).apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(0, 0, 0, dp(6))
    }
    search.apply {
      hint = "Search commands"
      textSize = 17f
      isSingleLine = true
      setTextColor(Color.WHITE)
      setHintTextColor(Color.rgb(130, 136, 152))
      background = rounded(Color.rgb(32, 34, 44))
      setPadding(dp(12), dp(8), dp(12), dp(8))
      imeOptions = EditorInfo.IME_ACTION_GO
      setOnEditorActionListener { _, _, _ -> filtered().firstOrNull()?.let { run(it) }; true }
      addTextChangedListener(
          object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) = render()
          })
    }
    bar.addView(search, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    bar.addView(
        Button(context).apply {
          text = "Cancel"
          isAllCaps = false
          textSize = 16f
          minWidth = 0
          minimumWidth = 0
          stateListAnimator = null
          setTextColor(Color.rgb(220, 226, 240))
          background = rounded(Color.rgb(44, 46, 58))
          setPadding(dp(12), dp(6), dp(12), dp(6))
          setOnClickListener { close() }
        },
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
    addView(bar)
    scroll.addView(list)
    addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
  }

  /** Shows [all], filtered to [query] when given (e.g. "new" for the new-tab choices). */
  fun show(all: List<Command>, query: String = "") {
    commands = all
    search.setText(query)
    render()
    visibility = VISIBLE
    scroll.post { scroll.scrollTo(0, 0) }
  }

  private fun filtered(): List<Command> {
    val words = search.text.toString().lowercase().split(' ').filter { it.isNotBlank() }
    return commands.filter { c ->
      val text = "${c.group} ${c.label} ${c.hint}".lowercase()
      words.all { it in text }
    }
  }

  private fun render() {
    list.removeAllViews()
    var group = ""
    for (c in filtered()) {
      if (c.group != group) {
        group = c.group
        list.addView(
            TextView(context).apply {
              text = group.uppercase()
              textSize = 12f
              letterSpacing = 0.08f
              setTextColor(Color.rgb(120, 200, 255))
              setPadding(dp(8), dp(10), dp(8), dp(4))
            })
      }
      val row = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(Color.rgb(26, 28, 38))
        setPadding(dp(12), dp(9), dp(12), dp(9))
        isClickable = true
        setOnClickListener { run(c) }
      }
      row.addView(
          TextView(context).apply {
            text = c.label
            textSize = 17f
            setTextColor(Color.WHITE)
          },
          LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
      if (c.hint.isNotEmpty()) {
        row.addView(
            TextView(context).apply {
              text = c.hint
              textSize = 14f
              setTextColor(Color.rgb(140, 146, 162))
            })
      }
      list.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
    }
    if (list.childCount == 0) {
      list.addView(
          TextView(context).apply {
            text = "No command matches"
            textSize = 16f
            setTextColor(Color.rgb(140, 146, 162))
            setPadding(dp(8), dp(12), dp(8), dp(12))
          })
    }
  }

  private fun run(c: Command) {
    close()
    c.run()
  }

  private fun close() {
    visibility = GONE
    list.removeAllViews()
    search.setText("")
    onClose()
  }

  private fun rounded(color: Int) =
      GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        setColor(color)
      }

  private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
