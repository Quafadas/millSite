/** A Mill module trait that provides integration with the Laika documentation generator.
  *
  * This module enables building static documentation sites from Markdown sources, with optional API documentation
  * integration via Scaladoc. It uses the Helium theme for styling and supports live reload functionality during
  * development.
  *
  * ==Features==
  *   - Markdown to HTML transformation using Laika
  *   - GitHub Flavored Markdown support
  *   - Syntax highlighting for code blocks
  *   - Configurable Helium theme with top navigation bar
  *   - Optional API documentation integration via [[UnidocModule]]
  *   - Jupyter notebooks (`.ipynb`) rendered as pages, from their stored outputs
  *   - Full-text search in the navigation bar, via Protosearch
  *   - Server-Sent Events (SSE) based live reload support
  *
  * ==Usage==
  * Mix this trait into your Mill build module and configure the required settings:
  *
  * {{{
  * object docs extends LaikaModule {
  *   override def repoUrl = Task("https://github.com/your/repo")
  *   override def latestVersion = Task("1.0.0")
  *   val unidocs = new UnidocModule { ... }
  * }
  * }}}
  *
  * ==Directory Structure==
  * By default, documentation sources are expected in a `docs` subdirectory relative to the module directory. The
  * generated site will include:
  *   - Transformed Markdown files as HTML
  *   - API documentation under `/api/` (if enabled)
  *
  * @see
  *   [[laika.helium.Helium]] for theme configuration options
  * @see
  *   [[UnidocModule]] for API documentation generation
  */
package io.github.quafadas.millSite

import cats.data.NonEmptySet
import cats.effect.IO
import cats.effect.unsafe.implicits.global
import cats.syntax.all.*
import laika.api.*
import laika.api.bundle.BlockDirectives
import laika.api.bundle.DirectiveRegistry
import laika.ast.BlockSequence
import laika.ast.LengthUnit
import laika.ast.Path.Root
import laika.ast.RawContent
import laika.config.LaikaKeys
import laika.config.SyntaxHighlighting
import laika.format.*
import laika.helium.Helium
import laika.helium.config.*
import laika.io.syntax.*
import mill.api.*
import mill.api.BuildCtx
import mill.api.Task.Simple
import mill.scalalib.*
import pink.cozydev.protosearch.laika.IndexFormat
import pink.cozydev.protosearch.ui.SearchUI

