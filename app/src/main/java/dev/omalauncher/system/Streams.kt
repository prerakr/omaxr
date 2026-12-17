// From Omalauncher's system/Streams.kt (MIT, Simon Schubert and contributors).
package dev.omalauncher.system

import java.io.ByteArrayOutputStream
import java.io.InputStream

fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(chunk, 0, minOf(chunk.size, limit - out.size()))
        if (n < 0) break
        out.write(chunk, 0, n)
    }
    return out.toByteArray()
}
