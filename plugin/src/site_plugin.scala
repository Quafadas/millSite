package io.github.quafadas.millSite

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import fs2.concurrent.Topic
import io.github.quafadas.sjsls.LiveServerConfig
import mill.*
import mill.api.BuildCtx
import mill.api.Task.Simple
import mill.scalajslib.api.ESModuleImportMapping
import mill.scalalib.*
import mill.util.VcsVersion
import os.Path

/** The main Mill module trait for generating documentation sites.
  *
  * `SiteModule` is the primary entry point for building documentation sites. It orchestrates [[MdocModule]],
  * [[LaikaModule]], and [[UnidocModule]] to produce a complete static site with:
  *   - Typesafe Scala code examples (via Mdoc)
  *   - Markdown to HTML transformation (via Laika)
  *   - API documentation (via Unidoc/Scaladoc)
  *   - Live-reload development server
  *
  * ==Features==
  *   - Single entry point combining all documentation tools
  *   - Built-in live-reload server for rapid documentation iteration
  *   - Site variable substitution for version numbers and links
  *   - Optional Scala.js support for interactive examples
  *   - Configurable Helium theme with navigation
  *
  * ==Usage==
  * Mix this trait into your Mill build:
  *
  * {{{
  * object site extends SiteModule {
  *   override def scalaVersion = "3.9.0"
  *   override def unidocDeps = Seq(myLibrary)
  *   override def repoLink = Task("https://github.com/you/repo")
  * }
  * }}}
  *
  * ==Commands==
  *   - `mill site.siteGen` - Generate the complete site
  *   - `mill site.serve` - Start live-reload development server
  *
  * @see
  *   [[MdocModule]] for Mdoc configuration
  * @see
  *   [[LaikaModule]] for Laika/theme configuration
  * @see
  *   [[UnidocModule]] for API documentation configuration
  */
