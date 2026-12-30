<p align="center"><img src="src/main/resources/META-INF/pluginIcon.svg" width="80" height="80" alt="Bloodwing logo"></p>

<h1 align="center">Bloodwing</h1>

<p align="center">Code completion, type hints, and formatting for <a href="https://github.com/anomalyco/blood">Blood</a> in JetBrains IDEs.</p>

<p align="center"><a href="https://github.com/uniquejava/Bloodwing/releases/latest">Download</a> · <a href="CHANGELOG.md">Changelog</a> · <a href="CONTRIBUTING.md">Contribute</a></p>

<p align="center">
  <a href="README.md">English</a> |
  <a href="README.zh-CN.md">简体中文</a> |
  <a href="README.zht.md">繁體中文</a>
</p>

![IntelliJ IDEA showing the green Run button beside main, an Item struct with @derive(std.Show), inferred types and sout completions](docs/images/bloodwing.png)

## Installation

1. Download the `Bloodwing-*.zip` file from the [latest release](https://github.com/uniquejava/Bloodwing/releases/latest). Keep it zipped.
2. If you have the original **Blood** plugin or an early build of Bloodwing with the same plugin ID, uninstall it first.
3. In **Settings → Plugins → ⚙ → Install Plugin from Disk**, select the ZIP.

## Editing Blood

These features work without the Blood toolchain.

- Complete names and members across files in the same package and namespace. Try `cart[0].` in the [shop example](test-project/src/shop_tests.blood).
- Type `(` or accept a call completion to see **Parameter Info**. In `Line.new("tea", 2)`, the highlight moves from `move sku: str` to `qty: u64` after the comma. Use **View → Parameter Info** to reopen it. Enable **Show full method signatures** in the IDE's code completion settings to include the name, return type, `needs` and `fails`.
- Type `Shipment {` and press Tab to accept **Fill required fields**. Tab moves between the new values, skipping fields with defaults. To complete just one field, start typing its name instead.
- See inferred types next to `let` bindings.
- Type `main` at file scope and press Tab to create an entry point. Inside a function, try `sout` to print a line or `soutn` to skip the newline.
- Highlight nested string interpolation and use **Reformat Code** on a selection or the whole file.

Install the Blood toolchain for diagnostics, hover information, and navigation. In IDEs with LSP support, Bloodwing starts `blood lsp` when you open a package file in a trusted project.

## Running Blood

Install the Blood toolchain and open a trusted project. Select **Current File** in the toolbar and click **Run** to run the active file. To run a specific entry point, click the green triangle next to `main` and choose **Run**. The Run tool window shows output and lets you stop or rerun the program.

By default, the triangle follows the IDE's run configuration behavior. To keep **Current File** or a selected configuration in the toolbar, enable **Keep toolbar selection when running from the gutter** under **Settings → Languages & Frameworks → Blood**. This applies to Blood in all projects in this IDE.

Try [shop.blood](test-project/src/shop.blood). Both actions run `blood run shop.main` from the package directory. If a package file declares several entry points, use the triangle beside the one you want. Outside a package, Bloodwing passes the script path to `blood run`.

To run one test, click the triangle beside `test` in a package source. Try “too many is refused” in [shop_tests.blood](test-project/src/shop_tests.blood). The Run window should show `picked=1`. After renaming a test, run it from the gutter again to select its new name.

Right-click in a package source and choose **Run Related Tests** to let Blood select tests for that file, including tests in other files. Try [prices.blood](test-project/src/prices.blood). **Run All Package Tests** runs only the package that owns the file, even in a workspace.

The Run window groups tests by namespace. Select a test to see its output, cache status or skip reason. Double-click a failure to open the assertion. **Rerun Failed Tests** retries just the failed tests from that run.

## Development

Issues and pull requests are welcome. [Report a bug](https://github.com/uniquejava/Bloodwing/issues/new), [try the sample project](CONTRIBUTING.md#try-the-shop-example), or explore the [architecture](docs/architecture.md) and [roadmap](docs/roadmap.md).

See [Releasing](CONTRIBUTING.md#releasing) for the GitHub and Marketplace workflows.

## Credits and license

Bloodwing builds on [idea-blood](https://github.com/mhartington/idea-blood) by Mike Hartington. See the [MIT license](LICENSE).
