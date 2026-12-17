package dev.omaxr.owl

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.textOrNull
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.battery
import dev.omaxr.linux.Proot
import dev.omaxr.theme.Themes
import dev.omaxr.workspace.Workspace
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext

/**
 * What Owl widgets reach on the headset: commands run in Arch under proot, the web, the headset's own
 * data (`android.*`), and actions (opening a terminal tab, an app, a link). Phone-only sources
 * (calls, SMS, AirPods, steps...) answer `{available: false}`, which Owl widgets already handle.
 */
class OmaxrServices(private val context: Context) : Services {
  /** Commands from every widget share a few proot processes at a time. */
  private val shells = Semaphore(4)

  private fun process(command: String): Process? =
      if (Workspace.phase == Workspace.Phase.Ready) Workspace.proot.process(command).redirectErrorStream(false).start() else null

  override suspend fun cmd(command: String, timeoutSeconds: Int): ShellResult =
      shells.withPermit {
        withContext(Dispatchers.IO) {
          val p = process(command) ?: return@withContext ShellResult("", "Arch Linux isn't installed yet", 127)
          val out = StringBuilder()
          val err = StringBuilder()
          val readers =
              listOf(
                  thread(name = "owl-out") { runCatching { p.inputStream.bufferedReader().use { r -> out.append(r.readText().take(MAX_OUT)) } } },
                  thread(name = "owl-err") { runCatching { p.errorStream.bufferedReader().use { r -> err.append(r.readText().take(MAX_OUT)) } } },
              )
          if (!p.waitFor(timeoutSeconds.toLong().coerceAtLeast(1), TimeUnit.SECONDS)) {
            p.destroyForcibly()
            return@withContext ShellResult(out.toString(), "timed out after ${timeoutSeconds}s", 124)
          }
          readers.forEach { it.join(1000) }
          ShellResult(out.toString(), err.toString(), p.exitValue())
        }
      }

  override fun run(command: String, done: (ShellResult?) -> Unit) {
    thread(name = "owl-run") {
      val r =
          runCatching {
                val p = process(command) ?: return@runCatching ShellResult("", "Arch Linux isn't installed yet", 127)
                val out = p.inputStream.bufferedReader().readText()
                val err = p.errorStream.bufferedReader().readText()
                if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroyForcibly()
                ShellResult(out, err, runCatching { p.exitValue() }.getOrDefault(124))
              }
              .getOrNull()
      done(r)
    }
  }

  override suspend fun stream(command: String, onLine: suspend (String) -> Unit) {
    val p = withContext(Dispatchers.IO) { process(command) } ?: return
    try {
      val reader = p.inputStream.bufferedReader()
      while (coroutineContext.isActive) {
        val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
        onLine(line)
      }
    } finally {
      p.destroy()
    }
  }

