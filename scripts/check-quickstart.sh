#!/usr/bin/env bash
# Builds a site from the quickstart in the docs, as a new user would, using the locally published plugin.
# Run `./millw plugin.publishLocal` first.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD

# The first Scala code block of a page
snippet() { awk '/^```scala$/ { on = 1; next } on && /^```$/ { exit } on' "$1"; }
# Replaces the plugin's version, but not its artifact name, so that a wrong name fails the build
with_version() { sed -E "s/(millSite_[^:]+:).*/\1$1/"; }

if ! diff <(snippet README.md | with_version X) <(snippet site/docs/index.md | with_version X); then
  echo "The quickstarts in README.md and site/docs/index.md differ" >&2
  exit 1
fi

version=$(./millw show plugin.publishVersion | tr -d '"')
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT

mkdir -p "$dir/foo/src" "$dir/site/docs"
snippet site/docs/index.md | with_version "$version" > "$dir/build.mill"
echo '# Hello' > "$dir/site/docs/index.md"
echo 'object Foo { def x = 1 }' > "$dir/foo/src/foo.scala"

cd "$dir"
"$root/millw" --no-daemon site.siteGen
test -f out/site/laika/generateSite.dest/index.html
test -f out/site/laika/generateSite.dest/api/index.html
echo "Quickstart works with $version"
