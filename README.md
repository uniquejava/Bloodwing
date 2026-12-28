# Bloodwing

Bloodwing adds local code completion to [Mike Hartington’s Blood plugin](https://github.com/mhartington/idea-blood) for JetBrains IDEs 2025.3 and newer. It works without a running [Blood](https://github.com/anomalyco/blood) language server.

## Try it

In **Settings → Plugins → ⚙ → Install Plugin from Disk**, select the built ZIP and restart if prompted. This fork keeps the original plugin ID. Installing it replaces Blood, and an upstream Marketplace update can replace Bloodwing. To switch back, uninstall Bloodwing and reinstall Blood.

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
- *New > Blood File*
- Diagnostics, hover and navigation through `blood lsp`, in IDEs that support language servers and when [Blood](https://github.com/anomalyco/blood) is installed

The plugin looks for `blood` on your `PATH`, then in the folders its installers use. It starts the language server only in trusted projects.

## Development

```sh
./gradlew runIde                             # an IDE with the plugin and test-project/ open
./gradlew -Pversion=0.1.1 test buildPlugin   # build/distributions/idea-blood-0.1.1.zip
./gradlew verifyPlugin                       # compatibility with the oldest and newest supported IDEs
```

To reuse a local IDE for compilation and tests, add `-PlocalIde="/Applications/IntelliJ IDEA.app"`.

[AGENTS.md](AGENTS.md) describes the code and its rules.

## Distribution

Use the ZIP locally. The inherited release workflow targets the original Marketplace ID. Do not run it for this fork.

## License

[MIT](LICENSE). This project isn't affiliated with or endorsed by the authors of Blood.
