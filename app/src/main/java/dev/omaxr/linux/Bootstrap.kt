// Download, extract and configure steps adapted from OmaLauncher's linux/Bootstrap.kt
// (MIT, Copyright (c) 2026 Simon Schubert and contributors).
package dev.omaxr.linux

import android.system.Os
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream

private const val TAG = "omaxr-bootstrap"
private const val ROOTFS_URL = "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"
private const val TARBALL = "ArchLinuxARM-aarch64-latest.tar.gz"
private const val NEEDED_SPACE = 3_000_000_000L

/**
 * Installs Arch Linux ARM into [Proot.rootfs]: download (with its published MD5), unpack, then the
 * config proot needs. Keyring setup runs later, visibly, in the first terminal (see [firstRunScript]).
 */
class Bootstrap(private val proot: Proot, private val cacheDir: File) {
  private val doneMarker get() = File(proot.filesDir, "rootfs-ready")

  val installed: Boolean
    get() = doneMarker.isFile && File(proot.rootfs, "bin/sh").exists()

  /** Runs on a background thread; [report] gets short human-readable progress lines. */
  fun install(report: (String) -> Unit) {
    val free = proot.filesDir.usableSpace
    check(free > NEEDED_SPACE) {
      "Needs %.1f GB free, %.1f GB available".format(NEEDED_SPACE / 1e9, free / 1e9)
    }
    val tarball = File(cacheDir, TARBALL)
    if (!tarball.isFile) download(tarball, report)
    report("Checking download…")
    val expected = fetchText("$ROOTFS_URL.md5").trim().split(Regex("\\s+")).first().lowercase()
    val actual = md5(tarball)
    if (expected != actual) {
      tarball.delete()
      error("Download corrupt (MD5 $actual, expected $expected). Try again.")
    }
    extract(tarball, report)
    configure()
    tarball.delete()
    doneMarker.writeText("ok\n")
    report("Arch Linux installed")
  }

  private fun download(target: File, report: (String) -> Unit) {
    val partial = File(cacheDir, "$TARBALL.part")
    val conn = open(ROOTFS_URL)
    try {
      check(conn.responseCode in 200..299) { "Download failed: HTTP ${conn.responseCode}" }
      val total = conn.contentLengthLong
      conn.inputStream.use { input ->
        FileOutputStream(partial).use { out ->
          val buf = ByteArray(1 shl 16)
          var done = 0L
          var last = 0L
          while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            done += n
            if (done - last > (8 shl 20)) {
              last = done
              report(
                  if (total > 0) "Downloading Arch Linux… ${done shr 20} / ${total shr 20} MB"
                  else "Downloading Arch Linux… ${done shr 20} MB")
            }
          }
        }
      }
      check(total <= 0 || partial.length() == total) { "Download was cut short" }
    } finally {
      conn.disconnect()
    }
    check(partial.renameTo(target)) { "Couldn't move the download into place" }
  }

  private fun extract(tarball: File, report: (String) -> Unit) {
    val root = proot.rootfs
    root.deleteRecursively()
    root.mkdirs()
    var count = 0
    TarArchiveInputStream(GZIPInputStream(BufferedInputStream(tarball.inputStream(), 1 shl 16), 1 shl 16)).use { tar ->
      while (true) {
        val entry = tar.nextEntry ?: break
        val name = entry.name.removePrefix("./").trimEnd('/')
        if (name.isEmpty() || skip(name)) continue
        val file = File(root, name)
        file.parentFile?.mkdirs()
        when {
          entry.isDirectory -> file.mkdirs()
          entry.isSymbolicLink -> {
            file.delete()
            Os.symlink(entry.linkName, file.path)
          }
          // Hard links aren't allowed in app storage; copy the target instead.
          entry.isLink -> {
            val target = File(root, entry.linkName.removePrefix("./"))
            if (target.exists()) target.copyTo(file, overwrite = true)
          }
          entry.isFile -> file.outputStream().use { tar.copyTo(it) }
          else -> continue
        }
        if (!entry.isSymbolicLink) runCatching { Os.chmod(file.path, entry.mode and 0x1ff or 0x180) }
        if (++count % 2000 == 0) report("Unpacking Arch Linux… $count files")
      }
    }
  }

  private fun skip(name: String) =
      name == "boot" ||
          name.startsWith("boot/") ||
          name.startsWith("usr/lib/firmware/") ||
          name.startsWith("usr/lib/modules/") ||
          name.startsWith("dev/")

  private fun configure() {
    val root = proot.rootfs
    File(root, "etc/resolv.conf").apply {
      delete()
      writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
    }
    File(root, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
    File(root, "etc/locale.conf").writeText("LANG=C.UTF-8\n")
    // pacman drops privileges and sandboxes downloads with Landlock; neither works under proot.
    val conf = File(root, "etc/pacman.conf")
    conf.writeText(
        conf.readText()
            .replace(Regex("(?m)^(DownloadUser|CheckSpace|DisableSandbox|DisableDownloadTimeout|NoExtract)\\b.*\n"), "")
            .replaceFirst(
                "[options]",
                "[options]\nDisableSandbox\nDisableDownloadTimeout\nNoExtract = usr/lib/firmware/* usr/lib/modules/*"))
    val machineId = File(root, "etc/machine-id")
    if (runCatching { machineId.readText() }.getOrDefault("").isBlank()) {
      machineId.writeText(java.util.UUID.randomUUID().toString().replace("-", "") + "\n")
    }
  }

  private fun open(url: String): HttpURLConnection {
    var current = URL(url)
    repeat(5) {
      val conn = current.openConnection() as HttpURLConnection
      conn.connectTimeout = 20_000
      conn.readTimeout = 60_000
      conn.instanceFollowRedirects = false
      val code = conn.responseCode
      if (code in 300..399) {
        val location = conn.getHeaderField("Location") ?: error("Redirect without a location")
        conn.disconnect()
        current = URL(current, location)
        Log.i(TAG, "redirected to $current")
      } else {
        return conn
      }
    }
    error("Too many redirects")
  }

  private fun fetchText(url: String): String {
    val conn = open(url)
    try {
      check(conn.responseCode in 200..299) { "HTTP ${conn.responseCode} for $url" }
      return conn.inputStream.bufferedReader().readText()
    } finally {
      conn.disconnect()
    }
  }

  private fun md5(file: File): String {
    val digest = MessageDigest.getInstance("MD5")
    file.inputStream().use { input ->
      val buf = ByteArray(1 shl 16)
      while (true) {
        val n = input.read(buf)
        if (n < 0) break
        digest.update(buf, 0, n)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  companion object {
    /** The login shell of the first terminal: sets up pacman's keys once, where the user can see it. */
    const val FIRST_RUN_SCRIPT =
        "if [ ! -f /root/.omaxr-ready ]; then " +
            "echo 'First run: setting up pacman keys (a minute or two)…'; " +
            "pacman-key --init && pacman-key --populate archlinuxarm && " +
            "{ pacman -Rdd --noconfirm linux-aarch64 \$(pacman -Qq | grep ^linux-firmware) >/dev/null 2>&1; true; } && " +
            "touch /root/.omaxr-ready && " +
            "echo 'Ready. To add Claude Code: curl -fsSL https://claude.ai/install.sh | bash'; " +
            "fi; exec /bin/bash -l"
  }
}
