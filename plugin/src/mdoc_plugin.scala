package io.github.quafadas.millSite

import io.github.quafadas.millSite.ClasspathHelp.*
import mill.*
import mill.api.Task.Simple
import mill.scalalib.*

/** A Mill module trait that provides integration with Mdoc for typesafe documentation.
  *
  * Mdoc processes Markdown files containing Scala code blocks, compiling and evaluating the code to ensure
  * documentation examples are correct and up-to-date. Code blocks are executed and their output is inserted into the
  * generated Markdown.
  *
  * ==Features==
  *   - Typesafe documentation with compiled Scala code examples
  *   - Scala.js support for interactive browser examples via [[SiteJSModule]]
  *   - Incremental processing with in-memory caching for fast rebuilds
  *   - Site variable substitution for dynamic content
  *   - Integration with Mill's dependency resolution and classpath management
  *
  * ==Usage==
  * Mix this trait into your Mill build module:
  *
  * {{{
  * object docs extends MdocModule {
  *   override def scalaVersion = "3.9.0"
  *   override def moduleDeps = Seq(myLibrary)
  * }
  * }}}
  *
  * ==File Naming Convention==
  * All Markdown files are processed by Mdoc, so site variables work in any of them. By convention, pages with compiled
  * Scala code end in `.mdoc.md`. Other files are copied as they are.
  *
  * @see
  *   [[SiteJSModule]] for Scala.js integration
  * @see
  *   [[https://scalameta.org/mdoc/ Mdoc documentation]]
  */
