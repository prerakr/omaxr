// From Omalauncher's upgrade/ManagedFiles.kt (MIT, Simon Schubert and contributors).
package dev.omalauncher.upgrade

import java.io.File

fun writeAtomically(
    file: File,
    bytes: ByteArray,
    executable: Boolean = false,
) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, ".${file.name}.tmp")
    tmp.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }
    if (executable) tmp.setExecutable(true, false)
    if (!tmp.renameTo(file)) {
        tmp.delete()
        error("can't replace $file")
    }
}
