package dev.omaxr.workspace

import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSessionClient
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {
  private val columns = 40

  private fun screen(text: String): TerminalEmulator {
    val output =
        object : TerminalOutput() {
          override fun write(data: ByteArray, offset: Int, count: Int) {}

          override fun titleChanged(oldTitle: String?, newTitle: String?) {}

          override fun onCopyTextToClipboard(text: String?) {}

          override fun onPasteTextFromClipboard() {}

          override fun onBell() {}

          override fun onColorsChanged() {}
        }
    val client =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TerminalSessionClient::class.java)) { _, _, _ -> null }
            as TerminalSessionClient
    val emulator = TerminalEmulator(output, columns, 10, 100, client)
    val bytes = text.replace("\n", "\r\n").toByteArray()
    emulator.append(bytes, bytes.size)
    return emulator
  }

  private fun at(text: String, column: Int, row: Int) = screen(text).let { Links.at(it.screen, columns, column, row) }

  @Test
  fun plainLinkWithoutTrailingPunctuation() {
    assertEquals("https://example.com/a?b=1", at("see https://example.com/a?b=1.", 10, 0))
  }

  @Test
  fun tapBesideALinkFindsNothing() {
    assertNull(at("see https://example.com/a", 1, 0))
  }

  @Test
  fun linkTheTerminalWrapped() {
    val url = "https://claude.ai/oauth/authorize?code=true&client_id=abc123&state=xyz789"
    assertEquals(url, at(url, 5, 0))
    assertEquals(url, at(url, 5, 1))
  }

  @Test
  fun linkAnAppBrokeAcrossLines() {
    val url = "https://claude.ai/oauth/authorize?code=true&client_id=abc123&state=xyz789"
    val broken = url.take(columns) + "\n" + url.drop(columns)
    assertEquals(url, at(broken, 5, 0))
    assertEquals(url, at(broken, 5, 1))
  }

  @Test
  fun bareLocalhostGetsAScheme() {
    assertEquals("http://localhost:5173/", at("  ➜  Local:   localhost:5173/", 20, 0))
  }

  @Test
  fun closingBracketOnlyWhenOneOpened() {
    assertEquals("https://en.wikipedia.org/wiki/Foo_(bar)", at("(https://en.wikipedia.org/wiki/Foo_(bar))", 10, 0))
  }
}