trait MdocModule extends ScalaModule:

  /** The Scala.js module for interactive code examples in the browser.
    *
    * By default, creates an empty [[SiteJSModule]] that inherits this module's Scala version. Override to provide
    * custom Scala.js dependencies or configuration for interactive documentation examples.
    *
    * If `jsSiteModule.moduleDeps` is non-empty, Scala.js support is enabled and mdoc will process `js` fence modifiers.
    */
  val jsSiteModule: SiteJSModule =
    new SiteJSModule:
      override def scalaVersion: Simple[String] = MdocModule.this.scalaVersion
      override def scalaJSVersion: Simple[String] = Task(Versions.scalaJsVersion)

  /** Finds all transitive publish module dependencies.
    *
    * Recursively traverses `moduleDeps` to find all modules that extend `PublishModule`. This is used to build the
    * complete classpath for mdoc processing, ensuring all library code is available during documentation compilation.
    *
    * @return
    *   Set of all transitive JavaModule dependencies that are publishable
    */
  def findAllTransitiveDeps: Set[JavaModule] =
    def loop(
        acc: Set[JavaModule],
        current: JavaModule
    ): Set[JavaModule] =
      val newAcc = acc + current
      val newDeps = current.moduleDeps
        .filter(_.isInstanceOf[PublishModule])
        .filterNot(newAcc.contains(_))
        .toSet
      if newDeps.isEmpty then newAcc
      else newDeps.foldLeft(newAcc)((acc, dep) => loop(acc, dep))
      end if
    end loop
    moduleDeps.foldLeft(Set[JavaModule]())((acc, dep) => loop(acc, dep))
  end findAllTransitiveDeps

  /** Compile classpath including all transitive publish module dependencies.
    *
    * Extends the default compile classpath to include classpaths from all modules found by [[findAllTransitiveDeps]],
    * ensuring mdoc can compile code examples that reference any library code. Unlike the default, that includes the
    * compile-only dependencies of those modules.
    *
    * @return
    *   combined classpath from this module and all transitive dependencies
    */
  override def compileClasspath = Task {
    (Task.traverse(findAllTransitiveDeps.toSeq)(_.compileClasspath)().flatten ++ super.compileClasspath()).distinct
  }

  /** The version of Mdoc to use for documentation processing.
    *
    * Defaults to the version specified in [[Versions.mdocVersion]]. Override to use a different Mdoc version.
    *
    * @return
    *   the Mdoc version string
    */
  def scalaMdocVersion: T[String] = Task(Versions.mdocVersion)

  /** Maven dependencies required for Mdoc processing.
    *
    * Adds scalameta-common to the default dependencies, which is required for Mdoc's internal operation.
    *
    * @return
    *   sequence of Maven dependencies
    */
  override def mvnDeps: T[Seq[Dep]] = super.mvnDeps() ++
    Seq(
      mvn"org.scalameta:common_2.13::${Versions.scalaMetaVersion}"
    )

  /** Key-value pairs to substitute in documentation via Mdoc's site variables.
    *
    * These variables can be referenced in Markdown files using `@VERSION@` syntax. For example, adding
    * `"VERSION" -> "1.0.0"` allows `@VERSION@` in docs to be replaced with `1.0.0`.
    *
    * @return
    *   sequence of (key, value) pairs for variable substitution
    */
  def siteVariables: Task.Simple[Seq[(String, String)]] = Task {
    Seq.empty[(String, String)]
  }

  /** Maven dependencies for the Mdoc runtime.
    *
    * Includes:
    *   - mdoc and mdoc-js for documentation processing
    *   - Scala 3 compiler and library (matched to [[scalaVersion]])
    *   - tasty-core for TASTy file reading
    *   - scala-xml for XML processing
    *
    * Excludes bundled Scala compiler/library to use the version from [[scalaVersion]].
    *
    * @return
    *   sequence of Mdoc runtime dependencies
    */
  def mdocDep: T[Seq[Dep]] = Task(
    Seq(
      mvn"org.scalameta::mdoc-js:${scalaMdocVersion()}",
      mvn"org.scalameta::mdoc:${scalaMdocVersion()}"
        .exclude("org.scala-lang" -> "scala3-compiler_3")
        .exclude("org.scala-lang" -> "scala3-library_3"),
      mvn"org.scala-lang::scala3-compiler:${scalaVersion()}",
      mvn"org.scala-lang::scala3-library:${scalaVersion()}",
      mvn"org.scala-lang::tasty-core:${scalaVersion()}",
      mvn"org.scala-lang.modules::scala-xml:2.5.0"
    )
  )

  /** Resolved classpath for Mdoc runtime dependencies.
    *
    * Resolves [[mdocDep]] using the default resolver to produce the actual JAR files needed to run Mdoc.
    *
    * @return
    *   resolved classpath for Mdoc execution
    */
  def mDocLibs = Task {
    defaultResolver().classpath(mdocDep())
  }

  private def mdocClassPath = Task {
    val jsPropFile =
      if jsSiteModule.moduleDeps.isEmpty then Seq.empty[os.Path]
      else Seq(jsSiteModule.mdocJsProperties().path)

    mDocLibs().map(_.path) ++ jsPropFile
  }

  /** Directory containing the mdoc documentation sources for this module.
    *
    * Defaults to moduleDir/docs and serves as the input root for mdoc processing (e.g., Markdown files, configuration,
    * and related assets). Override to customize where your documentation lives within the module.
    *
    * @return
    *   Path to the docs directory under this module’s directory.
    */
  def mdocDir = super.moduleDir / "docs"

  /** Returns the directory that contains the project's mdoc documentation sources.
    *
    * The directory is exposed as a Mill source input so that changes to any files within it are tracked and invalidate
    * downstream tasks. The returned PathRef points to the directory and enables incremental rebuilds when its contents
    * change.
    *
    * @return
    *   a PathRef to the documentation source directory, tracked as a task input
    */
  def docDir: Simple[PathRef] = Task.Source(mdocDir)

  /** Configures command-line arguments for Mdoc invocation.
    *
    * Builds the argument list including:
    *   - `--in` pointing to [[docDir]]
    *   - `--classpath` with compile and run classpaths
    *   - `--import-map-path` for Scala.js import mapping (if configured)
    *   - `--scalac-options` with [[scalacOptions]] (if non-empty)
    *   - Site variables as `--site.KEY VALUE` pairs from [[siteVariables]]
    *
    * @see
    *   [[https://scalameta.org/mdoc/docs/installation.html#help Mdoc CLI documentation]]
    * @return
    *   sequence of command-line arguments for Mdoc
    */
  def mdocArgs: Task[Seq[String]] = Task {
    val cp = compileClasspath().map(_.path)
    val runCp = runClasspath().map(_.path)
    val siteVars = siteVariables().toSeq.flatMap { case (k, v) => Seq(s"--site.$k", v) }

    val importMap =
      if jsSiteModule.scalaJSImportMap().isEmpty then None
      else
        Some(
          jsSiteModule.mdocJsImportMap().path.toIO.getAbsolutePath
        )
    val scalaCOpts = scalacOptions()
    Seq(
      "--in",
      docDir().path.toString()
    )
      ++ Seq("--classpath", toArgument((runCp ++ cp).distinct))
      ++ importMap.fold(Seq.empty[String])(i => Seq("--import-map-path", i))
      ++ (if scalaCOpts.nonEmpty then Seq("--scalac-options", scalaCOpts.mkString(" ")) else Seq.empty[String])
      ++ siteVars
  }

  private def mdocWorker = Task.Worker {
    val argLogs = mdocEnableArgsLogging()
    val perfLogs = printMetrics()

    if argLogs then println("mdoc: enabled args logging")
    end if
    if perfLogs then println("mdoc: enabled metrics printing")
    end if

    new MdocWorker(mdocClassPath(), forkArgs(), argLogs, perfLogs, () => mdocRuns.incrementAndGet())
  }

  /** Identifies the contents of everything besides the docs that affects mdoc's output. Its arguments only hold paths,
    * which stay the same when a library is recompiled.
    */
  private def mdocInputsFingerprint = Task {
    val js =
      if jsSiteModule.moduleDeps.isEmpty then Seq.empty[PathRef]
      else jsSiteModule.runClasspath() :+ jsSiteModule.mdocJsProperties()
    val importMap = jsSiteModule.mdocJsImportMap()
    (runClasspath() ++ compileClasspath() ++ js :+ importMap).map(ref => s"${ref.path}:${ref.sig}").mkString("\n")
  }

  /** Runs mdoc on [[docDir]], writing the processed documentation to this task's destination directory.
    *
    * mdoc runs inside Mill's process. Its output is kept in memory, so that only pages that changed are processed again,
    * unless the code or settings they depend on changed too.
    *
    * Fails if mdoc reports an error, such as an example that doesn't compile.
    *
    * @return
    *   a `PathRef` pointing to the directory containing the generated documentation.
    */
  def mdoc2: Task.Simple[PathRef] = Task {
    compile()
    val args = mdocArgs()
    // The worker passes the files to process itself
    val in = args.indexOf("--in")
    val (inDir, otherArgs) =
      if in >= 0 then (os.Path(args(in + 1)), args.patch(in, Nil, 2)) else (docDir().path, args)

    val exitCode = mdocWorker().run(otherArgs, mdocInputsFingerprint(), inDir, Task.dest)
    if exitCode != 0 then Task.fail(s"mdoc failed with exit code $exitCode, see the errors above")
    else PathRef(Task.dest)
    end if
  }

  /** Returns the number of times mdoc itself has been run. Runs where every page was up to date don't count.
    *
    * For tests and diagnostics, to check what is cached.
    *
    * @return
    *   the cumulative run count
    */
  def mdocWorkerRunCount: Task.Simple[Int] = Task.Input(mdocRuns.get())

  private val mdocRuns = new java.util.concurrent.atomic.AtomicInteger(0)

  /** Whether to print timing metrics after each Mdoc run.
    *
    * When enabled, prints how many pages were processed, and how long it took.
    *
    * Defaults to `false`. Override to `true` for performance debugging.
    *
    * @return
    *   true to enable metrics printing
    */
  def printMetrics: Task[Boolean] = Task {
    false
  }

  /** Whether to print the Mdoc command-line arguments for each run.
    *
    * When enabled, prints the full argument list passed to Mdoc. This is verbose and primarily useful for debugging
    * configuration issues.
    *
    * Defaults to `false`. Override to `true` when troubleshooting.
    *
    * @return
    *   true to enable argument logging
    */
  def mdocEnableArgsLogging: Task[Boolean] = Task {
    false
  }
end MdocModule
