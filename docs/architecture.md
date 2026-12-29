English · [简体中文](architecture.zh-CN.md)

# Bloodwing architecture

The three diagrams describe Bloodwing's target architecture. Editing and Structure View use the current document. Completion and hints can also query declarations in the same package. Program and test runs use the Blood toolchain. See the [roadmap](roadmap.md) for release targets and examples.

## Editing and Structure View

```mermaid
flowchart TD
    Doc["Editor document"] --> Lex["BloodLexer"]
    Lex --> Tokens["Tokens near the caret"]
    Tokens --> Comments["Doc comments"]
    Tokens --> Strings["Block string pairing"]
    Lex --> File["BloodAnalysis"]
    File --> Items["Sections, owners, offsets"]
    Items --> Outline["Structure View"]
    Outline --> Jump["Navigate to declaration"]
    File --> Decl["Completion and hints"]
```

Typing actions use the context at the caret. For example, typing `///` inside a string should leave the text intact. Structure View needs declarations, owners and positions across the document. In the [shop example](../test-project/src/shop.blood), the two `Line` entries belong under `shop` and `shop.invoice`. Selecting either should jump to its own declaration. Service operations and layer implementations also belong under their respective owners. These actions should work during indexing and without LSP.

## From a dot to a list of members

Type `cart[0].` in the [shop tests](../test-project/src/shop_tests.blood). Even with the definition file closed, the editor offers `sku`, `qty`, `status` and `total()`. A second type called `Line` has an `amount` field. Why does the editor leave it out?

The arrows show how information reaches the editor. Completion, type hints and parameter info reuse the file analysis. Each request gets its own scope.

```mermaid
flowchart TD
    Doc["Editor document"] --> A["BloodAnalysis"]
    A --> S["BloodScope"]
    Files["Other source files"] --> I["BloodDeclarationIndex"]
    P["Package source rules"] --> Q["siblingDeclarations"]
    I --> Q
    Q --> S
    Std["Built-in signatures"] --> S
    S --> Types["Members and signatures with known type arguments"]
    S --> Variants["Expected enum and its variants"]
    Variants --> C["Completion"]
    Variants --> Match["Match arm completion"]
    Types --> C
    Types --> H["Type hints"]
    Types --> PInfo["Parameter info"]
```

