package io.github.quafadas.millSite

import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.util.concurrent.TimeUnit

import scala.util.Using

import mill.api.Discover
import mill.api.Task.Simple
import mill.testkit.TestRootModule
import mill.testkit.UnitTester
import mill.util.TokenReaders.*
import utest.*

object ServeTests extends TestSuite:

  private val freePort = Using.resource(new ServerSocket(0))(_.getLocalPort)
  private val base = s"http://localhost:$freePort"
  private val client = HttpClient.newHttpClient()

  private def get(path: String) =
    client.send(HttpRequest.newBuilder(URI.create(base + path)).build(), BodyHandlers.ofString())

  def tests: Tests = Tests {
    test("serve hosts the site and tells browsers about rebuilds") {
      object build extends TestRootModule with SiteModule:
        override def scalaVersion: Simple[String] = Config.scalaVersion
        override def latestVersion: Simple[String] = "0.0.0"
        override def port = freePort
        override def openBrowser = false
        override def logLevel = "warn"

        lazy val millDiscover = Discover[this.type]
      end build

      val resourceFolder = os.Path(sys.env("MILL_TEST_RESOURCE_DIR"))

      UnitTester(build, resourceFolder / "simple_site").scoped { eval =>
        val Right(config) = eval(build.lcs).runtimeChecked
        assert(config.value.logLevel == "warn")

        val Right(_) = eval(build.serve).runtimeChecked

        val index = get("/index.html")
        assert(index.statusCode == 200)
        // the page sends the server's build id back when it connects
        assert(index.body.contains("""meta[name="sjsls-build"]"""))
        val buildId = """<meta name="sjsls-build" content="([^"]+)">""".r.findFirstMatchIn(index.body).get.group(1)
        assert(get("/someDocs.mdoc.html").statusCode == 200)

        os.write.append(build.moduleDir / "docs" / "index.md", "\n\nEdited while serving\n")
        val Right(_) = eval(build.siteGen).runtimeChecked
        assert(get("/index.html").body.contains("Edited while serving"))

        // a page from before the edit is told to reload
        val events = client
          .sendAsync(
            HttpRequest.newBuilder(URI.create(s"$base/refresh/v1/sse?build=$buildId")).build(),
            BodyHandlers.ofInputStream()
          )
          .get(10, TimeUnit.SECONDS)
          .body
        val firstEvent = java.util.concurrent.CompletableFuture
          .supplyAsync(() => scala.io.Source.fromInputStream(events).getLines().find(_.startsWith("data:")).get)
          .get(9, TimeUnit.SECONDS) // sooner than the first KeepAlive, at 10s
        events.close()
        assert(firstEvent.contains("PageRefresh"))
      }

      // the tester closes its workers, which must free the port
      new ServerSocket(freePort).close()
    }
  }
end ServeTests
