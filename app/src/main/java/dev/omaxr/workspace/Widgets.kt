package dev.omaxr.workspace

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import dev.omaxr.linux.Proot
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * Desk widgets: a small JSON file in the Linux home that an agent (or you) can write, rendered as a
 * panel standing on your real desk. Owl-inspired but deliberately tiny for the prototype; the format
 * is documented in [README], which is also written next to the widget for agents to read.
 */
object Widgets {
  private const val TAG = "omaxr-widget"

  data class Row(val label: String, val value: String, val big: Boolean)

  data class Spec(val title: String, val refreshSeconds: Int, val rows: List<RowSpec>)

  data class RowSpec(val label: String, val value: String?, val run: String?, val big: Boolean)

  data class Rendered(val title: String, val rows: List<Row>, val error: String? = null)

  /** The widget file, inside the Linux home when Arch is installed. */
  fun file(context: Context): File =
      if (Workspace.phase == Workspace.Phase.Ready) File(Workspace.proot.rootfs, "root/widgets/desk.json")
      else File(context.filesDir, "home/widgets/desk.json")

  /** Writes the default widget and the format notes if they aren't there yet. */
  fun ensureDefaults(context: Context) {
    val f = file(context)
    f.parentFile?.mkdirs()
    // Replace the first default, whose Claude check matched the terminal's own command line.
    if (!f.exists() || f.readText().contains("pgrep -f '[c]laude'")) f.writeText(DEFAULT)
    File(f.parentFile, "README.md").writeText(README)
    // Claude Code reads CLAUDE.md in its working folder: point it at the widget format.
    if (Workspace.phase == Workspace.Phase.Ready) {
      val claudeMd = File(Workspace.proot.rootfs, "root/CLAUDE.md")
      val note = "Desk widget: ~/widgets/desk.json is shown on a panel on the user's real desk in their headset. See ~/widgets/README.md for the format.\n"
      if (!claudeMd.exists() || !claudeMd.readText().contains("~/widgets/desk.json")) claudeMd.appendText(note)
    }
  }

  fun parse(text: String): Spec {
    val o = JSONObject(text)
    val rows = o.optJSONArray("rows")
    return Spec(
        title = o.optString("title", "Desk"),
        refreshSeconds = o.optInt("refresh", 15).coerceIn(2, 3600),
        rows =
            (0 until (rows?.length() ?: 0)).map { i ->
              val r = rows!!.getJSONObject(i)
              RowSpec(
                  label = r.optString("label", ""),
                  value = if (r.has("value")) r.getString("value") else null,
                  run = if (r.has("run")) r.getString("run") else null,
                  big = r.optBoolean("big", false),
              )
            },
    )
  }

  /** Reads the widget and works out every row. Runs shell commands, so call off the main thread. */
  fun render(context: Context): Pair<Spec?, Rendered> {
    val f = file(context)
    val spec =
        try {
          parse(f.readText())
        } catch (e: Exception) {
          return null to Rendered("Desk", emptyList(), "Can't read ~/widgets/desk.json: ${e.message}")
        }
    val outputs = runAll(spec.rows.mapNotNull { it.run })
    var next = 0
    val rows =
        spec.rows.map { r ->
          val raw = if (r.run != null) outputs.getOrElse(next++) { "" } else r.value.orEmpty()
          Row(r.label, fill(context, raw), r.big)
        }
    return spec to Rendered(spec.title, rows)
  }

  private fun fill(context: Context, text: String): String {
    if (!text.contains('{')) return text
    val now = Date()
    return text
        .replace("{time}", SimpleDateFormat("HH:mm", Locale.getDefault()).format(now))
        .replace("{date}", SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now))
        .replace("{battery}", battery(context))
  }

  private fun battery(context: Context): String {
    val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return "?"
    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    return "${level * 100 / scale}%" + if (plugged) " ⚡" else ""
  }

  /** Runs every command in one Linux process, so a refresh costs one proot start, not one per row. */
  private fun runAll(commands: List<String>): List<String> {
    if (commands.isEmpty()) return emptyList()
    val sep = "\u001eomaxr-row\u001e"
    val script =
        commands.joinToString("; ") { c -> "printf '%s\\n' '$sep'; ( $c ) 2>&1 | head -c 400" }
    return try {
      val p =
          if (Workspace.phase == Workspace.Phase.Ready) Workspace.proot.process(script).start()
          else ProcessBuilder("/system/bin/sh", "-c", script).redirectErrorStream(true).start()
      val out = p.inputStream.bufferedReader().readText()
      if (!p.waitFor(10, TimeUnit.SECONDS)) p.destroyForcibly()
      out.split(sep).drop(1).map { it.trim().lines().firstOrNull { l -> l.isNotBlank() }.orEmpty() }
    } catch (e: Exception) {
      Log.w(TAG, "widget commands failed", e)
      commands.map { "error" }
    }
  }

  private val DEFAULT =
      """
      {
        "title": "Desk",
        "refresh": 10,
        "rows": [
          { "label": "", "value": "{time}", "big": true },
          { "label": "Date", "value": "{date}" },
          { "label": "Headset", "value": "{battery}" },
          { "label": "Claude Code", "run": "pgrep -x claude >/dev/null && echo running || echo not running" },
          { "label": "Projects", "run": "ls -d ~/*/ 2>/dev/null | wc -l" }
        ]
      }
      """
          .trimIndent() + "\n"

  private val README =
      """
      # Desk widget

      `desk.json` in this folder is drawn on a small panel standing on the user's real desk, seen
      through their Meta Quest headset. Edit it and the panel picks up the change on its next refresh.

      ```json
      {
        "title": "Desk",
        "refresh": 10,
        "rows": [
          { "label": "", "value": "{time}", "big": true },
          { "label": "Headset", "value": "{battery}" },
          { "label": "Tests", "run": "cd ~/app && npm test --silent >/dev/null 2>&1 && echo passing || echo failing" }
        ]
      }
      ```

      - `title`: shown at the top.
      - `refresh`: seconds between updates (2 to 3600).
      - `rows`: each has a `label` and either `value` (text) or `run` (a shell command run in this Linux;
        the first non-empty line of its output is shown, cut to 400 bytes). Every row's command runs on
        every refresh, so keep them quick.
      - `big`: true draws the value large.
      - Built-in values, usable in `value` or a command's output: `{time}`, `{date}`, `{battery}` (the
        headset's).
      """
          .trimIndent() + "\n"
}
