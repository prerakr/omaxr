package dev.omaxr

import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Source
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * omaxr's own widgets (the seeded desk and the examples it ships) must compile. With
 * -Dowl.dirs=a;b, also reports how many widgets in other folders (the community gallery) compile.
 */
class CompileFolderTest {
  private fun compileAll(dir: File): Pair<Map<OwlKind, Int>, List<String>> {
    val ok = HashMap<OwlKind, Int>()
    val failed = ArrayList<String>()
    dir.walkTopDown().filter { it.isFile && it.name.endsWith(".owl") }.sortedBy { it.path }.forEach { f ->
      val src = f.readText()
      try {
        val p = Compiler.compile(src)
        ok.merge(p.kind, 1, Int::plus)
      } catch (e: CompileError) {
        val (line, col) = Source(src).lineCol(e.pos)
        failed += "${f.relativeTo(dir)}:$line:$col: ${e.message}"
      } catch (e: Throwable) {
        failed += "${f.relativeTo(dir)}: ${e.javaClass.simpleName}: ${e.message}"
      }
    }
    return ok to failed
  }

  @Test
  fun shippedWidgetsCompile() {
    val assets = File("../app/src/main/assets/owl")
    for (dir in listOf(File(assets, "defaults"), File(assets, "examples"))) {
      val (ok, failed) = compileAll(dir)
      println("$dir: $ok, ${failed.size} failed")
      failed.forEach { println("  $it") }
      assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }
  }

  @Test
  fun otherFolders() {
    val dirs = System.getProperty("owl.dirs")?.split(';')?.filter { it.isNotBlank() } ?: return
    for (d in dirs) {
      val (ok, failed) = compileAll(File(d))
      println("$d: compiled $ok, ${failed.size} failed")
      failed.take(40).forEach { println("  $it") }
    }
  }
}
