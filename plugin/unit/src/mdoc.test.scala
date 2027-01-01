package io.github.quafadas.millSite

import mill.api.Discover
import mill.api.Task.Simple
import mill.testkit.TestRootModule
import mill.testkit.UnitTester
import mill.util.TokenReaders.*
import utest.*

object MdocTests extends TestSuite:
  def tests: Tests = Tests {
    test("mdoc basic processes mdoc") {
      object build extends TestRootModule with MdocModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion

        override def siteVariables: Simple[Seq[(String, String)]] = Seq(("VERSION", "1.2.3"))

        lazy val millDiscover = Discover[this.type]
      end build

      val resourceFolder = os.Path(sys.env("MILL_TEST_RESOURCE_DIR"))

      UnitTester(build, resourceFolder / "mdoc_basic").scoped { eval =>
        val Right(result) = eval(build.mdoc2).runtimeChecked
        println(result)
        val resultPath = result.value.path
        assert(
          os.exists(resultPath / "hi.mdoc.md")
        )
        assert(
          os.exists(resultPath / "random" / "folder" / "nested.mdoc.md")
        )
        assert(
          os.read.lines(resultPath / "hi.mdoc.md").mkString("").contains("FooPackage.FooObj.fooMethod")
        )
        assert(
          os.read.lines(resultPath / "hi.mdoc.md").mkString("").contains("// res1: Int = 42")
        )
        assert(
          os.read.lines(resultPath / "hi.mdoc.md").mkString("").contains("1.2.3")
        )
        assert(
          os.exists(resultPath / "assets" / "GHA_setup.png")
        )

        def runCount = eval(build.mdocWorkerRunCount).runtimeChecked match
          case Right(count) => count.value
        def hi = os.read(resultPath / "hi.mdoc.md")
        val docs = build.moduleDir / "docs"
        assert(runCount == 1)

        // nothing changed
        val Right(_) = eval(build.mdoc2).runtimeChecked
        assert(runCount == 1)

        // assets are copied without running mdoc
        os.write(docs / "assets" / "new.txt", "new")
        val Right(_) = eval(build.mdoc2).runtimeChecked
        assert(runCount == 1)
        assert(os.exists(resultPath / "assets" / "new.txt"))
        assert(hi.contains("// res1: Int = 42"))

        // editing one page keeps the others
        os.write.append(docs / "bah.md", "\n\nEdited\n")
        val Right(_) = eval(build.mdoc2).runtimeChecked
        assert(runCount == 2)
        assert(os.read(resultPath / "bah.md").contains("Edited"))
        assert(hi.contains("// res1: Int = 42"))

        // changing the library runs the examples again, though no page changed
        val library = build.moduleDir / "src" / "FooPackage.scala"
        os.write.over(library, os.read(library).replace("42", "43"))
        val Right(_) = eval(build.mdoc2).runtimeChecked
        assert(runCount == 3)
        assert(hi.contains("// res1: Int = 43"))

        // an example that no longer compiles fails the build, and is only tried once
        os.write.over(library, os.read(library).replace("fooMethod", "renamed"))
        assert(eval(build.mdoc2).isLeft)
        assert(runCount == 4)
      }
    }
  }
end MdocTests
