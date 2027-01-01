# Mill Site

Aims to provide a convienient way to publish library documentation for a scala3 project built in mill.

- Typesafe documentation provided through Mdoc.
- Markdown to HTML conversion through Laika.
- API documentation through mill's Unidoc, copied "as is" and linked into the website.

[Docs](https://quafadas.github.io/millSite/)

## Getting started

In `build.mill`:

```scala
//| mill-version: 1.3.1
//| mill-jvm-version: 21
//| mvnDeps:
//| - io.github.quafadas:millSite_mill1_3.9:0.0.59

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

Put a page in `site/docs/index.md`, then:

```console
$ ./mill -w site.serve   # live-reloading preview on http://localhost:8080
$ ./mill site.siteGen    # the site to publish, in out/site/laika/generateSite.dest
```

See [Configuration](https://quafadas.github.io/millSite/configuration.html) for the settings.
