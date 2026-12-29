# Bloodwing

Bloodwing provides local code completion and editor support for [Blood](https://github.com/anomalyco/blood) in JetBrains IDEs 2025.3 and newer. Completion works without a running language server.

## Try it

If you have the original Blood plugin or Bloodwing 0.1.1 installed, uninstall it first. They use the original Marketplace ID and register the same language and file type.

In **Settings → Plugins → ⚙ → Install Plugin from Disk**, select the built ZIP and restart if prompted. **Installed** should show **Bloodwing** by **uniquejava**. The independent plugin ID is `io.github.uniquejava.bloodwing`. Future updates to the original Blood plugin do not apply to this ID.

## Local completion

Open [shop.blood](test-project/src/shop.blood) and type a dot to see members. You can also invoke **Code → Code Completion → Basic**. Try the edits below one at a time and undo each before moving on.

### Follow a value through a call chain

In the test `"completion after a function call"`, delete `.sku.trim().len()` and type a dot after `sample_line(" tea ")`. Choose `sku`, then type `.tr` and accept `trim`. The caret lands after `()`, ready for `.len()`. Each dot uses the type of the preceding result.

| Expression | Example suggestions |
| --- | --- |
| `lines.` for `lines: Vec<Line>` | `is_empty()`, `len()`, `push(move x: Line)` |
| `lines[0].` or `first.` after `let first = lines[i]` | `sku`, `qty`, `status`, `total()` |
| `sample_line(" tea ").sku.trim().` | `len()`, `clone()`, `starts_with(prefix: str)` |
| `counts.` for `counts: Map<str, u64>` | `insert(move k: str, move v: u64)`, `get_cloned(k: str)` returning `Option<u64>` |

In the test `"collection method signatures"`, compare `lines.push` and `counts.insert`. The popup shows known type arguments for `Vec`, `Map` and `Set`. Accepting a method inserts its name and parentheses, reuses existing parentheses and places the caret inside if the method takes arguments.

### Fill a struct

In the test `"fill required fields"`, clear the contents of the first `Shipment { … }` and leave the caret between the braces.

1. Invoke **Basic** with no field name typed and choose **Fill required fields**.
2. Type `"tea"`, press **Tab**, type `2` and press **Tab** again to finish. You should have `Shipment { sku: "tea", units: 2 }`. The `packed` field keeps its default.
3. In the second initializer, delete only `units: 1` and repeat the action. The shorthand `sku` stays in place and only `units` is added.

To fill one field, type its prefix and press **Enter** or **Tab** on the suggestion. Bloodwing inserts the field name, a colon and a space, preserving an existing value. Fields with defaults remain available individually. The bulk action disappears once all required fields are present or the initializer uses `..base`.

### Scope

Completion reads the current file, including unsaved edits. It uses block scopes, same-file declarations, explicit return types and common Blood 0.0.26 signatures for `Vec`, `Map`, `Set`, `str`, `Option` and `Result`. In type annotations and common container type arguments it suggests types. After a top-level `pub` or `priv` it suggests declaration keywords.

Bloodwing skips comments and literal text while completing code inside string interpolation. Cross-file resolution, generic constraint solving and full type inference are outside its scope.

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

## Acknowledgements

Bloodwing grew out of [idea-blood](https://github.com/mhartington/idea-blood) by Mike Hartington. It is now maintained independently by [uniquejava](https://github.com/uniquejava). This project isn't affiliated with or endorsed by the authors of Blood.

## License

The plugin JAR includes the original [MIT license and copyright notice](LICENSE).
