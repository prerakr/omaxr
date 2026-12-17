// Adapted from OmaLauncher's linux/Proot.kt (MIT, Copyright (c) 2026 Simon Schubert and contributors).
package dev.omaxr.linux

import android.content.Context
import java.io.File
import java.util.TimeZone

/**
 * Runs Arch Linux ARM under proot. proot, its loader and talloc ship as lib*.so in jniLibs, because an
 * app targeting API 29+ may only exec files from nativeLibraryDir.
 */
class Proot(context: Context) {
  private val nativeDir = File(context.applicationInfo.nativeLibraryDir)
  val filesDir: File = context.filesDir
  val rootfs = File(filesDir, "arch")
  val tmpDir = File(filesDir, "tmp")
  val home = File(rootfs, "root")

  /** A listable stand-in for /sys: apps may only read /sys/devices/system/cpu. */
  private val sysDir = File(filesDir, "sys")

  /** Where proot keeps hard links, which Android denies apps (--link2symlink). */
  private val linkStore = File(rootfs, "var/lib/proot/l2s")

  val prootBinary = File(nativeDir, "libproot.so")
  private val loader = File(nativeDir, "libproot-loader.so")

  val available: Boolean
    get() = prootBinary.isFile && loader.isFile

  /** Call before any guest runs. */
  fun prepare() {
    tmpDir.deleteRecursively()
    tmpDir.mkdirs()
    for (sub in listOf("devices/system/cpu", "class", "block", "bus", "dev", "fs", "kernel")) {
      File(sysDir, sub).mkdirs()
    }
    File(rootfs, "var/lib/pacman/db.lck").delete()
  }

  /** argv for proot running [guestArgv] inside the rootfs, argv[0] included, with [extraEnv] set. */
  fun argv(guestArgv: List<String>, extraEnv: List<String> = emptyList()): List<String> =
      listOf(
          prootBinary.path,
          "--kill-on-exit",
          "--link2symlink",
          "-0",
          "-r",
          rootfs.path,
          "-b",
          "/dev",
          "-b",
          "/proc",
          "-b",
          "${sysDir.path}:/sys",
          "-b",
          "/sys/devices/system/cpu",
          "-b",
          "${tmpDir.path}:/tmp",
          "-b",
          "${tmpDir.path}:/dev/shm",
          "-w",
          GUEST_HOME,
          "/usr/bin/env",
          "-i",
          "HOME=$GUEST_HOME",
          "USER=root",
          "LANG=C.UTF-8",
          "TZ=${TimeZone.getDefault().id}",
          "TERM=xterm-256color",
          "COLORTERM=truecolor",
          "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin:/root/.local/bin",
          "DISABLE_AUTOUPDATER=1",
      ) + extraEnv + guestArgv

  /** Environment for the proot process itself (not the guest: env -i above clears it). */
  fun env(): List<String> {
    val env =
        mutableListOf(
            "PROOT_LOADER=${loader.path}",
            "PROOT_TMP_DIR=${tmpDir.path}",
            "LD_LIBRARY_PATH=${nativeDir.path}",
            // OmaLauncher's patched proot pins syscall-heavy tracees and has a fast lane that needs its
            // LD_PRELOAD library in the guest; this prototype doesn't install that library.
            "PROOT_FASTPATH=off",
        )
    // The real path: proot compares it with the ones it resolved, and /data/user/0 is a symlink.
    if (rootfs.isDirectory && (linkStore.isDirectory || linkStore.mkdirs())) {
      env += "PROOT_L2S_DIR=${linkStore.canonicalPath}"
    }
    return env
  }

  /** A non-interactive guest `sh -c script`, for setup steps. */
  fun process(script: String): ProcessBuilder =
      ProcessBuilder(argv(listOf("/bin/sh", "-c", script))).apply {
        environment().clear()
        for (kv in env()) {
          val i = kv.indexOf('=')
          environment()[kv.substring(0, i)] = kv.substring(i + 1)
        }
        redirectErrorStream(true)
      }

  companion object {
    const val GUEST_HOME = "/root"
  }
}
