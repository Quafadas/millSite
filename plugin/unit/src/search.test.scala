package io.github.quafadas.millSite

import mill.api.Discover
import mill.api.Task
import mill.api.Task.Simple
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
  }
end SearchTests
