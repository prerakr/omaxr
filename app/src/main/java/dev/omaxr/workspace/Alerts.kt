package dev.omaxr.workspace

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.FileObserver
import android.util.Log
import dev.omaxr.linux.Proot
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * How a terminal asks for attention from inside Linux. Claude Code's hooks and a bash hook run
 * /root/.omaxr/notify, which appends "<terminal> <kind> <message>" to /root/.omaxr/events; the app
 * watches that file. Each shell knows its terminal from OMAXR_TERMINAL.
 */
object Alerts {
  private const val TAG = "omaxr"
  private const val NOTIFY = "/root/.omaxr/notify"
  private val json = Json { prettyPrint = true }

  /** Puts the notify script, the bash hook and Claude Code's hooks in place. Safe to repeat. */
  fun install(context: Context, proot: Proot) {
    try {
      val dir = File(proot.home, ".omaxr").apply { mkdirs() }
      copyAsset(context, "linux/notify", File(dir, "notify")).setExecutable(true, false)
      copyAsset(context, "linux/omaxr-profile.sh", File(proot.rootfs, "etc/profile.d/omaxr.sh"))
      addClaudeHooks(File(proot.home, ".claude/settings.json"))
    } catch (e: Exception) {
      Log.e(TAG, "couldn't install terminal alerts", e)
    }
  }

  private fun copyAsset(context: Context, name: String, to: File): File {
    to.parentFile?.mkdirs()
    context.assets.open(name).use { input -> to.outputStream().use { input.copyTo(it) } }
    return to
  }

  /**
   * Adds hooks to Claude Code's user settings, keeping whatever else is there: Notification (it
   * needs permission or input) and Stop (it finished answering). A file that isn't valid JSON is
   * left alone.
   */
  private fun addClaudeHooks(settings: File) {
    val current =
        if (settings.exists()) {
          try {
            Json.parseToJsonElement(settings.readText()).jsonObject
          } catch (e: Exception) {
            Log.w(TAG, "not touching ${settings.path}: it isn't valid JSON")
            return
          }
        } else JsonObject(emptyMap())
    val hooks = (current["hooks"] as? JsonObject) ?: JsonObject(emptyMap())
    var changed = false
    val updated = hooks.toMutableMap()
    for ((event, kind) in listOf("Notification" to "waiting", "Stop" to "done")) {
      val entries = (hooks[event] as? JsonArray) ?: JsonArray(emptyList())
      if (entries.toString().contains(NOTIFY)) continue
      val ours = buildJsonObject {
        put(
            "hooks",
            JsonArray(
                listOf(
                    buildJsonObject {
                      put("type", "command")
                      put("command", "$NOTIFY $kind")
                    })))
      }
      updated[event] = JsonArray(entries + ours)
      changed = true
    }
    if (!changed) return
    val result: Map<String, JsonElement> = current.toMutableMap().apply { put("hooks", JsonObject(updated)) }
    settings.parentFile?.mkdirs()
    settings.writeText(json.encodeToString(JsonObject.serializer(), JsonObject(result)) + "\n")
    Log.i(TAG, "added omaxr hooks to ${settings.path}")
  }

  /** Watches the events file and hands each new line to [onEvent] (terminal, kind, message). */
  class Watcher(proot: Proot, private val onEvent: (Int, String, String) -> Unit) {
    private val dir = File(proot.home, ".omaxr").apply { mkdirs() }
    private val file = File(dir, "events")
    // Old events are news no longer.
    private var offset = file.length()
    private var partial = ""
    private val observer =
        object : FileObserver(dir, MODIFY or CLOSE_WRITE or CREATE) {
          override fun onEvent(event: Int, path: String?) {
            if (path == "events") read()
          }
        }

    fun start() = observer.startWatching()

    @Synchronized
    private fun read() {
      try {
        RandomAccessFile(file, "rw").use { f ->
          if (f.length() < offset) offset = 0
          if (f.length() == offset) return
          f.seek(offset)
          val bytes = ByteArray((f.length() - offset).toInt())
          f.readFully(bytes)
          offset = f.length()
          val text = partial + String(bytes)
          val lines = text.split('\n')
          partial = lines.last()
          for (line in lines.dropLast(1)) {
            val parts = line.trim().split(' ', limit = 3)
            val terminal = parts.getOrNull(0)?.toIntOrNull() ?: continue
            onEvent(terminal, parts.getOrNull(1).orEmpty(), parts.getOrNull(2).orEmpty())
          }
          // Keep the file small; a line written in this instant may be lost, which is harmless.
          if (offset > 64 * 1024 && partial.isEmpty()) {
            f.setLength(0)
            offset = 0
          }
        }
      } catch (e: Exception) {
        Log.w(TAG, "reading terminal events", e)
      }
    }
  }

  /** Short synthesized chimes: no sound files, and quiet enough for a room you share. */
  object Chime {
    private const val RATE = 44_100
    @Volatile private var lastAt = 0L

    /** Rising two notes: a task is done. */
    fun done() = play(listOf(784.0, 1047.0))

    /** Three quick notes: something waits for you. */
    fun waiting() = play(listOf(988.0, 784.0, 988.0))

    private fun play(notes: List<Double>) {
      val now = System.currentTimeMillis()
      if (now - lastAt < 1500) return
      lastAt = now
      thread(name = "chime") {
        val noteSamples = RATE * 16 / 100
        val pcm = ShortArray(noteSamples * notes.size)
        notes.forEachIndexed { n, hz ->
          for (i in 0 until noteSamples) {
            val t = i.toDouble() / RATE
            val envelope = exp(-t * 14) * minOf(1.0, i / 200.0)
            pcm[n * noteSamples + i] = (sin(2 * PI * hz * t) * envelope * 0.35 * Short.MAX_VALUE).toInt().toShort()
          }
        }
        val track =
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
        try {
          track.write(pcm, 0, pcm.size)
          track.play()
          Thread.sleep(pcm.size * 1000L / RATE + 100)
        } finally {
          track.release()
        }
      }
    }
  }
}
