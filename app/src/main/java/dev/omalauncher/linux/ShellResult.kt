// From Omalauncher's linux/GuestShell.kt (MIT, Simon Schubert and contributors).
package dev.omalauncher.linux

data class ShellResult(
    val out: String,
    val err: String,
    val code: Int,
) {
    val timedOut get() = code == 124
}
