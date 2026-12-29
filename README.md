<p align="center"><strong>English</strong> · <a href="README.zh-CN.md">简体中文</a></p>

<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing logo"></p>

<h1 align="center">Bloodwing</h1>

<p align="center"><a href="https://github.com/anomalyco/blood">Blood</a> language support for JetBrains IDEs 2025.3 and later.</p>

![IntelliJ IDEA showing a Blood main function, inferred types for cart items and their count, and the sout and soutn completions](docs/images/bloodwing.png)

<p align="center"><sub>Type <code>sout</code> to print the item count on its own line, or <code>soutn</code> to skip the newline.</sub></p>

## Features

These features work without the Blood toolchain.

- **Code completion** suggests names, types, and members across source files in the same Blood package and namespace, even in files you haven’t opened. It follows chained calls and can fill all required struct fields in one step. It also completes `std` paths, `needs` services, and `fails` error types.
- **Program entry point** — Type `main` at file scope and press Enter or Tab to generate the full signature and start typing in the indented body. This template is available only if the file has no `main` function.
- **Print statements** send a line to stdout with `sout` (or `p`), omit the newline with `soutn`, or send a line to stderr with `serr`. Accept with Enter or Tab, type the message, then press Tab to finish.
- **Type hints** show inferred types alongside unannotated `let` bindings. They follow fields and explicit return types, including calls such as `Line.new("tea", 2)?`.
- **Syntax highlighting** covers nested string interpolation. The editor also supports folding, comment toggling, and bracket pairing.
- **Formatting** works on a selection or an entire file with the IDE’s **Reformat Code** action.

Completion and hints use the source directory in `package.blood` (the package root if `src` is omitted). Files listed under `unloaded`, other workspace packages and dependencies are outside that scope. Standalone files and projects being indexed keep current-file completion and hints.

For diagnostics, hover information, and navigation, install the Blood toolchain. In an IDE with LSP support, opening a file inside a Blood package in a trusted project starts `blood lsp` automatically.

## Installation

1. Open [GitHub Releases](https://github.com/uniquejava/Bloodwing/releases) and download `Bloodwing-<version>.zip` under **Assets**. Keep the ZIP intact. The **Source code** archives are for developers.
2. In **Settings → Plugins → ⚙ → Install Plugin from Disk**, select the downloaded ZIP. If you have the original **Blood** plugin or **Bloodwing 0.1.1** installed, uninstall it first.

If no release is available yet, build from the project root with JDK 21 and select `build/distributions/Bloodwing-0.1.2.zip` in step 2.

```sh
./gradlew -Pversion=0.1.2 buildPlugin
```

## Development

The [architecture guide](docs/architecture.md) follows a cross-file completion through Bloodwing and explains which design choices came from studying RustRover.

```sh
./gradlew -Pversion=0.1.2 test buildPlugin
./gradlew -Pversion=0.1.2 runIde
```

`runIde` opens the sample project in a sandbox IDE. Try the [completion](test-project/src/shop.blood) and [editing](test-project/src/editing.blood) examples.
Open just [shop_tests.blood](test-project/src/shop_tests.blood) after indexing. In the last test, clear the braces after `Line` and choose **Fill required fields**. Only `sku` is required. Retype the dot after `cart[0]` to see `sku`, `qty`, `status` and `total()`. In `unit_price`, complete `Prices` in `needs` and choose `cents` after `Prices.`. The `price` hint should read `u64`. Undo each edit before trying the next.

In `shop.blood`, compare the `qty` hints in `Line.total` and `shop.invoice.units`. Delete `.cents` from `Prices.cents(l.sku)`, retype the dot to see the service signature and press Tab to keep the argument.

## Releasing

Branch pushes and pull requests do not start a build. To publish an unsigned ZIP on GitHub, review **Unreleased** in [CHANGELOG.md](CHANGELOG.md), then tag the commit you want to distribute. These commands publish version `0.1.2` from the current commit.

```sh
git tag v0.1.2
git push origin v0.1.2
```

Pushing a new `vMAJOR.MINOR.PATCH` tag runs the [release workflow](.github/workflows/release.yml). It tests the tagged commit, builds the plugin with the tag's version, checks the package, then publishes the ZIP and the **Unreleased** notes on GitHub. It leaves `gradle.properties` unchanged.

Publishing a signed build to JetBrains Marketplace requires a separate manual run of **Actions → Release** on `main`. That workflow defaults to a dry run and creates its own version tag when publishing.

[Changelog](CHANGELOG.md) · [Report an issue](https://github.com/uniquejava/Bloodwing/issues)

## Credits and license

Bloodwing is maintained independently by [uniquejava](https://github.com/uniquejava). It grew out of [idea-blood](https://github.com/mhartington/idea-blood) by Mike Hartington.

The plugin includes the original [MIT license and copyright notice](LICENSE).
