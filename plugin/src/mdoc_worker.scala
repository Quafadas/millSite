package io.github.quafadas.millSite

import java.net.URLClassLoader

import scala.collection.mutable

import mill.util.Jvm

/** Remembers mdoc's output between runs, so that only pages which changed are processed again.
  *
  * Everything is forgotten when the fingerprint changes. It has to cover whatever affects the output besides the pages
  * themselves: mdoc's arguments, and the contents of the classpath, as a page shows the results of running its code.
  */
private[millSite] final class MdocCache:
  private var fingerprint = Option.empty[String]
  private val pages = mutable.Map.empty[os.SubPath, (source: Seq[Byte], output: Array[Byte])]

  /** Files mdoc writes besides the pages, such as `page.md.js` and the `mdoc.js` shared by all pages with Scala.js. */
  private val extras = mutable.Map.empty[os.SubPath, Array[Byte]]

  /** Writes the output of the pages that are still up to date to `outDir`.
    *
    * @return
    *   the pages that mdoc has to process
    */
  def restore(newFingerprint: String, inDir: os.Path, sources: Seq[os.SubPath], outDir: os.Path): Seq[os.SubPath] =
    if !fingerprint.contains(newFingerprint) then
      pages.clear()
      extras.clear()
      fingerprint = Some(newFingerprint)
    end if
    pages.filterInPlace((page, _) => sources.contains(page))

    extras.foreach((file, bytes) => os.write.over(outDir / file, bytes, createFolders = true))
    val (upToDate, changed) =
      sources.partition(page => pages.get(page).exists(_.source == os.read.bytes(inDir / page).toSeq))
    upToDate.foreach(page => os.write.over(outDir / page, pages(page).output, createFolders = true))
    changed
  end restore

  /** Stores the output of the pages mdoc has just processed.
    *
    * @param sources
    *   the processed pages, with the content they had before mdoc ran
    * @param isInput
    *   whether a file in `outDir` comes from the docs, rather than being an extra file written by mdoc
    */
  def store(sources: Map[os.SubPath, Array[Byte]], outDir: os.Path, isInput: os.SubPath => Boolean): Unit =
    sources.foreach { (page, source) =>
      if os.exists(outDir / page) then pages(page) = (source = source.toSeq, output = os.read.bytes(outDir / page))
      end if
    }
    os.walk(outDir).filter(os.isFile(_)).map(_.subRelativeTo(outDir)).filterNot(isInput).foreach { file =>
      extras(file) = os.read.bytes(outDir / file)
    }
  end store
end MdocCache

/** Runs mdoc inside Mill's process, keeping its classloader and output between runs.
  *
  * @param classpath
  *   mdoc's own classpath
  * @param forkArgs
  *   `-Dkey=value` arguments are set as system properties while mdoc runs. Others are ignored, as there is no fork.
  * @param logArgs
  *   print mdoc's arguments for each run
  * @param logMetrics
  *   print timings for each run
  * @param onRun
  *   called each time mdoc itself is run
  */
private[millSite] final class MdocWorker(
    classpath: Seq[os.Path],
    forkArgs: Seq[String],
    logArgs: Boolean,
    logMetrics: Boolean,
    onRun: () => Unit
) extends AutoCloseable:

  private val loader: URLClassLoader = Jvm.createClassLoader(classpath)
  private val mdocMain: AnyRef = loader.loadClass("mdoc.Main$").getField("MODULE$").get(null)
  private val processMethod = mdocMain.getClass.getMethod(
    "process",
    classOf[Array[String]],
    classOf[java.io.PrintStream],
    classOf[java.nio.file.Path]
  )
  private val cache = MdocCache()

  private val systemProps: Seq[(String, String)] = forkArgs.collect { case s"-D$prop" =>
    val (key, value) = prop.span(_ != '=')
    key -> value.drop(1)
  }

  override def close(): Unit = this.synchronized(loader.close())

  /** Processes the docs in `inDir` into `outDir`. Markdown goes through mdoc, and everything else is copied.
    *
    * @param args
    *   mdoc's arguments, without `--in` and `--out`
    * @param inputsFingerprint
    *   identifies the contents of everything `args` refers to. When it changes, all pages are processed again.
    * @return
    *   mdoc's exit code, or 0 if no page had to be processed
    */
  def run(args: Seq[String], inputsFingerprint: String, inDir: os.Path, outDir: os.Path): Int = this.synchronized {
    val start = System.nanoTime()
    val files = os.walk(inDir).filter(os.isFile(_)).map(_.subRelativeTo(inDir))
    val (pages, assets) = files.partition(_.last.endsWith(".md"))
    assets.foreach(f => os.copy.over(inDir / f, outDir / f, createFolders = true))

    val fingerprint = (args :+ inputsFingerprint).mkString("\u0000")
    val changed = cache.restore(fingerprint, inDir, pages, outDir)
    val restored = System.nanoTime()

    // Without any --in, mdoc would look for a docs folder in the working directory
    val exitCode =
      if changed.isEmpty then 0
      else
        val sources = changed.map(page => page -> os.read.bytes(inDir / page)).toMap
        changed.foreach(page => os.makeDir.all(outDir / page / os.up))
        val inOut = changed.flatMap(p => Seq("--in", (inDir / p).toString, "--out", (outDir / p).toString))
        val code = process(args ++ inOut)
        if code == 0 then cache.store(sources, outDir, files.toSet)
        end if
        code

    if logMetrics then
      def ms(from: Long, to: Long) = f"${(to - from) / 1e6}%.1f ms"
      println(s"mdoc: processed ${changed.size} of ${pages.size} pages, copied ${assets.size} other files")
      println(s"mdoc: reading and restoring took ${ms(start, restored)}, mdoc took ${ms(restored, System.nanoTime())}")
    end if
    exitCode
  }

  private def process(args: Seq[String]): Int =
    if logArgs then println(s"mdoc run args: ${args.mkString(" ")}")
    end if
    onRun()
    withSystemProps {
      mill.api.ClassLoader.withContextClassLoader(loader) {
        try processMethod.invoke(mdocMain, args.toArray, System.out, os.pwd.toNIO).asInstanceOf[Int]
        catch
          case e: java.lang.reflect.InvocationTargetException =>
            val cause = Option(e.getCause).getOrElse(e)
            throw new RuntimeException(s"mdoc invocation failed: $cause", cause)
      }
    }
  end process

  private def withSystemProps[T](body: => T): T =
    val originals = systemProps.map((k, _) => k -> Option(System.getProperty(k)))
    systemProps.foreach((k, v) => System.setProperty(k, v))
    try body
    finally
      originals.foreach {
        case (k, Some(v)) => System.setProperty(k, v)
        case (k, None)    => System.clearProperty(k)
      }
    end try
  end withSystemProps
end MdocWorker
