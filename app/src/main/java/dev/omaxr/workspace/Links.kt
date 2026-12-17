package dev.omaxr.workspace

import com.termux.terminal.TerminalBuffer

/** Finds the link under a tap in the terminal, including links an app broke across lines. */
object Links {
  private val URL = Regex("""(?:https?|file)://[^\s<>"'`│┃|]+""")
  private val BARE_LOCAL = Regex("""(?:localhost|127\.0\.0\.1|0\.0\.0\.0):\d{2,5}(?:/[^\s<>"'`│┃|]*)?""")
  private val URL_CHARS = Regex("""^[A-Za-z0-9%/?=&._~:+#@!$*,;\[\]()-]+""")

  /**
   * The link at [column], [row] (rows as the emulator counts them, negative in scrollback), or null.
   * The terminal joins lines it wrapped itself; apps like Claude Code break long lines on their own,
   * so a link that runs to the right edge is followed onto the next row.
   */
  fun at(screen: TerminalBuffer, columns: Int, column: Int, row: Int): String? {
    val word = screen.getWordAtLocation(column, row) ?: return null
    find(word)?.let { url ->
      return if (endsAtEdge(screen, columns, row, word)) url + continuation(screen, columns, row) else url
    }
    // Tapped on the continuation of a link that started on an earlier row.
    var start = row - 1
    var tail = word.trim()
    while (start >= row - 6) {
      val line = line(screen, columns, start)
      if (line.length < columns - 2) return null
      val last = line.substringAfterLast(' ')
      val joined = last + tail
      find(joined)?.let { url -> return if (endsAtEdge(screen, columns, row, word)) url + continuation(screen, columns, row) else url }
      tail = joined
      start--
    }
    return null
  }

  private fun find(text: String): String? {
    URL.find(text)?.let { return trimEnd(it.value) }
    BARE_LOCAL.find(text)?.let { return "http://" + trimEnd(it.value) }
    return null
  }

  /** Sentence punctuation after a link isn't part of it; a closing bracket is only if one opened. */
  private fun trimEnd(url: String): String {
    var u = url.trimEnd('.', ',', ';', ':', '!', '?', '\'', '"')
    while (u.endsWith(')') && u.count { it == ')' } > u.count { it == '(' }) u = u.dropLast(1)
    while (u.endsWith(']') && u.count { it == ']' } > u.count { it == '[' }) u = u.dropLast(1)
    return u
  }

  private fun line(screen: TerminalBuffer, columns: Int, row: Int): String =
      try {
        screen.getSelectedText(0, row, columns, row).trimEnd()
      } catch (e: Exception) {
        ""
      }

  private fun endsAtEdge(screen: TerminalBuffer, columns: Int, row: Int, word: String): Boolean {
    val line = line(screen, columns, row)
    return line.length >= columns - 2 && line.endsWith(word.trim())
  }

  /** What follows on the next rows, while each row before it is full to the edge. */
  private fun continuation(screen: TerminalBuffer, columns: Int, row: Int): String {
    val more = StringBuilder()
    var r = row + 1
    while (r <= row + 6) {
      val next = line(screen, columns, r).trimStart()
      val piece = URL_CHARS.find(next)?.value ?: break
      more.append(piece)
      if (piece.length < next.length || line(screen, columns, r).length < columns - 2) break
      r++
    }
    return trimEnd(more.toString())
  }
}
