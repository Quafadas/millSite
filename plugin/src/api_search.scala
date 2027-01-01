package io.github.quafadas.millSite

import scala.util.matching.Regex

import pink.cozydev.protosearch.Field
import pink.cozydev.protosearch.IndexBuilder
import pink.cozydev.protosearch.MultiIndex
import pink.cozydev.protosearch.analysis.Analyzer
import upickle.default.*

/** Adds the API docs to the site's search.
  *
  * Scaladoc lists every definition in a file, for its own search. That list becomes a second Protosearch index, next to
  * the one of the pages. It's kept apart as definitions are short and numerous, so they would crowd out the pages. The
  * script in `api-search.js` searches it from the same search box, and shows the results below the pages.
  */
private[millSite] object ApiSearch:

  /** A definition in Scaladoc's `searchData.js`. The names of the fields are Scaladoc's.
    *
    * @param l
    *   link, relative to the root of the API docs
    * @param n
    *   name
    * @param t
    *   signature, without the keyword
    * @param d
    *   the package, class or object it's in
    * @param k
    *   kind, such as `def` or `class`
    */
  case class Definition(l: String, n: String, t: String, d: String, k: String) derives Reader:
    /** The text to search in. Protosearch ranks by how often a word occurs, so the most relevant words are repeated. */
    def terms: String =
      val owner = d.split('.').last
      val name = Seq(n, s"$owner.$n")
      val nameWords = Words.findAllIn(n).toSeq
      val signatureWords = Identifiers.findAllIn(t).map(_.toLowerCase).toSeq.distinct
      (Seq.fill(4)(name).flatten ++ Seq.fill(2)(nameWords).flatten ++ signatureWords :+ owner).mkString(" ")
    end terms
  end Definition

  /** The words of a name, such as `enable` and `Search` in `enableSearch`, or `HTML` and `Page` in `HTMLPage`. */
  private val Words: Regex = """\p{Lu}+(?!\p{Ll})|\p{Lu}?\p{Ll}+|\d+""".r
  private val Identifiers: Regex = """[\p{L}_][\p{L}\p{N}_]*""".r

  private val Types = Set("class", "trait", "object", "enum", "type", "given")

  /** Reads Scaladoc's list of definitions.
    *
    * @param searchData
    *   the content of `scripts/searchData.js`, which assigns a JSON array to a variable
    */
  def definitions(searchData: String): Seq[Definition] =
    val json = searchData.drop(searchData.indexOf('[')).stripTrailing.stripSuffix(";")
    // "static" are pages, such as the front page of the API docs
    read[Seq[Definition]](json).filter(_.k != "static")
  end definitions

  /** Builds the index, in the format read by Protosearch in the browser. */
  def index(definitions: Seq[Definition]): Array[Byte] =
    val analyzer = Analyzer.default.withLowerCasing
    def field(name: String) = Field(name, analyzer, stored = true, indexed = true, positions = false)
    // Equally good results are shown in this order
    val (types, members) = definitions.partition(d => Types(d.k))
    val index = IndexBuilder
      .of[Definition](
        (field("terms"), _.terms),
        (field("signature"), _.t),
        (field("owner"), _.d),
        (field("kind"), _.k),
        (field("link"), _.l.stripSuffix("#"))
      )
      .fromList((types ++ members).toList)
    MultiIndex.codec.encode(index).require.toByteArray
  end index

  /** Writes the index and script to the `search` folder of a staged site, if its API docs have a list of definitions. */
  def stage(site: os.Path): Unit =
    val searchData = site / "api" / "scripts" / "searchData.js"
    if os.exists(searchData) then
      os.write(site / "search" / "apiIndex.idx", index(definitions(os.read(searchData))), createFolders = true)
      os.write(site / "search" / ScriptName, os.read(os.resource(using getClass.getClassLoader) / resourcePath))
    end if
  end stage

  val ScriptName = "api-search.js"
  private val resourcePath = os.RelPath(s"io/github/quafadas/millSite/$ScriptName")

  val css: String =
    """#api-search-results h2 {
      |  margin: 1rem 0 0.5rem;
      |}
      |.api-result {
      |  padding: 0.5rem 1rem;
      |  border-top: 1px solid var(--ps-border);
      |  overflow-wrap: anywhere;
      |}
      |.api-result a {
      |  color: var(--ps-link);
      |  font-family: var(--code-font);
      |  text-decoration: none;
      |}
      |.api-result a:hover {
      |  text-decoration: underline;
      |}
      |.api-result .api-owner {
      |  color: var(--text-color);
      |  font-size: 0.85rem;
      |}
      |""".stripMargin
end ApiSearch
