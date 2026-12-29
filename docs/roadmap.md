English · [简体中文](roadmap.zh-CN.md)

# Bloodwing roadmap

## 0.4.0 · Run Blood tests in the IDE

The [0.4.0 milestone](https://github.com/uniquejava/Bloodwing/milestone/1) tracks progress. Each issue contains the acceptance criteria and test cases. Start with #26. Once it lands, #27 and #28 can proceed independently.

| Task | What developers can do | Blocked by |
| --- | --- | --- |
| [T1 · #26](https://github.com/uniquejava/Bloodwing/issues/26) | Run one named test from the gutter, inspect console output, stop and rerun it. | None |
| [T2 · #27](https://github.com/uniquejava/Bloodwing/issues/27) | Run tests related to the current file or all tests in its Blood package. | #26 |
| [T3 · #28](https://github.com/uniquejava/Bloodwing/issues/28) | Browse the IDE test tree, open a failing assertion and rerun just the failures. | #26 |

Try the full workflow in the [shop example](../test-project/src). Run “too many is refused” on its own. Then open [prices.blood](../test-project/src/prices.blood) and run related tests. Blood can select tests in other files even though this file declares none. Finally, change an expected total in a temporary copy, run the package, follow the failure to the assertion, correct it and rerun the failed test.

The [execution diagram](architecture.md#running-programs-and-tests) shows where test support fits alongside program runs.

## Candidates for later releases

The version targets are provisional. The [editor design](architecture.md#editing-and-structure-view) covers comments, strings and Structure View. The [shared type queries](architecture.md#custom-enums-and-generic-structures) support enum completion and generic structures.

| Target | Task | Example |
| --- | --- | --- |
| 0.4.x | T4 · Custom enum completion | In a `Line` initializer, complete `status: .` with `Open` or `Paid` from another file. In a simple `match`, suggest remaining variants and preserve existing arguments. |
| 0.4.x | T6 · Comments and block strings | Continue `///` on Enter, toggle a documentation comment without leaving a stray slash and pair triple quotes with the caret inside the block. |
| 0.5.0 | T5 · Structure View | Find types, functions, services, layers and tests without LSP. Navigate to the correct `Line` in `shop` or `shop.invoice` when a namespace reopens. |
| 0.5.0 | T7 · Generic structures | With an explicit type such as `Box<Line>`, use the concrete type in member completion, local type hints and parameter info. Leave unresolved arguments unknown. |

## Build policy

Run `./gradlew test buildPlugin` locally during development. Only pushing a new `vMAJOR.MINOR.PATCH` tag triggers automatic CI. Marketplace publishing remains manual. See [Releasing](../CONTRIBUTING.md#releasing).
