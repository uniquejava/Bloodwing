# Changelog

Write changes under **Unreleased** as you make them. Run `./gradlew patchChangelog` when preparing the release commit.

## [Unreleased]

## [0.4.0] - 2026-12-31

### Added

- Run a single named Blood test from the green triangle beside `test` in a package source. Use the Run window to see the result, stop the test or rerun it.
- Right-click a Blood package source and choose **Run Related Tests** for that file or **Run All Package Tests** for its package, even in a multi-package workspace.
- Inspect Blood tests by namespace in the IDE test runner, double-click a failure to open its assertion and use **Rerun Failed Tests** to retry just the failures.
- Type `.` to complete custom enum variants in field values, typed locals, returns and patterns. In `match`, completion skips variants already covered by simple unguarded arms.
- Complete pattern-bound locals in conditions, match arms and after `let … else`, including inside `$name` and `${name}`. Known payload types also drive member completion, type hints and Parameter Info.
- Find declarations and named tests in **Structure** or **Navigate → File Structure** without a language server. Reopened namespaces share one branch, with fields and methods under their types.
- Use explicit type arguments in completion, local type hints and Parameter Info across files. For `p: Parcel<Line>`, both `p.item` and `p.replace(...)` have type `Line`.
- Press Enter to continue a `///` doc comment or use **Comment with Line Comment** to remove all three slashes. Type `"""` to start a block string with the caret on a blank line aligned with the closing quotes.

### Changed

- Local builds, Git tags, GitHub releases and JetBrains Marketplace builds now use the same version from `gradle.properties`.

## [0.3.1] - 2026-12-29

### Added

- Complete fields, dependency sources and capabilities in `package.blood` and `workspace.blood`. For `toolchain`, Bloodwing suggests your local default or the newest installed version if no default is set.

### Changed

- When you name a struct field, function parameter or variable, completion no longer suggests unrelated functions and keywords. It still offers applicable modifiers, types after `:` and values after `=`.

## [0.3.0] - 2026-12-29

### Added

- Run a Blood package entry or standalone script from the green triangle beside `main` or choose **Current File** in the Run toolbar.
- Enable **Keep toolbar selection when running from the gutter** in **Settings → Languages & Frameworks → Blood** to keep **Current File** or a selected configuration. By default, Blood follows the IDE's behavior.
- Type `@` to complete `derive` or `inline`. Inside `@derive(...)`, choose names such as `Eq` and `std.Show`. Already listed targets are omitted.
- See the current parameter highlighted as you type or move through nested calls. **View → Parameter Info** also works with automatic popups off. Full signatures include declared return types, `needs` and `fails`.
- Read the [Traditional Chinese README](https://github.com/uniquejava/Bloodwing/blob/main/README.zht.md) alongside the English and Simplified Chinese editions.
- Type a leading dot in a return value, typed local initializer or `is` pattern to complete `Option` variants (`Some`, `None`) or `Result` variants (`Ok`, `Err`).

### Changed

- Typing `{` after a known struct name in an initializer now opens completion with **Fill required fields** selected when required fields are missing. Press Tab to accept or type a field name to complete it individually.
- Local builds and the shared IDEA run configuration now use the plugin version from `gradle.properties`.

## [0.2.0] - 2026-12-29

### Added

- Complete types, fields, functions, methods and services across source files in the same Blood package and namespace. Local type hints and chained calls follow unsaved edits and explicit return types, including after `?`.
- Complete service operations such as `Prices.cents` with the declared signature. Layer implementations no longer appear as free functions.
- Download the installable Bloodwing ZIP from GitHub Releases after a version tag passes the build checks.
- Complete `main` at file scope to create an entry point with an indented body. Inside a function, use `sout` (or `p`) to print a line, `soutn` to omit the newline, or `serr` to print a line to stderr.
- Complete common `std.` paths and choose services in `needs` or error types in `fails`.
- Show inferred local variable types after `let` names. Toggle them in **Editor → Inlay Hints → Types → Blood**.
- Choose **Fill required fields** in an empty struct field position to insert missing required fields in declaration order. Tab moves through their values and skips fields with defaults.
- Vec, Map and Set method suggestions show known element, key and value types in parameters and return types.
- Dot completion follows explicit return types through function calls, fields and method calls such as `sample_line("tea").sku.trim().len()`.
- Dot completion shows members of a known Vec element after indexing or assigning it to a local variable. It also follows fields such as `lines[0].sku`.
- Basic completion filters suggestions to types in variable annotations, return types and common container type arguments. After a top-level `pub` or `priv`, it suggests declaration keywords.
- Reformat Blood files or selections with the IDE's Reformat Code action. Local formatting adjusts indentation and spacing while preserving line breaks, comments and string contents.
- In struct initializers, completion shows the remaining fields and their types. Enter or Tab inserts `name: ` and preserves any existing value.
- Bloodwing offers dot completion for common Blood 0.0.26 methods and struct fields and methods, as well as local names, functions, types and keywords. Calls insert parentheses and position the caret.

### Changed

- Cross-file completion and hints respect workspace exclusions, source batches and nested workspaces. An unfinished field value no longer produces a type hint.
- Completion and local type hints now resolve names in the current namespace and scope, including when you reopen a namespace later in the file.
- Bloodwing has a new wing logo in the plugin manager. Files keep the Blood droplet icon.
- Only packages listed in `workspace.blood` share a language server. Other packages inside the workspace directory start their own server on first use, restoring diagnostics, hover and navigation.
- Standalone Blood files without a parent `package.blood` keep syntax highlighting and local completion without starting `blood lsp`.
- Bloodwing now uses its own plugin ID (`io.github.uniquejava.bloodwing`) and displays `uniquejava` as its vendor. Uninstall the original Blood plugin or Bloodwing 0.1.1 before switching.

## [0.1.0] - 2026-12-23

### Added

- Syntax highlighting with configurable colors
- Comment toggling, brace matching, auto-closing quotes, indentation and code folding
- *New | Blood File* action
- Errors, hover information and navigation through `blood lsp`

[Unreleased]: https://github.com/uniquejava/Bloodwing/compare/v0.4.0...HEAD
[0.4.0]: https://github.com/uniquejava/Bloodwing/compare/v0.3.1...v0.4.0
[0.3.1]: https://github.com/uniquejava/Bloodwing/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/uniquejava/Bloodwing/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/uniquejava/Bloodwing/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/uniquejava/Bloodwing/commits/v0.1.0