trait SiteModule extends Module:

  /** Optional Scala.js module for interactive code examples.
    *
    * Override with a [[SiteJSModule]] instance to enable Scala.js code blocks in documentation. When `None`, JS code
    * blocks are disabled.
    */
  lazy val jsSiteModule = Option.empty[SiteJSModule]

  /** Topic for publishing live-reload update notifications.
    *
    * Used internally by the development server to trigger browser refresh via Server-Sent Events when documentation
    * changes.
    */
  lazy val updateServer = Topic[IO, Unit].unsafeRunSync()

  /** Default directory for documentation source files.
    *
    * Points to `docs/` under the module directory. This is used as the input for Mdoc processing.
    */
  lazy val defaultInternalDocDir = super.moduleDir / "docs"

  /** Modules to include in API documentation generation.
    *
    * List the modules whose sources should be documented with Scaladoc. If empty, API documentation generation is
    * skipped.
    *
    * @return
    *   sequence of modules to document
    */
  def unidocDeps: Seq[JavaModule] = Seq.empty

  /** Title for the generated API documentation.
    *
    * Displayed in the Scaladoc header and navigation. Defaults to the name your library is published under, which is the
    * `artifactName` of the module in [[unidocDeps]]. Modules that aren't published are ignored, unless none are. With
    * several modules, it's the name of the repository in [[repoLink]], or of the first module if that isn't set.
    *
    * @return
    *   the API documentation title
    */
  def unidocTitle: Simple[String] = Task {
    val names = Task.traverse(titleModules)(_.artifactName)()
    val repoName = repoLink().stripSuffix("/").stripSuffix(".git").split('/').lastOption.filter(_.nonEmpty)
    (if names.sizeIs > 1 then repoName else None).orElse(names.headOption).getOrElse("API")
  }

  private def titleModules: Seq[JavaModule] =
    val published = unidocDeps.filter(_.isInstanceOf[PublishModule])
    if published.nonEmpty then published else unidocDeps
  end titleModules

  /** Version shown in the API documentation, next to the title.
    *
    * Defaults to [[latestVersion]], or nothing if there is no release yet.
    *
    * @return
    *   the version, or `None` to leave it out
    */
  def unidocVersion: Simple[Option[String]] = Task(Some(latestVersion()).filter(_ != "0.0.0"))

  /** Where the API documentation links to for the source code, or `None` to leave the links out.
    *
    * The path of each file, relative to the root of the build, and the line number are added to the end, as in
    * `https://github.com/you/foo/blob/main/foo/src/Foo.scala#L3`. Defaults to the default branch of [[repoLink]] if
    * that's on GitHub, and to `None` otherwise.
    *
    * @return
    *   the start of the URL of each source file
    */
  def unidocSourceUrl: Simple[Option[String]] = Task {
    Option.when(repoLink().startsWith("https://github.com/"))(
      s"${repoLink().stripSuffix("/").stripSuffix(".git")}/blob/HEAD"
    )
  }

  /** Extra options for Scaladoc, such as `-private` or `-skip-by-regex:internal`.
    *
    * @return
    *   sequence of Scaladoc options
    */
  def unidocOptions: Simple[Seq[String]] = Task(Seq.empty[String])

  /** URL to the project's source repository.
    *
    * Used for the GitHub icon link in the site navigation bar. Empty by default, which leaves the icon out.
    *
    * @return
    *   the repository URL string
    */
  def repoLink: Simple[String] = Task("")

  /** The URL the site is published at, such as `https://you.github.io/foo`. Empty by default, which leaves it unset.
    *
    * @return
    *   the base URL of the site
    * @see
    *   [[LaikaModule.baseUrl]]
    */
  def baseUrl: Simple[String] = Task("")

  /** The latest release version of your library.
    *
    * Defaults to the most recent Git tag (without the 'v' prefix). Used in site templates and available as the
    * `VERSION` site variable.
    *
    * @return
    *   the version string
    */
  def latestVersion: Simple[String] = Task {
    VcsVersion.vcsState().lastTag.getOrElse("0.0.0").stripPrefix("v")
  }

  /** Resource directories available to the code examples.
    *
    * They are on the classpath when the examples run, but aren't copied to the site. To publish a file, put it in the
    * docs. Defaults to a `resources/` subdirectory under the module.
    *
    * @return
    *   sequence of resource directory sources
    */
  def resources = Task.Sources(super.moduleDir / "resources")

  /** System properties to set while Mdoc runs, as `-Dkey=value` arguments.
    *
    * Other JVM flags, such as memory settings, are ignored, as Mdoc runs inside Mill.
    *
    * @return
    *   sequence of JVM arguments
    */
  def forkArgs: Simple[Seq[String]] = Task(Seq.empty[String])

  /** Optional path to an ES module import map file.
    *
    * Used for Scala.js import resolution when using external JS dependencies.
    *
    * @return
    *   optional PathRef to the import map JSON file
    */
  def pathToImportMap: T[Option[PathRef]] = None

  /** The Scala version for documentation compilation.
    *
    * There is no default, so the build doesn't compile until you set this. The version should match the Scala version used by the library
    * being documented.
    *
    * @return
    *   the Scala version string (e.g., "3.3.1")
    */
  def scalaVersion: Simple[String]

  /** Site variables for Mdoc substitution.
    *
    * Key-value pairs available in Markdown files using `@KEY@` syntax. By default includes `VERSION` set to
    * [[latestVersion]].
    *
    * @return
    *   sequence of (key, value) pairs
    */
  def mdocSiteVariables: Simple[Seq[(String, String)]] = Task(Seq("VERSION" -> latestVersion()))

  /** Whether to render Jupyter notebooks (`.ipynb`) in the docs as site pages.
    *
    * Notebooks are rendered from the outputs already stored in them; nothing is executed. Defaults to `true`.
    *
    * @return
    *   true to render notebooks
    * @see
    *   [[LaikaModule.renderNotebooks]]
    */
  def renderNotebooks: Simple[Boolean] = Task(true)

  /** Options controlling how notebooks are rendered, e.g. whether to keep the `.ipynb` downloadable.
    *
    * @return
    *   the notebook rendering options
    * @see
    *   [[NotebookOptions]]
    */
  def notebookOptions: Simple[NotebookOptions] = Task(NotebookOptions())

  /** Whether to add full-text search of the docs to the site. Defaults to `true`.
    *
    * @return
    *   true to add search
    * @see
    *   [[LaikaModule.enableSearch]]
    */
  def enableSearch: Simple[Boolean] = Task(true)

  /** Whether the site's search also finds definitions in the API docs. Defaults to `true`.
    *
    * @return
    *   true to search the API docs
    * @see
    *   [[LaikaModule.enableApiSearch]]
    */
  def enableApiSearch: Simple[Boolean] = Task(true)

  /** ES module import mappings for Scala.js.
    *
    * Configures how ES module imports are resolved when using Scala.js code blocks. Useful for mapping Scala.js facade
    * imports to CDN URLs.
    *
    * @return
    *   sequence of import mappings
    */
  def scalaJSImportMap: Simple[Seq[ESModuleImportMapping]] = Task {
    Seq.empty[ESModuleImportMapping]
  }

  /** The Mdoc module for processing `.mdoc.md` files.
    *
    * Pre-configured [[MdocModule]] that inherits settings from this `SiteModule`:
    *   - Uses [[scalaVersion]] and [[scalaJSImportMap]]
    *   - Reads from [[defaultInternalDocDir]]
    *   - Applies [[mdocSiteVariables]] for substitution
    *   - Includes [[unidocDeps]] as module dependencies
    *   - Adds [[resources]] to compilation resources
    */
  val mdocModule: MdocModule = new MdocModule:

    override val jsSiteModule = SiteModule.this.jsSiteModule.getOrElse(
      new SiteJSModule:
        override def scalaVersion: Simple[String] = SiteModule.this.scalaVersion
        override def scalaJSVersion: Simple[String] = Task(Versions.scalaJsVersion)
        override def scalaJSImportMap: Simple[Seq[ESModuleImportMapping]] = SiteModule.this.scalaJSImportMap()
    )
    override def scalaVersion: Simple[String] = SiteModule.this.scalaVersion
    override def mdocDir = defaultInternalDocDir

    override def siteVariables: Simple[Seq[(String, String)]] = mdocSiteVariables()

    override def forkArgs: Simple[Seq[String]] = Task(super.forkArgs() ++ SiteModule.this.forkArgs())
    override def docDir: Simple[PathRef] = Task.Source(mdocDir)

    override def moduleDeps: Seq[JavaModule] = unidocDeps

    override def compileResources = Task(super.compileResources() ++ SiteModule.this.resources())
    override def resources = Task(super.resources() ++ SiteModule.this.resources())

  /** The Laika module for Markdown to HTML transformation.
    *
    * Pre-configured [[LaikaModule]] that:
    *   - Takes input from [[mdocModule.mdoc2]] (processed Mdoc output)
    *   - Includes API docs from [[unidocDeps]] via nested [[UnidocModule]]
    *   - Uses [[repoLink]] for GitHub navigation icon
    *   - Applies [[latestVersion]] for template substitution
    *   - Renders notebooks according to [[renderNotebooks]] and [[notebookOptions]]
    *   - Adds search according to [[enableSearch]]
    */
  val laika = new LaikaModule:
    override val unidocs = new UnidocModule:
      override def scalaVersion: Simple[String] = SiteModule.this.scalaVersion
      override def moduleDeps: Seq[JavaModule] = laikaUnidocDeps
      override def unidocDocumentTitle: Simple[String] = unidocTitle()
      override def unidocVersion: Simple[Option[String]] = SiteModule.this.unidocVersion()
      // Not using Mill's unidocSourceUrl, as its links contain the folder Scaladoc runs in instead of starting at the
      // root of the build.
      override def unidocOptions: Simple[Seq[String]] = Task {
        val sourceLinks = SiteModule.this.unidocSourceUrl().toSeq.flatMap { url =>
          // the path starts with a slash
          Seq("-source-links", s"${url.stripSuffix("/")}€{FILE_PATH_EXT}#L€{FILE_LINE}")
        }
        sourceLinks ++ SiteModule.this.unidocOptions()
      }

      // Don't run scaladoc when there is nothing to document. The condition has to be outside the tasks, as a task runs
      // everything it mentions, even in a branch that isn't taken.
      override def unidocLocal: Simple[PathRef] =
        if moduleDeps.nonEmpty then super.unidocLocal else Task(PathRef(Task.dest))

      override def unidocSite: Simple[PathRef] =
        if moduleDeps.nonEmpty then super.unidocSite else Task(PathRef(Task.dest))

    override def inputDir: Simple[PathRef] = mdocModule.mdoc2()
    override def laikaUnidocDeps: Seq[JavaModule] = unidocDeps

    override def repoUrl: Simple[String] = repoLink()

    override def baseUrl: Simple[String] = SiteModule.this.baseUrl()

    override def latestVersion: Simple[String] = SiteModule.this.latestVersion()

    override def renderNotebooks: Simple[Boolean] = SiteModule.this.renderNotebooks()

    override def notebookOptions: Simple[NotebookOptions] = SiteModule.this.notebookOptions()

    override def enableSearch: Simple[Boolean] = SiteModule.this.enableSearch()

    override def enableApiSearch: Simple[Boolean] = SiteModule.this.enableApiSearch()

  /** Generates the complete documentation site.
    *
    * This is the main task for site generation. It:
    *   1. Processes `.mdoc.md` files through [[mdocModule]]
    *   2. Transforms Markdown to HTML via [[laika]]
    *   3. Includes API documentation (if [[unidocDeps]] is non-empty)
    *   4. Notifies the live-reload server of changes
    *
    * @return
    *   PathRef to the generated site directory
    */
  def siteGen = Task {
    val _ = mdocModule.mdoc2()
    val site = laika.generateSite()
    updateServer.publish1(println("publishing update")).unsafeRunSync()
    site
  }

  /** Returns the path to the generated site as a string.
    *
    * Convenience task that extracts the path from [[siteGen]] for use in server configuration.
    *
    * @return
    *   absolute path string to the site directory
    */
  def sitePathOnly = Task {
    siteGen().path.toString
  }

  /** The port number for the live-reload development server.
    *
    * Defaults to 8080. Override to use a different port.
    *
    * @return
    *   the server port number
    */
  def port = Task {
    8080
  }

  /** Whether to automatically open a browser when starting the server.
    *
    * Defaults to `true`. Set to `false` to disable auto-open.
    *
    * @return
    *   true to open browser, false otherwise
    */
  def openBrowser = Task {
    true
  }

  /** Log level for the development server.
    *
    * Controls verbosity of server output. One of "trace", "debug", "info", "warn" or "error". Defaults to "info".
    *
    * @return
    *   the log level string
    */
  def logLevel = Task {
    "info"
  }

  /** Creates the live server configuration.
    *
    * Configures [[io.github.quafadas.sjsls.LiveServerConfig]] with:
    *   - Port from [[port]]
    *   - Site directory from [[sitePathOnly]]
    *   - Browser auto-open controlled by [[openBrowser]]
    *   - Log level from [[logLevel]]
    *   - Live-reload via [[updateServer]] topic
    *
    * @return
    *   configured LiveServerConfig for the development server
    */
  def lcs = Task.Anon {
    val port_ = port()
    val sitePathOnly_ = sitePathOnly()
    BuildCtx.withFilesystemCheckerDisabled {
      LiveServerConfig(
        baseDir = None, // typically this would be a build tool here
        port =
          com.comcast.ip4s.Port.fromInt(port_).getOrElse(throw new IllegalArgumentException(s"invalid port: ${port_}")),
        logLevel = logLevel(),
        indexHtmlTemplate = Some(sitePathOnly_),
        buildTool = io.github.quafadas.sjsls.NoBuildTool(),
        openBrowserAt = "/index.html",
        preventBrowserOpen = !openBrowser(),
        customRefresh = Some(updateServer)
      )
    }
  }

  /** Starts the live-reload development server.
    *
    * Launches an HTTP server that:
    *   - Serves the generated site from [[siteGen]]
    *   - Watches for changes and triggers browser refresh
    *   - Opens a browser automatically (unless [[openBrowser]] is false)
    *
    * The server runs as a Mill worker task and stays alive until stopped. Access the site at
    * `http://localhost:<port>/index.html`.
    *
    * @return
    *   the RefreshServer worker instance
    */
  def serve = Task.Worker {

    BuildCtx.withFilesystemCheckerDisabled {
      new RefreshServer(lcs())
    }
  }

  /** Wrapper class for the live-reload HTTP server.
    *
    * Manages the lifecycle of the sjsls LiveServer, providing automatic cleanup via AutoCloseable.
    *
    * @param lcs
    *   the server configuration
    */
  class RefreshServer(lcs: LiveServerConfig) extends AutoCloseable:
    // Run once: `allocated` starts a new server every time it is run, so close() has to use the finalizer from this run.
    private val (_, shutdown) = io.github.quafadas.sjsls.LiveServer.main(lcs).allocated.unsafeRunSync()

    override def close(): Unit =
      // This is the shutdown hook for http4s
      println("Shutting down server...")
      shutdown.unsafeRunSync()
    end close
  end RefreshServer

end SiteModule
