package io.github.quafadas.millSite

import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration

import scala.jdk.CollectionConverters.*

import com.sun.net.httpserver.SimpleFileServer
import com.sun.net.httpserver.SimpleFileServer.OutputLevel
import mill.api.Discover
import mill.api.Task.Simple
import mill.scalalib.JavaModule
import mill.scalalib.ScalaModule
import mill.testkit.TestRootModule
import mill.testkit.UnitTester
import mill.util.TokenReaders.*
import org.openqa.selenium.By
import org.openqa.selenium.chrome.ChromeDriver
import org.openqa.selenium.chrome.ChromeOptions
import org.openqa.selenium.support.ui.WebDriverWait
import utest.*

/** Uses the search of a generated site in headless Chrome. `api-search.js` relies on Protosearch's markup and worker, so
  * this is what notices when an update of Protosearch breaks it.
  */
object BrowserTests extends TestSuite:

  /** Serves `dir` while running `body`, which gets its URL. */
  private def served[T](dir: os.Path)(body: String => T): T =
    val address = new InetSocketAddress(InetAddress.getLoopbackAddress, 0)
    val server = SimpleFileServer.createFileServer(address, dir.toNIO, OutputLevel.NONE)
    server.start()
    try body(s"http://127.0.0.1:${server.getAddress.getPort}")
    finally server.stop(0)
    end try
  end served

  private def withChrome[T](body: ChromeDriver => T): T =
    val chrome = new ChromeDriver(new ChromeOptions().addArguments("--headless=new"))
    try body(chrome)
    finally chrome.quit()
    end try
  end withChrome

  def tests: Tests = Tests {
    test("the search box finds pages and API docs") {
      object build extends TestRootModule with SiteModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion
        lazy val common: ScalaModule = new ScalaModule:
          override def scalaVersion: Simple[String] = Config.scalaVersion
        override def unidocDeps: Seq[JavaModule] = Seq(common)

        lazy val millDiscover = Discover[this.type]
      end build

      UnitTester(build, os.Path(sys.env("MILL_TEST_RESOURCE_DIR")) / "unidoc_example").scoped { eval =>
        val Right(result) = eval(build.siteGen).runtimeChecked

        // In a subfolder, as on GitHub Pages, so that links can't rely on being at the root
        val root = os.temp.dir()
        os.copy(result.value.path, root / "project")

        served(root) { url =>
          withChrome { chrome =>
            val wait = new WebDriverWait(chrome, Duration.ofSeconds(10))
            def links(selector: String) =
              chrome.findElements(By.cssSelector(s"#search-modal $selector")).asScala.toSeq.map(_.getAttribute("href"))

            // A page in a folder, as its links to the scripts differ
            chrome.get(s"$url/project/random/bah2.html")
            chrome.findElement(By.id("search-top-bar")).click()
            val input = chrome.findElement(By.id("search-modal-input"))

            // Only in the pages
            input.sendKeys("hopefully")
            wait.until(_ => links(".ps-result a").nonEmpty)
            assert(links(".ps-result a").toSet == Set("bah", "random/bah2").map(p => s"$url/project/$p.html"))

            // Only in the API docs, as the last word of fooMethod
            input.clear()
            input.sendKeys("method")
            wait.until(_ => links(".api-result a").nonEmpty)
            val Seq(link) = links(".api-result a").runtimeChecked
            wait.until(_ => links(".ps-result a").isEmpty)

            // The link goes to the definition itself
            chrome.findElement(By.cssSelector(".api-result a")).click()
            wait.until(_ => chrome.getCurrentUrl == link)
            assert(link.startsWith(s"$url/project/api/FooPackage/FooObj$$.html#"))
            val anchor = link.drop(link.indexOf('#') + 1)
            wait.until(_ => !chrome.findElements(By.id(anchor)).isEmpty)
            assert(chrome.findElement(By.id(anchor)).getText.contains("fooMethod"))
          }
        }
      }
    }
  }
end BrowserTests