trait LaikaModule extends Module:

  /** Sequence of Mill modules whose sources should be included in API documentation.
    *
    * Override this to include modules in the generated Scaladoc. If empty, API documentation generation is skipped.
    *
    * @return
    *   Seq of JavaModule instances to document
    */
  def laikaUnidocDeps: Seq[JavaModule] = Seq.empty

  /** The UnidocModule instance responsible for generating API documentation.
    *
    * This must be defined in your build to enable API documentation generation.
    */
  val unidocs: UnidocModule

  /** Whether to include API documentation in the generated site.
    *
    * Returns `true` if [[laikaUnidocDeps]] is non-empty, meaning there are modules to document. The API docs will be
    * placed under `/api/` in the site.
    *
    * @return
    *   true if API documentation should be generated and included
    */
  def includeApi: Simple[Boolean] = Task(laikaUnidocDeps.nonEmpty)

  /** The source directory containing Markdown documentation files.
    *
    * Defaults to a `docs` subdirectory relative to the module directory. Files in this directory (and subdirectories)
    * will be processed by Laika.
    *
    * @return
    *   PathRef to the documentation source directory
    */
  def inputDir: Simple[PathRef] = Task.Source(super.moduleDir / "docs")

  /** The URL the site is published at.
    *
    * Used by Laika for generating absolute URLs. Empty by default, which leaves it unset.
    *
    * @return
    *   the base URL string for the site
    */
  def baseUrl: Simple[String] = Task("")

  /** The URL of the project's source repository.
    *
    * Used to generate the GitHub icon link in the navigation bar. Empty by default, which leaves the icon out.
    *
    * @return
    *   the repository URL string
    */
  def repoUrl: Simple[String] = Task("")

  /** The latest version of the documented library.
    *
    * This value is made available in Laika templates as `version.latest`. Override this to display the current version
    * in your documentation.
    *
    * @return
    *   the version string
    */
  def latestVersion: Simple[String] = Task("0.0.0")

  /** Whether to render Jupyter notebooks (`.ipynb`) found in the docs as site pages.
    *
    * Each notebook becomes a page built from the outputs already stored in it; nothing is executed. Defaults to `true`.
    * When `false`, notebooks are copied to the site as plain files.
    *
    * @return
    *   true to render notebooks
    * @see
    *   [[NotebookConverter]] for the conversion rules
    */
  def renderNotebooks: Simple[Boolean] = Task(true)

  /** Options controlling how notebooks are rendered, when [[renderNotebooks]] is enabled.
    *
    * @return
    *   the notebook rendering options
    */
  def notebookOptions: Simple[NotebookOptions] = Task(NotebookOptions())

  /** Whether to add full-text search to the site, using [[https://github.com/cozydev-pink/protosearch Protosearch]].
    *
    * When `true`, a search box is added to the navigation bar and an index of the pages is written to
    * `search/searchIndex.idx`. Searching happens in the browser, so no server is needed. Pages rendered by Laika are
    * indexed; for the API documentation under `/api/`, see [[enableApiSearch]]. Defaults to `true`.
    *
    * @return
    *   true to add search
    */
  def enableSearch: Simple[Boolean] = Task(true)

  /** Whether the site's search also finds definitions in the API documentation, by name and signature.
    *
    * They are listed below the pages, from a separate index in `search/apiIndex.idx`. Only applies when [[enableSearch]]
    * is on and there is API documentation. Defaults to `true`.
    *
    * @return
    *   true to search the API documentation
    */
  def enableApiSearch: Simple[Boolean] = Task(true)

  /** Configuration values to inject into Laika templates.
    *
    * These key-value pairs are available in Laika's substitution references. By default includes:
    *   - `version.latest` - the library version
    *   - `laika.siteBaseURL` - the base URL for the site, if [[baseUrl]] is set
    *
    * @return
    *   sequence of (key, value) pairs for template substitution
    */
  def configValues: Simple[Seq[(String, String)]] = Task {
    Seq("version.latest" -> latestVersion()) ++
      Option.when(baseUrl().nonEmpty)(LaikaKeys.siteBaseURL.toString() -> baseUrl())
  }

  /** Worker task that builds the Helium theme configuration.
    *
    * Configures the Laika Helium theme with:
    *   - Top navigation bar with home, API docs (if enabled), and GitHub (if [[repoUrl]] is set) links
    *   - Content layout with 85vw content width and 15vw navigation
    *   - Inline JavaScript for Server-Sent Events live reload support, which only runs on localhost
    *   - Inline CSS for rendered notebook outputs
    *
    * Override this to customize the theme appearance.
    *
    * @return
    *   the configured Helium theme builder
    */
  def helium = Task.Anon {
    val repoLink = Option.when(repoUrl().nonEmpty)(IconLink.external(repoUrl(), HeliumIcon.github))
    val apiLink = if includeApi() then Seq(IconLink.internal(Root / "api/index.html", HeliumIcon.api)) else Seq.empty

    Helium.defaults.site
      .topNavigationBar(
        homeLink = IconLink.internal(Root / "index.md", HeliumIcon.home),
        navLinks = apiLink ++ repoLink
      )
      .site
      .layout(
        contentWidth = LengthUnit.vw(85),
        navigationWidth = LengthUnit.vw(15)
      )
      .site
      .inlineJS(
        // The dev server only listens on localhost, so published sites don't try to connect to it.
        // It puts the id of the current build in index.html. Sending it back means a page that missed a refresh while
        // loading is told to reload as soon as it connects.
        """if (["localhost", "127.0.0.1", "[::1]"].includes(location.hostname)) {
  const build = document.querySelector('meta[name="sjsls-build"]')?.content;
  const sse = new EventSource("/refresh/v1/sse" + (build ? "?build=" + encodeURIComponent(build) : ""));
  sse.addEventListener("message", (e) => {
    const msg = JSON.parse(e.data);

    if ("KeepAlive" in msg) console.log("KeepAlive");

    if ("PageRefresh" in msg) location.reload();
  });
}
"""
      )
      .site
      .inlineCSS(NotebookConverter.css)

  }

  /** Stages the documentation site by copying sources and API docs to a build directory.
    *
    * This task:
    *   1. Copies the contents of [[inputDir]] to the destination
    *   2. If [[renderNotebooks]] is true, converts each `.ipynb` to a Markdown page (see [[NotebookConverter]])
    *   3. If [[includeApi]] is true, copies the generated API documentation to `/api/`, and indexes it if
    *      [[enableApiSearch]] is true
    *
    * The staged site is ready for Laika transformation.
    *
    * @return
    *   PathRef to the staged site directory
    */
  def stageSite = Task {
    val nbOptions = Option.when(renderNotebooks())(notebookOptions())
    BuildCtx.withFilesystemCheckerDisabled {
      os.copy(inputDir().path, Task.dest, mergeFolders = true)
      nbOptions.foreach { opts =>
        try NotebookConverter.convertTree(Task.dest, opts).foreach(Task.log.warn(_))
        catch case e: NotebookConverter.NotebookException => Task.fail(e.getMessage)
      }
      if includeApi() then
        val apiSite = unidocs.unidocSite()
        os.copy(apiSite.path, Task.dest / "api", mergeFolders = true)
        if enableSearch() && enableApiSearch() then ApiSearch.stage(Task.dest)
        end if
      else ()
      end if
      PathRef(Task.dest)
    }
  }

  /** Generates the final HTML site from Markdown sources using Laika.
    *
    * This is the main entry point for site generation. It:
    *   1. Builds the Helium theme configuration
    *   2. Creates a Laika parser with GitHub Flavored Markdown and syntax highlighting
    *   3. Injects configuration values for template substitution
    *   4. Renders all Markdown files from [[stageSite]] to HTML
    *   5. If [[enableSearch]] is true, writes the search index from the same parsed documents
    *
    * The transformation runs using Cats Effect IO for parallel processing.
    *
    * @return
    *   PathRef to the generated site directory containing HTML files
    */
  def generateSite =
    Task {
      BuildCtx.withFilesystemCheckerDisabled {

        val searchEnabled = enableSearch()
        val site = stageSite().path
        val theme =
          if searchEnabled then
            val searchBar = SearchUI.searchNavBar(helium())
            val withApi =
              if os.exists(site / "search" / ApiSearch.ScriptName) then
                searchBar.site.internalJS(Root / "search" / ApiSearch.ScriptName).site.inlineCSS(ApiSearch.css)
              else searchBar
            withApi.site
              .inlineCSS(LaikaModule.searchCss)
              .build
              .extendWith(SearchUI.helium)
          else helium().build

        val parserBuilder = configValues()
          .foldLeft(MarkupParser.of(Markdown))((p, kv) => p.withConfigValue(kv._1, kv._2))
          .using(Markdown.GitHubFlavor, SyntaxHighlighting, NotebookDirectives)
          .withRawContent
        val parser = parserBuilder.parallel[IO].withTheme(theme).build

        // Without the parser's config, the renderer silently drops raw HTML.
        val htmlRenderer = Renderer.of(HTML).withConfig(parserBuilder.config).parallel[IO].withTheme(theme).build
        val indexRenderer = Renderer.of(IndexFormat.default).parallel[IO].build

        // Parse once, then render the same tree as HTML and, if enabled, as a search index.
        (parser, htmlRenderer, indexRenderer).tupled
          .use { (parser, html, index) =>
            for
              tree <- parser.fromDirectory(site.toString()).parse
              _ <- html.from(tree).toDirectory(Task.dest.toString()).render
              _ <- IO.whenA(searchEnabled) {
                index.from(tree).toFile(SearchUI.indexPath(Task.dest.toString())).render
              }
            yield ()
          }
          .unsafeRunSync()

        PathRef(Task.dest)
      }
    }
