# Documentation Site Plugin for Mill

A Scala 3 Mill plugin that makes it easy to publish documentation sites for libraries. Built for Mill 1.x.

## Project Overview

This plugin combines several documentation tools into a cohesive workflow:
- **Mdoc** - Typesafe, compiled Scala code examples in markdown
- **Laika** - Markdown to HTML conversion with theming
- **Unidoc** - API documentation generation
- **Scala.js** - Interactive code examples in the browser

## Source Files

| File | Purpose |
|------|---------|
| `plugin/src/site_plugin.scala` | Main `SiteModule` trait - combines all features into a single entry point with live-reload |
| `plugin/src/mdoc_plugin.scala` | `MdocModule` - processes `.mdoc.md` files, compiling Scala code blocks |
| `plugin/src/mdoc_worker.scala` | `MdocWorker` - runs mdoc inside Mill, and caches its output |
| `plugin/src/laika_plugin.scala` | `LaikaModule` - converts markdown to HTML using Laika |
| `plugin/src/notebook.scala` | `NotebookConverter` - converts Jupyter notebooks (`.ipynb`) to Markdown pages during `stageSite` |
| `plugin/src/site_jsplugin.scala` | `SiteJSModule` - Scala.js integration for interactive examples |
| `plugin/src/api_search.scala` | `ApiSearch` - indexes Scaladoc's definitions for the site's search. Its browser part is `plugin/resources/.../api-search.js` |
| `plugin/src/versions.scala` | Dependency version constants |
| `plugin/src/classpath.help.scala` | Classpath resolution helpers |

Use the `scalex` skill to find out about internal methods and classes in these files.

Use the `cellar` skill to find out about external dependancies and their APIs.

## Commands

```bash
# Compile the plugin
mill plugin.compile

# Run unit tests
mill plugin.unit

# Format code
scalafmt
```

## Test Resources

Test fixtures are in `plugin/unit/resources/`:
- `simple_site/` - Basic site with mdoc
- `laika_basic/` - Laika-only conversion
- `mdoc_basic/` - Mdoc processing tests
- `mdoc_js/` - Scala.js integration tests
- `unidoc_example/` - API documentation tests
- `notebook_basic/` - Notebook rendering (hand-written `example.ipynb`, plus a `.ipynb_checkpoints` decoy)
- `search_basic/` - Full-text search (two pages, one in a subdirectory)
- `notebook_clash/` - A notebook and a Markdown page with the same name, which must fail the build

## Working Effectively

1. Run tests after each change: `mill plugin.unit`
2. Run formatter after changes: `scalafmt`
3. The plugin uses Mill's module system - traits extend `ScalaModule`
4. `browser.test.scala` searches a generated site in headless Chrome, so Chrome has to be installed. Selenium downloads the matching driver
5. Live reload is handled via `sjsls` (Scala.js Live Server)

## Key Concepts

- Files ending in `.mdoc.md` are processed by Mdoc (Scala code is compiled and output inserted)
- Files ending in `.ipynb` pass through Mdoc untouched, then `LaikaModule.stageSite` converts them to Markdown from their stored outputs (nothing is executed)
- The `SiteModule` orchestrates: mdoc → laika → copy API docs → serve
- Unidoc generates API documentation which is copied into the site output

