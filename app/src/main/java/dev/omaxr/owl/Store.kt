package dev.omaxr.owl

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import dev.omaxr.workspace.Workspace
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The community widget store, omarchy-widgets (MIT), as Omalauncher reads it: the index its CI
 * publishes on GitHub Pages, previews drawn in every Omarchy theme, and each reviewed file with its
 * SHA-256, checked before a widget is added. Added widgets are files in [OwlWidgets.dir] named
 * `market-<author>-<name>.owl`, recorded in `.market.json` beside them.
 */
object Store {
  private const val TAG = "omaxr-store"
  const val BASE = "https://simonschubert.github.io/omarchy-widgets/"
  const val SITE = "https://github.com/SimonSchubert/omarchy-widgets"
  private const val INDEX_BYTES = 16 shl 20
  private const val FILE_BYTES = 2 shl 20
  private const val IMAGE_BYTES = 2 shl 20
  private const val STALE_MS = 60 * 60 * 1000L

  var entries by mutableStateOf<List<CatalogEntry>>(emptyList())
    private set
  var loading by mutableStateOf(false)
    private set
  /** Why the list couldn't be fetched; the saved one shows meanwhile, if there is one. */
  var error by mutableStateOf<String?>(null)
    private set
  /** What each widget being added is doing now, by id. */
  val busy = mutableStateMapOf<String, String>()
  /** The widgets added from the store, by id; changes as files come and go. */
  val installed = mutableStateMapOf<String, Installed>()

  data class Installed(val file: String, val version: String, val sha256: String)

  private var refreshedAt = 0L
  private lateinit var app: Context
  private val images = LruCache<String, ImageBitmap>(160)

  fun init(context: Context) {
    if (::app.isInitialized) return
    app = context.applicationContext
    loadRecord()
  }

  private fun cacheDir() = File(app.cacheDir, "store").also { it.mkdirs() }

  private fun savedIndex() = File(app.filesDir, "store-index.json")

  /** Fetches the list again when it's over an hour old; the saved one shows while it does. */
  suspend fun refreshIfStale() {
    if (entries.isEmpty()) loadSaved()
    if (System.currentTimeMillis() - refreshedAt >= STALE_MS) refresh()
  }

  suspend fun refresh() {
    if (loading) return
    loading = true
    error = null
    try {
      val bytes = withContext(Dispatchers.IO) { get(BASE + "index.json", INDEX_BYTES) }
      val parsed = withContext(Dispatchers.Default) { parse(String(bytes)) }
      entries = parsed
      refreshedAt = System.currentTimeMillis()
      withContext(Dispatchers.IO) { runCatching { savedIndex().writeBytes(bytes) } }
    } catch (e: Exception) {
      Log.w(TAG, "couldn't fetch the store", e)
      error = "Couldn't reach the widget store: ${e.message ?: e.javaClass.simpleName}" + if (entries.isNotEmpty()) ". Showing the list saved earlier." else ""
    } finally {
      loading = false
    }
  }

  private suspend fun loadSaved() {
    val saved = savedIndex()
    if (!saved.exists()) return
    runCatching { withContext(Dispatchers.Default) { parse(saved.readText()) } }.getOrNull()?.let { entries = it }
  }

  /** Newest reviews first among those this engine can run; ranked ones by their rating. */
  private fun parse(text: String): List<CatalogEntry> =
      Catalog.parse(text).filter { it.supported }.sortedWith(compareByDescending<CatalogEntry> { it.elo ?: 0 }.thenBy { it.name })

  /** Store widgets that use what only a phone has: they work, but with those parts unavailable. */
  fun phoneOnly(e: CatalogEntry): List<String> = e.commands.filter { c -> PHONE.any { c.contains(it, ignoreCase = true) } }

  private val PHONE =
      listOf("the phone", "phone's", "Android notifications", "microphone", "launcher's apps", "shortcuts", "tilted", "airpods", "sms", "calls and contacts", "steps")

  /** The added file for [e], if it's still in the folder. */
  fun fileOf(e: CatalogEntry): File? = installed[e.id]?.let { File(OwlWidgets.dir(), it.file) }?.takeIf { it.exists() }

  fun hasUpdate(e: CatalogEntry) = installed[e.id]?.let { Catalog.compareVersions(e.version, it.version) > 0 } == true

  /** The store entry a widget file came from, if it did. */
  fun entryFor(file: File): CatalogEntry? {
    val id = installed.entries.firstOrNull { it.value.file == file.name }?.key ?: return null
    return entries.firstOrNull { it.id == id }
  }

  private fun fileName(e: CatalogEntry) = "market-${e.author}-${e.id.substringAfter('/')}.owl"

