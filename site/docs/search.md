# Search

Every page has a search box in the navigation bar. Click it, or press `/`, and start typing.

Search is provided by [Protosearch](https://github.com/cozydev-pink/protosearch). An index of the docs is written to `search/searchIndex.idx` when the site is generated, and the searching happens in the browser, so it works on any static host, including GitHub Pages.

Markdown pages and [notebooks](notebooks.md) are indexed. The API docs aren't: they have their own search.

## Turning it off

```scala
object site extends SiteModule {
  override def enableSearch = Task(false)
}
```

## Limitations

- Pressing `/` opens search even while typing in an input on the page, such as one in an interactive Scala.js example. If your docs have those, you may prefer to turn search off.
- Browsers don't allow the index to be loaded from `file://`, so search needs the site to be served, for example with `mill site.serve`.