  override suspend fun http(
      url: String,
      headers: Map<String, String>,
      timeoutSeconds: Int,
      body: ByteArray?,
      method: String,
      pin: String?,
  ): ShellResult =
      withContext(Dispatchers.IO) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return@withContext ShellResult("", "not an http(s) URL: $url", -1)
        try {
          val c = URL(url).openConnection() as HttpURLConnection
          c.connectTimeout = timeoutSeconds * 1000
          c.readTimeout = timeoutSeconds * 1000
          c.setRequestProperty("User-Agent", "omaxr-owl")
          headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
          if (body != null) {
            c.requestMethod = method
            c.doOutput = true
            c.outputStream.use { it.write(body) }
          }
          val code = c.responseCode
          val stream = if (code >= 400) c.errorStream else c.inputStream
          val bytes = stream?.use { s -> s.readNBytes(MAX_HTTP + 1) } ?: ByteArray(0)
          if (bytes.size > MAX_HTTP) return@withContext ShellResult("", dev.omalauncher.widgets.HTTP_TOO_BIG, code)
          val text = String(bytes)
          if (code in 200..299) ShellResult(text, "", code) else ShellResult("", text.take(300), code)
        } catch (e: Exception) {
          ShellResult("", e.message ?: e.javaClass.simpleName, -1)
        }
      }

  override suspend fun android(name: String): Value =
      when (name) {
        "battery" -> withContext(Dispatchers.IO) { battery(context) }
        "device" -> device()
        "system" -> withContext(Dispatchers.IO) { system() }
        "network" -> network()
        "apps" -> withContext(Dispatchers.IO) { apps() }
        "agents" -> agents()
        "modes" -> modes()
        else -> Obj(mapOf("available" to FALSE))
      }

  override fun androidUpdates(name: String): Flow<Value>? =
      when (name) {
        "battery" -> flow { while (true) { emit(battery(context)); delay(30_000) } }.distinctUntilChanged().flowOn(Dispatchers.IO)
        "modes" -> flow { while (true) { emit(modes()); delay(10_000) } }.distinctUntilChanged().flowOn(Dispatchers.IO)
        else -> null
      }

  /** What the headset can say of android.modes: no torch, ringer or rotation on a headset. */
  private fun modes(): Value {
    val power = context.getSystemService(android.os.PowerManager::class.java)
    val net = context.getSystemService(android.net.ConnectivityManager::class.java)
    val caps = runCatching { net.getNetworkCapabilities(net.activeNetwork) }.getOrNull()
    fun global(name: String) = android.provider.Settings.Global.getInt(context.contentResolver, name, 0) == 1
    val brightness = android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, -1)
    return Obj(
        mapOf(
            "dnd" to FALSE,
            "dndAllows" to Str("all"),
            "saver" to if (power.isPowerSaveMode) TRUE else FALSE,
            "ringer" to Str("normal"),
            "torch" to Null,
            "torchLevel" to Null,
            "airplane" to if (global(android.provider.Settings.Global.AIRPLANE_MODE_ON)) TRUE else FALSE,
            "wifi" to if (caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true) TRUE else FALSE,
            "bluetooth" to if (global(android.provider.Settings.Global.BLUETOOTH_ON)) TRUE else FALSE,
            "location" to FALSE,
            "rotate" to FALSE,
            "dark" to if (dev.omaxr.theme.Look.light) FALSE else TRUE,
            "brightness" to if (brightness < 0) Null else Num(Math.round(brightness / 2.55).toDouble()),
            "autoBrightness" to FALSE,
        ),
    )
  }

  private fun device(): Value =
      Obj(
          mapOf(
              "model" to Str(Build.MODEL),
              "maker" to Str(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }),
              "android" to Str(Build.VERSION.RELEASE),
              "sdk" to Num(Build.VERSION.SDK_INT.toDouble()),
              "soc" to Str(Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty()),
              "headset" to TRUE,
          ),
      )

  private fun system(): Value {
    val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    val data = StatFs(Environment.getDataDirectory().path)
    fun num(v: Long) = Num(v.toDouble())
    return Obj(
        mapOf(
            "kernel" to Str(System.getProperty("os.version").orEmpty()),
            "uptime" to num(SystemClock.elapsedRealtime() / 1000),
            "memory" to Obj(mapOf("total" to num(memory.totalMem), "used" to num(memory.totalMem - memory.availMem), "available" to num(memory.availMem))),
            "storage" to Obj(mapOf("total" to num(data.totalBytes), "used" to num(data.totalBytes - data.availableBytes), "free" to num(data.availableBytes))),
            "cpu" to
                Obj(
                    mapOf(
                        "soc" to Str(Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty()),
                        "cores" to num(Runtime.getRuntime().availableProcessors().toLong()),
                        "abi" to Str(Build.SUPPORTED_ABIS.firstOrNull().orEmpty()),
                    ),
                ),
            "theme" to Str(Themes.title(Themes.current)),
            "apps" to Num(launchable().size.toDouble()),
        ),
    )
  }

  private fun network(): Value {
    fun bytes(v: Long) = if (v == TrafficStats.UNSUPPORTED.toLong()) Null else Num(v.toDouble())
    return Obj(
        mapOf(
            "rx" to bytes(TrafficStats.getTotalRxBytes()),
            "tx" to bytes(TrafficStats.getTotalTxBytes()),
            "uptime" to Num(SystemClock.elapsedRealtime() / 1000.0),
        ),
    )
  }

  private fun launchable() =
      context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)

  private fun apps(): Value =
      Lst(
          launchable().sortedBy { it.loadLabel(context.packageManager).toString().lowercase() }.take(200).map { r ->
            val pkg = r.activityInfo.packageName
            Obj(
                mapOf(
                    "key" to Str("a:$pkg"),
                    "name" to Str(r.loadLabel(context.packageManager).toString()),
                    "package" to Str(pkg),
                    "component" to Str("$pkg/${r.activityInfo.name}"),
                    "profile" to Null,
                    "system" to FALSE,
                    "icon" to Str("app:$pkg"),
                    "score" to Num(0.0),
                    "last" to Null,
                ),
            )
          },
      )

  /** The coding agents omaxr can start in a tab. */
  private fun agents(): Value {
    val claude =
        File(Workspace.proot.rootfs, "root/.local/bin/claude").exists() || File(Workspace.proot.rootfs, "usr/bin/claude").exists()
    fun agent() =
        Obj(
            mapOf(
                "bin" to Str("claude"),
                "name" to Str("Claude Code"),
                "description" to Str("Anthropic's coding agent"),
                "command" to Str("claude"),
                "key" to Str("agent:claude"),
            ),
        )
    return Obj(mapOf("default" to if (claude) agent() else Null, "installed" to Lst(if (claude) listOf(agent()) else emptyList())))
  }

  override fun act(name: String, args: List<Value>, done: () -> Unit) {
    if (args.firstOrNull() == Null) return
    val arg = args.firstOrNull()?.toString().orEmpty()
    if (name == "run") return run(arg) { done() }
    when (name) {
      // A tab in the terminal panel last used, running the command and then a shell.
      "terminal" -> Workspace.openCommand(arg)
      "open" ->
          if (arg.startsWith("agent:")) Workspace.openCommand(arg.removePrefix("agent:")) else openApp(arg)
      "app", "androidApp" -> openApp(arg)
      "url" -> openUrl(arg)
      "launcher" -> Workspace.openControlPanel?.invoke()
      "copy" -> copy(arg)
      "notify" -> toast(listOfNotNull(arg, args.getOrNull(1).textOrNull()).joinToString(": "))
      else -> Log.i(TAG, "$name(...) isn't available on the headset")
    }
    done()
  }

  private fun openApp(key: String) {
    val pkg = key.removePrefix("a:").substringBefore('/').substringBefore('@')
    val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (intent == null) toast("No app $pkg") else runCatching { context.startActivity(intent) }
  }

  private fun openUrl(url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { toast("Nothing opens $url") }
  }

  private fun copy(text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("widget", text))
  }

  private fun toast(text: String) = android.os.Handler(context.mainLooper).post { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }

  override fun clipboardText(): String =
      context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()

  override fun guestFile(path: String): File? {
    val p = if (path.startsWith("~/")) Proot.GUEST_HOME + "/" + path.removePrefix("~/") else path
    if (!p.startsWith("/")) return null
    return File(Workspace.proot.rootfs, p.removePrefix("/"))
  }

  override fun fileUpdates(path: String): Flow<String> =
      flow {
            var last: Pair<Long, Long>? = null
            while (true) {
              val f = guestFile(path)
              val now = f?.let { it.lastModified() to it.length() }
              if (now != last) {
                last = now
                emit(f?.takeIf { it.isFile }?.let { runCatching { it.readText().take(MAX_OUT) }.getOrNull() }.orEmpty())
              }
              delay(1000)
            }
          }
          .flowOn(Dispatchers.IO)

  override fun terminal(command: String?, fontSize: Double?) = EmbeddedTerminal("owl", command, fontSize)

  override fun browser(url: String?, js: Boolean, zoom: Double) = EmbeddedBrowser(url.orEmpty(), js, zoom)

  private companion object {
    const val TAG = "omaxr-owl"
    const val MAX_OUT = 1 shl 20
    const val MAX_HTTP = 1 shl 20
  }
}
