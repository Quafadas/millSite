package io.github.quafadas.millSite

import mill.*
import mill.api.Discover
import mill.api.Task.Simple
import mill.scalalib.*
import mill.scalalib.publish.*
import mill.testkit.TestRootModule
import mill.testkit.UnitTester
import utest.*

object UnidocTests extends TestSuite:
  def tests: Tests = Tests {
    test("unidoc included in site basic processes mdoc") {

      object build extends TestRootModule with SiteModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion
        lazy val common: ScalaModule = new ScalaModule:
          def scalaVersion: Simple[String] = Config.scalaVersion

        override def unidocDeps: Seq[JavaModule] = Seq(common)
        override def latestVersion: Simple[String] = "1.2.3"
        override def unidocSourceUrl: Simple[Option[String]] = Some("https://example.com/blob/main/")
        override def unidocOptions: Simple[Seq[String]] = Seq("-project-footer", "Footer from unidocOptions")

        lazy val millDiscover = Discover[this.type]
      end build

      val resourceFolder = os.Path(sys.env("MILL_TEST_RESOURCE_DIR"))

      UnitTester(build, resourceFolder / "unidoc_example").scoped { eval =>

        val Right(_) = eval(build.common.compile).runtimeChecked

        val Right(_) = eval(build.laika.includeApi).runtimeChecked

        val Right(_) = eval(build.laika.helium).runtimeChecked
        val Right(checkApi) = eval(build.laika.stageSite).runtimeChecked
        val apiDocPath = checkApi.value.path

        assert(os.exists(apiDocPath / "api" / "index.html"))

        val Right(_) = eval(build.laika.unidocs.unidocLocal).runtimeChecked

        val Right(_) = eval(build.mdocModule.mdoc2).runtimeChecked

        val Right(site) = eval(build.siteGen).runtimeChecked
        val index = os.read(site.value.path / "api" / "index.html")
        assert(index.contains("<title>common</title>"))
        assert(index.contains("1.2.3"))
        assert(index.contains("Footer from unidocOptions"))

        val apiPages = os.walk(site.value.path / "api").filter(_.ext == "html").map(os.read(_))
        assert(apiPages.exists(_.contains("https://example.com/blob/main/common/src/FooPackage.scala#L3\"")))
      }
    }

    test("the title defaults to the library's name") {
      trait Library extends ScalaModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion

      trait Published extends Library with PublishModule:
        override def publishVersion: Simple[String] = "1.0.0"
        override def pomSettings: Simple[PomSettings] = PomSettings("", "", "", Nil, VersionControl(), Nil)

      trait Site extends SiteModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion
        override def latestVersion: Simple[String] = "0.0.0"

      object build extends TestRootModule:
        lazy val core: Published = new Published:
          override def artifactName: Simple[String] = "foo-core"
        lazy val io: Published = new Published {}
        lazy val examples: Library = new Library {}

        lazy val single: Site = new Site:
          override def unidocDeps: Seq[JavaModule] = Seq(examples, core)
        lazy val unpublished: Site = new Site:
          override def unidocDeps: Seq[JavaModule] = Seq(examples)
        lazy val several: Site = new Site:
          override def unidocDeps: Seq[JavaModule] = Seq(core, io)
        lazy val severalWithRepo: Site = new Site:
          override def unidocDeps: Seq[JavaModule] = Seq(core, io)
          override def repoLink: Simple[String] = "https://github.com/you/foo/"

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, null).scoped { eval =>
        def title(site: Site) = eval(site.unidocTitle).runtimeChecked match
          case Right(result) => result.value
        assert(title(build.single) == "foo-core")
        assert(title(build.unpublished) == "examples")
        assert(title(build.several) == "foo-core")
        assert(title(build.severalWithRepo) == "foo")

        // source links need to know the repository
        def sourceUrl(site: Site) = eval(site.unidocSourceUrl).runtimeChecked match
          case Right(result) => result.value
        assert(sourceUrl(build.several).isEmpty)
        assert(sourceUrl(build.severalWithRepo).contains("https://github.com/you/foo/blob/HEAD"))

        // there is no release yet
        val Right(version) = eval(build.single.unidocVersion).runtimeChecked
        assert(version.value.isEmpty)
      }
    }
  }
end UnidocTests