  /**
   * Downloads [e], checks it against the reviewed file's SHA-256, installs the Arch packages it
   * declares (in a terminal tab, so you see pacman work), then writes it to the widgets folder, where
   * it appears as a panel. Null when it worked, else why not.
   */
  suspend fun install(e: CatalogEntry): String? {
    if (e.id in busy) return null
    busy[e.id] = "Downloading…"
    try {
      val bytes = withContext(Dispatchers.IO) { get(BASE + e.path, FILE_BYTES) }
      if (sha256(bytes) != e.sha256) return "The download doesn't match the reviewed file; not added."
      val packages = e.requires["pacman"].orEmpty()
      if (packages.isNotEmpty()) {
        busy[e.id] = "Checking packages…"
        val missing = withContext(Dispatchers.IO) { missingPackages(packages) }
        if (missing == null) return "Arch Linux isn't ready yet; try again once it is."
        if (missing.isNotEmpty()) {
          Workspace.openCommand("pacman -S --needed --noconfirm ${missing.joinToString(" ")} && echo 'Packages for ${e.name} installed.'")
        }
      }
      val name = installed[e.id]?.file ?: fileName(e)
      withContext(Dispatchers.IO) {
        val dir = OwlWidgets.dir()
        dir.mkdirs()
        // Written aside and moved in, so the folder never shows half a widget.
        val tmp = File(dir, ".$name.part")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(File(dir, name))) {
          tmp.delete()
          throw java.io.IOException("couldn't write $name")
        }
      }
      installed[e.id] = Installed(name, e.version, e.sha256)
      saveRecord()
      return null
    } catch (x: Exception) {
      Log.w(TAG, "couldn't add ${e.id}", x)
      return "Couldn't add it: ${x.message ?: x.javaClass.simpleName}"
    } finally {
      busy.remove(e.id)
    }
  }

  /** The packages of [packages] pacman doesn't have yet; null when Arch can't be asked. */
  private fun missingPackages(packages: List<String>): List<String>? {
    if (Workspace.phase != Workspace.Phase.Ready) return null
    val safe = packages.filter { it.matches(Regex("[A-Za-z0-9@._+-]+")) }
    val p = Workspace.proot.process("pacman -T ${safe.joinToString(" ")}").start()
    val out = p.inputStream.bufferedReader().readText()
    if (!p.waitFor(30, TimeUnit.SECONDS)) {
      p.destroyForcibly()
      return safe
    }
    return out.lines().map { it.trim() }.filter { it.isNotEmpty() }
  }

  /** Forgets [file] was from the store, once it's removed. */
  internal fun forget(file: File) {
    val id = installed.entries.firstOrNull { it.value.file == file.name }?.key ?: return
    installed.remove(id)
    saveRecord()
  }

  private fun recordFile() = File(OwlWidgets.dir(), ".market.json")

  private fun loadRecord() {
    runCatching {
      val o = JSONObject(recordFile().readText())
      for (id in o.keys()) {
        val r = o.getJSONObject(id)
        installed[id] = Installed(r.getString("file"), r.optString("version"), r.optString("sha256"))
      }
    }
  }

  private fun saveRecord() {
    val o = JSONObject()
    for ((id, r) in installed) o.put(id, JSONObject().put("file", r.file).put("version", r.version).put("sha256", r.sha256))
    runCatching { recordFile().writeText(o.toString(2)) }
  }

  /** A widget's preview in [theme], from memory, the disk cache or the store. */
  suspend fun preview(e: CatalogEntry, theme: String, maxWidth: Int = 480): ImageBitmap? {
    val path = e.previewFor(theme) ?: return null
    images.get(path)?.let { return it }
    return withContext(Dispatchers.IO) {
      val cached = File(cacheDir(), sha256(path.toByteArray()).take(32))
      val bytes =
          if (cached.exists()) cached.readBytes()
          else runCatching { get(BASE + path, IMAGE_BYTES) }.getOrNull()?.also { b -> runCatching { cached.writeBytes(b) } }
      bytes?.let { decode(it, maxWidth) }?.also { images.put(path, it) }
    }
  }

  private fun decode(bytes: ByteArray, maxWidth: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
  }

  private fun get(url: String, limit: Int): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15_000
    c.readTimeout = 30_000
    c.setRequestProperty("User-Agent", "omaxr")
    try {
      if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
      val bytes = c.inputStream.use { it.readNBytes(limit + 1) }
      if (bytes.size > limit) throw java.io.IOException("$url is too big")
      return bytes
    } finally {
      c.disconnect()
    }
  }

  private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
