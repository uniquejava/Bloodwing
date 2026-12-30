English · [简体中文](roadmap.zh-CN.md)

# Bloodwing roadmap

<a name="candidates-for-later-releases"></a>

## Development queue

The [0.4.0 milestone](https://github.com/uniquejava/Bloodwing/milestone/1) covers all eight tickets. Take the first open, unblocked `ready-for-agent` ticket in the order below. GitHub tracks status, dependencies and acceptance criteria. The order is a preference, so independent work can proceed when a ticket is blocked.

| Order | Ticket | Example |
| --- | --- | --- |
| 1 | [T4 · #29 · Custom enum completion](https://github.com/uniquejava/Bloodwing/issues/29) | Complete `status: .` with `Open` or `Paid` from another file. In a simple `match`, suggest remaining variants and preserve existing arguments. |
| 2 | [T8 · #33 · Pattern-bound locals](https://github.com/uniquejava/Bloodwing/issues/33) | When `average(classroom)` returns `Option<u64>`, complete `$me` as `$mean` with type `u64` in the `.Some(mean)` branch. Keep the binding out of `else` and the code after the block. |
| 3 | [T6 · #31 · Comments and block strings](https://github.com/uniquejava/Bloodwing/issues/31) | Continue `///` on Enter, toggle a documentation comment without leaving a stray slash and pair triple quotes with the caret inside the block. |
| 4 | [T5 · #30 · Structure View](https://github.com/uniquejava/Bloodwing/issues/30) | Find types, functions, services, layers and tests without LSP. Navigate to the correct `Line` in `shop` or `shop.invoice` when a namespace reopens. |
| 5 | [T7 · #32 · Generic structures](https://github.com/uniquejava/Bloodwing/issues/32) | For `Parcel<Line>`, use the concrete type in member completion, local type hints and parameter info. Leave unresolved arguments unknown. |

The [editor design](architecture.md#editing-and-structure-view) covers comments, strings and Structure View. The [shared type queries](architecture.md#custom-enums-and-generic-structures) support enum completion and generic structures.

## 0.4.0 · Test runner

| Task | What developers can do | Blocked by |
| --- | --- | --- |
| [T1 · #26](https://github.com/uniquejava/Bloodwing/issues/26) | Run one named test from the gutter, inspect console output, stop and rerun it. | None |
| [T2 · #27](https://github.com/uniquejava/Bloodwing/issues/27) | Run tests related to the current file or all tests in its Blood package. | #26 |
| [T3 · #28](https://github.com/uniquejava/Bloodwing/issues/28) | Browse the IDE test tree, open a failing assertion and rerun just the failures. | #26 |

Try the full workflow in the [shop example](../test-project/src). Run “too many is refused” on its own. Then open [prices.blood](../test-project/src/prices.blood) and run related tests. Blood can select tests in other files even though this file declares none. Finally, change an expected total in a temporary copy, run the package, follow the failure to the assertion, correct it and rerun the failed test.

The [execution diagram](architecture.md#running-programs-and-tests) shows where test support fits alongside program runs.

## Build policy

Run `./gradlew test buildPlugin` locally during development. Only pushing a new `vMAJOR.MINOR.PATCH` tag triggers automatic CI. Marketplace publishing remains manual. See [Releasing](../CONTRIBUTING.md#releasing).
