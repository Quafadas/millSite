package io.github.quafadas.millSite

import mill.api.Discover
import mill.api.Task
import mill.api.Task.Simple
import mill.scalalib.JavaModule
import mill.scalalib.ScalaModule
import mill.scalalib.UnidocModule
import mill.testkit.TestRootModule
import mill.testkit.UnitTester
import mill.util.TokenReaders.*
import pink.cozydev.protosearch.MultiIndex
import pink.cozydev.protosearch.SearchRequest
import pink.cozydev.protosearch.Searcher
import scodec.bits.BitVector
import utest.*

object SearchTests extends TestSuite:

  private val resourceFolder = os.Path(sys.env("MILL_TEST_RESOURCE_DIR"))

  /** Paths of the pages matching `query`, best first, as the browser would find them. */
  private def search(siteRoot: os.Path, query: String): List[String] =
    val bytes = os.read.bytes(siteRoot / "search" / "searchIndex.idx")
    val index = MultiIndex.codec.decodeValue(BitVector(bytes)).require
    Searcher
      .default(index)
      .search(SearchRequest(query, 10, 0, Some(Nil), None, lastTermPrefix = true))
      .fold(err => throw new Exception(err), _.map(_.fields("path")))
  end search

  /** Links of the definitions matching `query` in an API index, best first. */
  private def searchApi(index: Array[Byte], query: String): List[String] =
    Searcher
      .default(MultiIndex.codec.decodeValue(BitVector(index)).require)
      .search(SearchRequest(query, 10, 0, Some(Nil), None, lastTermPrefix = true))
      .fold(err => throw new Exception(err), _.map(_.fields("link")))

  def tests: Tests = Tests {
    test("search is on by default, and finds pages") {
      object build extends TestRootModule with LaikaModule:
        val unidocs = new UnidocModule:
          override def scalaVersion: Simple[String] = Config.scalaVersion
          override def unidocDocumentTitle: Simple[String] = "Search Test API"

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, resourceFolder / "search_basic").scoped { eval =>
        val Right(result) = eval(build.generateSite).runtimeChecked
        val siteRoot = result.value.path

        assert(search(siteRoot, "marmalade") == List("guide/install"))
        assert(search(siteRoot, "marma") == List("guide/install"))
        assert(search(siteRoot, "generation") == List("index"))
        assert(search(siteRoot, "nonexistent").isEmpty)

        // the search box is on every page, and its scripts are linked relative to the page
        val indexHtml = os.read(siteRoot / "index.html")
        assert(indexHtml.contains("search-top-bar"))
        assert(indexHtml.contains("\"search/search.js\""))
        val nestedHtml = os.read(siteRoot / "guide" / "install.html")
        assert(nestedHtml.contains("search-top-bar"))
        assert(nestedHtml.contains("\"../search/search.js\""))

        Seq("protosearch.js", "search.js", "worker.js", "docs.js", "search-helium.css").foreach { f =>
          assert(os.exists(siteRoot / "search" / f))
        }
      }
    }

    test("notebook pages are searchable, but not the scripts in them") {
      object build extends TestRootModule with LaikaModule:
        val unidocs = new UnidocModule:
          override def scalaVersion: Simple[String] = Config.scalaVersion
          override def unidocDocumentTitle: Simple[String] = "Search Test API"

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, resourceFolder / "notebook_basic").scoped { eval =>
        val Right(result) = eval(build.generateSite).runtimeChecked
        val siteRoot = result.value.path

        val html = os.read(siteRoot / "example.html")
        assert(html.contains("vegaEmbed"))
        assert(search(siteRoot, "example").contains("example"))
        assert(search(siteRoot, "vegaEmbed").isEmpty)
      }
    }

    test("enableSearch = false leaves search out") {
      object build extends TestRootModule with SiteModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion
        override def enableSearch: Simple[Boolean] = Task(false)

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, resourceFolder / "search_basic").scoped { eval =>
        val Right(result) = eval(build.siteGen).runtimeChecked
        val siteRoot = result.value.path

        assert(os.exists(siteRoot / "index.html"))
        assert(!os.exists(siteRoot / "search"))
        assert(!os.read(siteRoot / "index.html").contains("search-top-bar"))
      }
    }

    test("the API docs are searchable, unless enableApiSearch = false") {
      trait Site extends SiteModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion

      object build extends TestRootModule with Site:
        lazy val common: ScalaModule = new ScalaModule:
          override def scalaVersion: Simple[String] = Config.scalaVersion
        override def unidocDeps: Seq[JavaModule] = Seq(common)

        lazy val off: Site = new Site:
          override def unidocDeps: Seq[JavaModule] = Seq(common)
          override def enableApiSearch: Simple[Boolean] = Task(false)

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, resourceFolder / "unidoc_example").scoped { eval =>
        val Right(result) = eval(build.siteGen).runtimeChecked
        val siteRoot = result.value.path

        val Seq(link) = searchApi(os.read.bytes(siteRoot / "search" / "apiIndex.idx"), "method").runtimeChecked
        val Array(page, anchor) = link.split('#').runtimeChecked
        assert(os.read(siteRoot / "api" / os.SubPath(page)).contains(s"id=\"$anchor\""))

        assert(os.exists(siteRoot / "search" / "api-search.js"))
        assert(os.read(siteRoot / "index.html").contains("\"search/api-search.js\""))
        assert(os.read(siteRoot / "random" / "bah2.html").contains("\"../search/api-search.js\""))

        os.copy(build.moduleDir / "docs", build.off.moduleDir / "docs", createFolders = true)
        val Right(withoutApi) = eval(build.off.siteGen).runtimeChecked
        assert(os.exists(withoutApi.value.path / "search" / "searchIndex.idx"))
        assert(!os.exists(withoutApi.value.path / "search" / "apiIndex.idx"))
        assert(!os.read(withoutApi.value.path / "index.html").contains("api-search"))
      }
    }

    test("API results are ranked by how well the name matches") {
      def definition(kind: String, name: String, signature: String, owner: String = "pkg.Site") =
        ApiSearch.Definition(s"$name.html#", name, signature, owner, kind)
      val index = ApiSearch.index(
        Seq(
          definition("def", "run", "run(search: Search): Unit"),
          definition("def", "enableSearch", "enableSearch: Boolean"),
          definition("class", "Search", "Search", "pkg"),
          definition("def", "toHTMLPage", "toHTMLPage: String")
        )
      )
      assert(searchApi(index, "search") == List("Search.html", "enableSearch.html", "run.html"))
      assert(searchApi(index, "enableS") == List("enableSearch.html"))
      assert(searchApi(index, "html") == List("toHTMLPage.html"))
      assert(searchApi(index, "Site.run") == List("run.html"))
    }

    test("Scaladoc's list of definitions is read, without its front page") {
      val data = """pages = [{"l":"index.html#","e":false,"i":"","n":"t","t":"t","d":"","k":"static","x":""},
                   |{"l":"pkg/Foo$.html#x-0","e":false,"i":"","n":"x","t":"x: Seq[Int]","d":"pkg.Foo","k":"def","x":""}];""".stripMargin
      assert(
        ApiSearch.definitions(data) == Seq(ApiSearch.Definition("pkg/Foo$.html#x-0", "x", "x: Seq[Int]", "pkg.Foo", "def"))
      )
    }
  }
end SearchTests