end LaikaModule

object LaikaModule:
  /** Helium pins every `header` element to the top of the page, and Protosearch uses `header` for result titles. Put
    * them back in their results. See https://github.com/cozydev-pink/protosearch/issues/372
    */
  private val searchCss = ".ps-result header { position: static; }"
end LaikaModule

/** Laika directives used by pages converted from notebooks.
  *
  * `@:nbDetails(summary) ... @:@` wraps its body in a collapsed `<details>` element. Unlike raw HTML, the body is still
  * parsed as Markdown, so code inside keeps its syntax highlighting.
  */
object NotebookDirectives extends DirectiveRegistry:
  val spanDirectives = Seq.empty
  val templateDirectives = Seq.empty
  val linkDirectives = Seq.empty

  val blockDirectives = Seq(
    BlockDirectives.create("nbDetails") {
      import BlockDirectives.dsl.*
      (positionalAttributes.as[String].widen, parsedBody).mapN { (summary, body) =>
        val label = summary.mkString(" ").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val open = RawContent(NonEmptySet.one("html"), s"""<details class="nb-hidden"><summary>$label</summary>""")
        val close = RawContent(NonEmptySet.one("html"), "</details>")
        BlockSequence((open +: body) :+ close)
      }
    }
  )
end NotebookDirectives
