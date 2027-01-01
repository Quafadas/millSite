# Goal

Batteries included documentation plugin for mill / laika / mdoc.

Aims to provide
- sane defaults to document a scala3 library published and built with mill.
- fast live reload on change


## Getting started

Quickstart `build.mill` to publish a website for a module `foo`:

```scala
//| mill-version: 1.3.1
//| mill-jvm-version: 21
//| mvnDeps:
//| - io.github.quafadas:millSite_mill1_3.9:@VERSION@

import mill.*
import mill.scalalib.*
import io.github.quafadas.millSite.SiteModule

object foo extends ScalaModule {
  def scalaVersion = "3.9.0"
}

object site extends SiteModule {
  override def scalaVersion = "3.9.0"
  override def unidocDeps = Seq(foo)
  override def unidocTitle = Task("Foo API")
  override def repoLink = Task("https://github.com/you/foo")
}
```

which expects

```
build.mill
├── foo/
│   └── src/
│       └── foo.scala
└── site/
    ├── docs/
    │   └── index.md
```
`index.md` can be as short as `# Hello`. Then run this in the terminal:

```console
$ mill -w site.serve
```
Changes to index.md should be reloaded-on-change in the browser. Laika will process the markdown and unidoc will generate API docs for `foo` module, and then mill emits a refresh event to the browser.

