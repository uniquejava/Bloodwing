# Bloodwing

Bloodwing provides local code completion and editor support for [Blood](https://github.com/anomalyco/blood) in JetBrains IDEs 2025.3 and newer. Completion works without a running language server.

## Try it

If you have the original Blood plugin or Bloodwing 0.1.1 installed, uninstall it first. They use the original Marketplace ID and register the same language and file type.

In **Settings → Plugins → ⚙ → Install Plugin from Disk**, select the built ZIP and restart if prompted. **Installed** should show **Bloodwing** by **uniquejava**. The independent plugin ID is `io.github.uniquejava.bloodwing`. Future updates to the original Blood plugin do not apply to this ID.

Open a `.blood` file and type a dot, or invoke **Code → Code Completion → Basic**. In [the shop example](test-project/src/shop.blood), try `lines.is` inside `first_qty`. Accepting `is_empty` inserts `is_empty()`. Calls with arguments place the caret inside the parentheses. Existing parentheses are reused.

| Expression | Example suggestions |
| --- | --- |
| `lines.` for `lines: Vec<Line>` | `is_empty()`, `len()`, `push(…)` |
| `line.` inside `for line in lines` | `sku`, `qty`, `status`, `total()` |
| `line.sku.` | `clone()`, `trim()`, `starts_with(…)` |
| `scores.` for `scores: Map<str, u64>` | `insert(…)`, `get_cloned(…)`, `contains(…)` |

Completion reads the current buffer, including unsaved edits. It uses simple declarations, block scopes, field chains and direct function returns. It suggests names, keywords, structs, functions and common Blood 0.0.26 methods for `Vec`, `Map`, `Set`, `str`, `Option` and `Result`. It skips comments and literal text. Cross-file resolution, generic constraints, complex expressions and full type inference are outside its scope. The compiler remains authoritative.

## Features

- Syntax highlighting, including nested `"${...}"` interpolation, with colors you can change in *Settings > Editor > Color Scheme > Blood*
- Comment toggling, brace matching, auto-closing quotes and brackets, indentation and folding
- **Code → Reformat Code** (⌘⌥L on macOS, Ctrl+Alt+L on Windows and Linux) formats the selection or the whole file locally, even without `blood`. It follows the IDE's indent settings and adjusts spacing around common operators, commas, colons and braces. It keeps existing line breaks, comment text and string contents, including interpolation. Try [step 11 in editing.blood](test-project/src/editing.blood).
- *New > Blood File*
- Diagnostics, hover and navigation through `blood lsp`, in IDEs that support language servers and when [Blood](https://github.com/anomalyco/blood) is installed

The plugin looks for `blood` on your `PATH`, then in the folders its installers use. In trusted projects, opening a Blood file under a `package.blood` manifest starts the language server on demand. Packages listed in the `members` array of `workspace.blood` share a server. Bloodwing recognizes explicit paths, direct children (`pkg/*`) and descendants (`pkg/**`). Each unlisted package gets its own server, even inside a workspace directory. Files outside any package keep syntax highlighting and local completion without starting a server.

## Development

```sh
./gradlew -Pversion=0.1.2 runIde             # an IDE with the plugin and test-project/ open
./gradlew -Pversion=0.1.2 test buildPlugin   # build/distributions/Bloodwing-0.1.2.zip
./gradlew -Pversion=0.1.2 verifyPlugin       # compatibility with the oldest and newest supported IDEs
```

Development builds stay at `0.1.2` until Bloodwing is stable. To reuse a local IDE for compilation and tests, add `-PlocalIde="/Applications/IntelliJ IDEA.app"`.

[AGENTS.md](AGENTS.md) describes the code and its rules.

## Distribution

Use the ZIP for local installation. The release workflow is manual and requires a separate Marketplace listing and credentials for Bloodwing.

## License

Bloodwing is a fork of [Mike Hartington’s idea-blood](https://github.com/mhartington/idea-blood). The original [MIT license and copyright notice](LICENSE) are included in the plugin JAR. This project isn't affiliated with or endorsed by the authors of Blood.
