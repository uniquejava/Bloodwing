<p align="center"><strong>English</strong> · <a href="README.zh-CN.md">简体中文</a></p>

<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing logo"></p>

<h1 align="center">Bloodwing</h1>

<p align="center"><a href="https://github.com/anomalyco/blood">Blood</a> language support for JetBrains IDEs 2025.3 and later.</p>

![Bloodwing in IntelliJ IDEA showing syntax highlighting, an inferred Map type, and completion suggestions for p](docs/images/bloodwing.png)

<p align="center"><sub>Development preview · Type hints and <code>p</code> completion for printing a line</sub></p>

## Features

These features work without the Blood toolchain.

- **Code completion** suggests names, types, and members from the current file. It follows chained calls and can fill all required struct fields in one step. It also completes `std` paths, `needs` services, and `fails` error types. Complete `p` to insert a print statement.
- **Type hints** show inferred types alongside unannotated `let` bindings.
- **Syntax highlighting** covers nested string interpolation. The editor also supports folding, comment toggling, and bracket pairing.
- **Formatting** works on a selection or an entire file with the IDE’s **Reformat Code** action.

For diagnostics, hover information, and navigation, install the Blood toolchain. In an IDE with LSP support, opening a file inside a Blood package in a trusted project starts `blood lsp` automatically.

## Installation

1. Sign in to GitHub and open the latest successful [CI run on `main`](https://github.com/uniquejava/Bloodwing/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush+is%3Asuccess).
2. Under **Artifacts**, download `Bloodwing-0.1.2.zip`. Keep the ZIP intact. These unsigned development builds are available for 30 days.
3. In **Settings → Plugins → ⚙ → Install Plugin from Disk**, select the downloaded ZIP. If you have the original **Blood** plugin or **Bloodwing 0.1.1** installed, uninstall it first.

To build the same ZIP from source, run this command from the project root with JDK 21 and select the ZIP in `build/distributions/` in step 3.

```sh
./gradlew -Pversion=0.1.2 buildPlugin
```

## Development

```sh
./gradlew -Pversion=0.1.2 test buildPlugin
./gradlew -Pversion=0.1.2 runIde
```

`runIde` opens the sample project in a sandbox IDE. Try the [completion](test-project/src/shop.blood) and [editing](test-project/src/editing.blood) examples.

[Changelog](CHANGELOG.md) · [Report an issue](https://github.com/uniquejava/Bloodwing/issues) · [Manual release workflow](.github/workflows/release.yml)

## Credits and license

Bloodwing is maintained independently by [uniquejava](https://github.com/uniquejava). It grew out of [idea-blood](https://github.com/mhartington/idea-blood) by Mike Hartington.

The plugin includes the original [MIT license and copyright notice](LICENSE).