1. **Read the current text.** [BloodAnalysis](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/analysis/BloodAnalysis.kt) records [namespace sections](../GLOSSARY.md#namespace-section), declarations, owners, parameters and fields. It reuses a snapshot while the document stamp and source identity match. The snapshot holds no caret or local scope from the previous request.
2. **Find declarations in other files.** [BloodDeclarationIndex](../src/main/kotlin/io/github/uniquejava/bloodwing/index/BloodDeclarationIndex.kt) groups declarations by [namespace](../GLOSSARY.md#namespace) using only the indexed file. At query time, `siblingDeclarations` applies the [package source rules](../src/main/kotlin/io/github/uniquejava/bloodwing/project/BloodPackage.kt) and excludes the current file. A manifest edit can change the result without changing the indexed declarations.
3. **Resolve the receiver.** [BloodScope](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/resolve/BloodScope.kt) finds the local binding for `cart`. Indexing a `Vec<Line>` yields a `Line`. [BloodNamespace](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/resolve/BloodNamespace.kt) looks up the fields and methods in `shop`. The [same source file](../test-project/src/shop.blood) also declares `shop.invoice.Line`. Its `amount` field belongs to that namespace. An ambiguous declaration stops inference that depends on it.
4. **Present the result.** The [completion contributor](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/completion/BloodCompletionContributor.kt) handles priority, parentheses and template insertion. The [type hints provider](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/hints/BloodTypeHintsProvider.kt) visits bindings and shows `Line` for `first` and `str` for `label`. Turning hints off leaves completion available.

In `Line.new("mug", 2)`, [call analysis](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/analysis/BloodCalls.kt) finds the call and argument at the caret. `BloodScope` resolves `Line.new` using the same scope and members as completion. The [parameter info handler](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/hints/BloodParameterInfoHandler.kt) supplies the signature and highlight range to IDEA. When the caret enters a nested call, the popup stays anchored to the outer call and shows the inner signature.

All three editor entry points pass a `siblingDeclarations` lookup bound to the current file. Resolution asks for declarations by namespace. The index adapter handles IntelliJ index availability. If the project is indexing, the source scope is unknown or the index becomes unavailable during a query, current-file declarations and built-in signatures remain available.

### Custom enums and generic structures

- **Enum variants.** Store the variants with their declaring enum. For `status: .`, the field type selects `Status` and its `Open` and `Paid` variants. In `match l.status`, the subject supplies the type. Completion can then filter out simple cases already covered. A guarded arm may still leave the variant reachable.
- **Generic arguments.** Keep the declaration of `Box<T>` generic in the index. When a use site supplies `Box<Line>`, resolve a field of type `T` as `Line`. Completion, type hints and parameter info should share that substitution. Unknown arguments stay unknown.

## Manifest completion

[Manifest completion](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/completion/BloodManifestCompletion.kt) uses the current document's delimiters to locate a field or list. The [manifest rules](../src/main/kotlin/io/github/uniquejava/bloodwing/project/BloodManifest.kt) supply the allowed fields and variants. For `entry`, the declaration index stores the Run action's eligible functions under a separate `<main>` key. This query spans namespaces within the same package and applies the current source layout. For `toolchain`, the plugin reads Blood's local installation directories without starting the compiler.

## Package map

The [Kotlin root package](../src/main/kotlin/io/github/uniquejava/bloodwing) is `io.github.uniquejava.bloodwing`. It holds `BloodLanguage` and `BloodFileType`. All Kotlin packages belong to one Gradle plugin project. A [Blood package](../GLOSSARY.md#blood-package) belongs to a user’s Blood project.

| Change | Start here |
| --- | --- |
| Lexer state, contextual keywords, interpolation and flat PSI | [lang.syntax](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/syntax) |
| File declarations, field defaults and explicit signatures | [lang.analysis](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/analysis) |
| Shadowing, members, call chains and local type inference | [lang.resolve](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/resolve) |
| Collection methods, type argument substitution and common standard library paths | [lang.std](../src/main/kotlin/io/github/uniquejava/bloodwing/lang/std) |
| Manifest rules, source selection and cross-file lookup | [project](../src/main/kotlin/io/github/uniquejava/bloodwing/project) and [index](../src/main/kotlin/io/github/uniquejava/bloodwing/index) |
| Completion UI, templates, inline type hints and parameter info | [ide.completion](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/completion) and [ide.hints](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/hints) |
| Colors, new files, folding, formatting and typing | [ide.highlighting](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/highlighting), [ide.actions](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/actions) and [editor](../src/main/kotlin/io/github/uniquejava/bloodwing/editor) |
| Finding the executable and starting an optional language server | [toolchain](../src/main/kotlin/io/github/uniquejava/bloodwing/toolchain) and [lsp](../src/main/kotlin/io/github/uniquejava/bloodwing/lsp) |
| Run icons, Current File and Blood run configurations | [ide.run](../src/main/kotlin/io/github/uniquejava/bloodwing/ide/run) |

### Three distinctions that affect completion

- **Workspace and package.** [Workspace members](../GLOSSARY.md#workspace-member) can share a language server. Cross-file lookup stays within one package and namespace, applying `src`, `unloaded` and `batches`. Completion sees pending manifest edits. Server selection uses saved workspace membership.
- **[Service](../GLOSSARY.md#service) and [layer](../GLOSSARY.md#layer).** [Prices](../test-project/src/prices.blood) declares an operation. [Prices.Fixed](../test-project/src/fixed_prices.blood) supplies its implementation. Completing `Prices.` offers `cents` once. The implementation adds no free function.
- **Private access.** In Blood 0.0.26 a different file in the same package and namespace can call the private function `item_count` by its bare name. A qualified call fails. Private associated methods are file-local. Dropping every private declaration from the index would lose valid calls.

See [#13](https://github.com/uniquejava/Bloodwing/issues/13) for the original requirements. Check the [cross-file editor tests](../src/test/kotlin/io/github/uniquejava/bloodwing/ide/completion/BloodPackageCompletionTest.kt) and [type hint tests](../src/test/kotlin/io/github/uniquejava/bloodwing/ide/hints/BloodTypeHintsTest.kt), then try the [shop walkthrough](../README.md#development).

### External tools and plugin identity

The Run gutter icon and the toolbar use the same entry points from `BloodAnalysis`. For a package source, the run configuration launches `blood run namespace.main` in the package directory. A standalone script runs by path in its own directory. The Run action checks project trust and finds the executable independently of LSP support.

Blood 0.0.26 provides diagnostics, hover and navigation through its language server. Its initialization response advertised neither completion nor inlay hints. Only the [LSP adapter](../src/main/kotlin/io/github/uniquejava/bloodwing/lsp/BloodLspServerSupportProvider.kt) uses the IntelliJ LSP module, registered through an [optional descriptor](../src/main/resources/META-INF/blood-lsp.xml). Startup requires a trusted project, an eligible package and a Blood executable.

When moving classes, update implementation names in [plugin.xml](../src/main/resources/META-INF/plugin.xml) and the optional descriptor. Keep the [plugin identity and incompatibility declaration](../AGENTS.md#rules-that-are-easy-to-break), index name and settings identifiers stable. The [build](../build.gradle.kts) packages the [original license](../README.md#credits-and-license) as `META-INF/LICENSE` in the JAR.

## Running programs and tests

Target selection happens before process startup. Both program and test runs check project trust and locate the Blood executable. Neither requires LSP.

```mermaid
flowchart TD
    Main["main gutter icon or Current File"] --> Run["Program configuration"]
    One["Single test"] --> Tests["Test configuration"]
    Many["Related tests or package"] --> Tests
    Run --> Checks["Project trust and Blood executable"]
    Tests --> Checks
    Checks --> Program["blood run"]
    Checks --> CLI["blood test"]
    Program --> Console["Run console"]
    CLI --> Console
    CLI --> Tree["IDE test tree"]
```

The plugin chooses the target and working directory. Blood selects the related tests, which may live in other files. The test tree uses the CLI results to identify failures and navigate to the source.

## Lessons from RustRover

**Scope of the study.** RustRover 2026.3.2, build RR-263.8311.220 for macOS arm64. The observations below come from the bundled plugin descriptors, JVM class references and public signatures. They show runtime module dependencies. They do not establish the number of source projects or the cost of a query.

Start at `RustRover.app/Contents/plugins/intellij-rust/lib/`. The main JAR, `intellij-rust.jar`, contains no JVM classes. Its `META-INF/plugin.xml` declares **38 content modules**, including a completion ranking library.

| Bundled module | Observed responsibilities |
| --- | --- |
| `light.base` | Lexer, parsing, PSI, stub types, formatting and some typing handlers |
| `common` | Shared representations built on `light.base` |
| `core` | Project model, resolution, inference, completion, inspections and refactoring. The JAR contains 7,609 JVM class files, including compiler-generated classes |
| `frontend` | Depends on `common`, `light.base` and `light.frontend`. It has no direct dependency on `core` |
| `debugger`, `terminal` and integrations | Separate modules cover debugging, terminal support, coverage, profiling, ML completion and MCP |

The descriptor `META-INF/rust-core.xml` in `modules/intellij.rustrover.core.jar` registers 225 local inspections, 17 completion contributors, 7 stub indexes, 4 inlay providers, 3 parameter info handlers and 2 run marker contributors. These are counts of registrations in that descriptor.

### Which ideas transfer

| Rust plugin evidence | Choice for Bloodwing |
| --- | --- |
| `cargo.project` contains `CargoProjectsService`. The separate `CrateGraphService` finds compilation units | Distinguish workspace membership, package source selection and namespace sections |
| `resolve2.CrateDefMap`, `resolve.ImplLookup` and `RsNamedElementIndex` serve distinct purposes | Let the index find candidates and resolution determine their meaning at the use site |
| Completion, hints and parameter information all reference `Ty`. `RsInferenceResult` exposes expression types, resolved fields and methods | Share declaration and type queries across editor features. Leave uncertain types unknown |
| Rust registers both `RsCompletionContributor` and `RsDumbAwareCompletionContributor` | Keep local completion available and add cross-file candidates when indexes are ready |
| `lang.core` also contains macro expansion, THIR, MIR and data flow analysis | Rely on the Blood toolchain for full semantic diagnostics. Add local analysis where an editor feature needs it |

### Possible next steps

If [Structure View](roadmap.md#candidates-for-later-releases) or refactoring requires named PSI elements, evaluate moving from a [file-based index](https://plugins.jetbrains.com/docs/intellij/file-based-indexes.html) to [stub indexes](https://plugins.jetbrains.com/docs/intellij/stub-indexes.html).
