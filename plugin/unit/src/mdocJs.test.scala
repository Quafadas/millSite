package io.github.quafadas.millSite

import mill.api.Discover
import mill.api.Task
import mill.api.Task.Simple
import mill.scalajslib.ScalaJSModule
import mill.scalajslib.api.ESModuleImportMapping
import mill.testkit.TestRootModule
import mill.testkit.UnitTester
import mill.util.TokenReaders.*
import utest.*

object MdocJsTests extends TestSuite:
  def tests: Tests = Tests {
    test("mdoc basic processes mdoc") {

      object build extends TestRootModule:
        val jvm = new MdocModule:
          override def scalaVersion: Simple[String] = Task(Config.scalaVersion)
          override val jsSiteModule = new SiteJSModule:
            override def scalaVersion: Simple[String] = Task(Config.scalaVersion)
            override def scalaJSVersion: Simple[String] = Task(Versions.scalaJsVersion)
            override def scalaJSImportMap: Simple[Seq[ESModuleImportMapping]] = Seq(
              ESModuleImportMapping.Prefix("BarJsPackage", "bar_js_package.js")
            )
            override def moduleDeps = Seq(js)

        val js = new ScalaJSModule:
          override def scalaVersion: Simple[String] = Task(Config.scalaVersion)
          override def scalaJSVersion: Simple[String] = Task(Versions.scalaJsVersion)

        lazy val millDiscover = Discover[this.type]
      end build

      val resourceFolder = os.Path(sys.env("MILL_TEST_RESOURCE_DIR"))

      UnitTester(build, resourceFolder / "mdoc_js").scoped { eval =>
        // TODO unit test that the import map is actually used
        val Right(_) = eval(build.jvm.jsSiteModule.mdocJsImportMap).runtimeChecked

        val Right(result) = eval(build.jvm.mdoc2).runtimeChecked
        val resultPath = result.value.path
        assert(
          os.exists(resultPath / "hi.md")
        )

        assert(
          os.read.lines(resultPath / "hi.md").mkString("").contains("BarJsPackage.BarJsObj.barMethod")
        )

        // the page's Javascript is kept when only another page changes
        val scripts = Seq("hi.md.js", "mdoc.js")
        assert(scripts.forall(f => os.exists(resultPath / f)))
        os.write(build.moduleDir / "jvm" / "docs" / "other.md", "# Other")
        val Right(_) = eval(build.jvm.mdoc2).runtimeChecked
        assert(os.exists(resultPath / "other.md"))
        assert(scripts.forall(f => os.exists(resultPath / f)))

      }
    }

    test("a Scala.js version that is too old for mdoc fails the build, rather than hanging it") {
      object build extends TestRootModule:
        val jvm = new MdocModule:
          override def scalaVersion: Simple[String] = Task(Config.scalaVersion)
          override val jsSiteModule = new SiteJSModule:
            override def scalaVersion: Simple[String] = Task(Config.scalaVersion)
            override def scalaJSVersion: Simple[String] = Task("1.22.0")
            override def moduleDeps = Seq(js)

        val js = new ScalaJSModule:
          override def scalaVersion: Simple[String] = Task(Config.scalaVersion)
          override def scalaJSVersion: Simple[String] = Task("1.22.0")

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, os.Path(sys.env("MILL_TEST_RESOURCE_DIR")) / "mdoc_js").scoped { eval =>
        val Left(failure) = eval(build.jvm.mdoc2).runtimeChecked
        assert(failure.toString.contains("or later, but scalaJSVersion is 1.22.0"))
      }
    }
  }
end MdocJsTests
