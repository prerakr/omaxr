package dev.omaxr.theme

import android.content.Context
import android.graphics.Color
import android.util.Log
import com.termux.terminal.TerminalColors
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.ThemeColors
import java.util.Properties

/**
 * Omarchy's colour themes (MIT, David Heinemeier Hansson, as Omalauncher ships them), one for the whole
 * workspace: Owl widgets read Omalauncher's [Palette], omaxr's own panels read [Look], and the terminal's
 * 16 colours come from the same file.
 */
object Themes {
  private const val TAG = "omaxr-theme"
  private const val PREFS = "theme"
  private const val KEY = "name"
  const val DEFAULT = "tokyo-night"

  /** File names without .toml, sorted by title. */
  fun names(context: Context): List<String> =
      context.assets.list("themes").orEmpty().filter { it.endsWith(".toml") }.map { it.removeSuffix(".toml") }.sortedBy { title(it) }

  /** "tokyo-night" -> "Tokyo Night". */
  fun title(name: String) = name.split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

  var current: String = DEFAULT
    private set

  /** Called when the theme changes, after every colour is set. */
  val listeners = ArrayList<() -> Unit>()

  /** Applies the saved theme; call before any panel is drawn. */
  fun load(context: Context) {
    val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, DEFAULT) ?: DEFAULT
    if (!apply(context, saved)) apply(context, DEFAULT)
  }

  fun set(context: Context, name: String) {
    if (!apply(context, name)) return
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, name).apply()
    listeners.toList().forEach { it() }
  }

  fun next(context: Context, step: Int = 1) {
    val all = names(context)
    if (all.isEmpty()) return
    val i = all.indexOf(current).coerceAtLeast(0)
    set(context, all[(i + step + all.size) % all.size])
  }

  private fun apply(context: Context, name: String): Boolean {
    val colors =
        try {
          ThemeColors.resolve(ThemeColors.parse(context.assets.open("themes/$name.toml").bufferedReader().readText()))
        } catch (e: Exception) {
          Log.w(TAG, "can't read theme $name", e)
          return false
        }
    current = name
    Palette.apply(colors)
    Look.apply(colors)
    terminal(colors)
    return true
  }

  /** Termux's colour scheme, which every terminal's colours reset to. */
  private fun terminal(c: Map<String, String>) {
    val ansi =
        listOf(
            c["dark_background"] ?: c["background"], c["red"], c["green"], c["yellow"], c["blue"], c["magenta"], c["cyan"], c["foreground"],
            c["muted"], c["bright_red"], c["bright_green"], c["bright_yellow"], c["bright_blue"], c["bright_magenta"], c["bright_cyan"],
            c["bright_foreground"],
        )
    val p = Properties()
    ansi.forEachIndexed { i, v -> v?.let { p["color$i"] = it } }
    c["foreground"]?.let { p["foreground"] = it }
    c["background"]?.let { p["background"] = it }
    c["cursor"]?.let { p["cursor"] = it }
    try {
      TerminalColors.COLOR_SCHEME.updateWith(p)
    } catch (e: Exception) {
      Log.w(TAG, "terminal colours not set", e)
    }
  }
}

/** omaxr's own panels' colours, from the theme. Read them when a view is made; a theme change remakes the panels. */
object Look {
  var background = Color.rgb(26, 27, 38)
    private set
  /** Buttons and fields. */
  var surface = Color.rgb(36, 40, 59)
    private set
  var foreground = Color.rgb(192, 202, 245)
    private set
  var muted = Color.rgb(86, 95, 137)
    private set
  var border = Color.rgb(65, 72, 104)
    private set
  var accent = Color.rgb(122, 162, 247)
    private set
  /** Text on [accent], [attention] or [danger]. */
  var onAccent = Color.rgb(26, 27, 38)
    private set
  var danger = Color.rgb(247, 118, 142)
    private set
  var good = Color.rgb(158, 206, 106)
    private set
  /** Something needs the user: a tab waiting on Claude. */
  var attention = Color.rgb(235, 146, 123)
    private set
  /** [accent], faint: a selected row or tab. */
  var selected = Color.rgb(40, 52, 80)
    private set
  var light = false
    private set

  internal fun apply(c: Map<String, String>) {
    fun color(vararg keys: String, fallback: Int): Int {
      for (k in keys) c[k]?.let { v -> runCatching { return Color.parseColor(if (v.startsWith("#")) v else "#$v") } }
      return fallback
    }
    light = c["mode"] == "light"
    background = color("background", fallback = background)
    surface = color("lighter_background", "selection", fallback = surface)
    foreground = color("bright_foreground", "foreground", fallback = foreground)
    muted = color("dark_foreground", "muted", fallback = muted)
    // As Omalauncher does for Omarchy's White theme: muted text the background swallows is mixed instead.
    if (contrast(muted, surface) < 1.2) muted = mix(foreground, background, 0.5f)
    border = color("muted", fallback = border)
    accent = color("accent", "blue", fallback = accent)
    onAccent = if (luminance(accent) > 0.45) Color.rgb(16, 16, 20) else Color.WHITE
    danger = color("red", fallback = danger)
    good = color("green", fallback = good)
    attention = color("orange", "yellow", fallback = attention)
    selected = mix(accent, background, 0.75f)
  }

  /** [a] with [amount] of [b] mixed in. */
  fun mix(a: Int, b: Int, amount: Float): Int {
    fun ch(x: Int, y: Int) = (x + (y - x) * amount).toInt().coerceIn(0, 255)
    return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
  }

  fun alpha(color: Int, a: Int) = Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))

  private fun luminance(c: Int): Double {
    fun lin(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
    return 0.2126 * lin(Color.red(c)) + 0.7152 * lin(Color.green(c)) + 0.0722 * lin(Color.blue(c))
  }

  private fun contrast(a: Int, b: Int): Double {
    val (l, d) = listOf(luminance(a), luminance(b)).sortedDescending()
    return (l + 0.05) / (d + 0.05)
  }
}
