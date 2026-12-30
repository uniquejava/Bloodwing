# Blood plugin for JetBrains IDEs

Editor support for [Blood](https://github.com/anomalyco/blood) (`.blood`), written in Kotlin. Local completion and hints share lexer-based analysis. The optional `blood lsp` provides diagnostics, hover and navigation.

## Agent skills

Keep project-wide agent instructions in this file. Use a nested `AGENTS.md` for directory-specific rules.

### Matt Pocock's skills

Choose the skill that fits the request. Read its `SKILL.md` before acting. If it is missing from the skill list, check `~/.agents/skills/<name>/SKILL.md`.

- `/to-spec` records an agreed design when several changes need a shared specification. Confirm how the user-visible behavior will be tested.
- `/to-tickets` starts with **one ticket per user goal**. Check existing issues first. Keep related cases, implementation steps, tests, samples and documentation in that ticket. Use the [ticket sizing rules](docs/agents/issue-tracker.md#ticket-size) before proposing a split.
- `/triage` evaluates incoming issues and applies the labels below.
- `/implement` starts when the user asks for implementation. Read the ticket, comments and linked spec, state the ticket title and check open blockers. Invoke `/tdd` before changing behavior. After committing, use `/code-review` to review all commits for the task and commit any fixes separately.

For follow-ups, update the existing ticket. Questions and minor polish do not need a new ticket. If the user only asks for a ticket, stop after verifying it on GitHub.

### Roadmap priorities

Prioritize improvements developers will notice in everyday coding. Weigh how often a problem occurs, how much it interrupts the task and how many workflows benefit from fixing it. Give concrete problems reported during real use priority over assumptions about what someone will learn next. Tutorial order does not determine ticket priority.

### Next ticket

When the user says “继续下一张票” or asks for the next ticket, implement **one** ticket without asking them to pick it.

1. If the user names a ticket, use it. Otherwise read the [Development queue](docs/roadmap.md#development-queue) from top to bottom.
2. Select the first open `ready-for-agent` ticket with no open blockers. Check GitHub's `blockedBy` and any dependencies in the issue body using the [tracker instructions](docs/agents/issue-tracker.md#read-and-update). If none qualifies, report whether the queue is complete or what prevents progress.
3. Follow `/implement` through verification and review, then post the outcome and close the completed issue on GitHub. Stop after that ticket.

### Issue tracker

Use GitHub Issues in `uniquejava/Bloodwing` for specs and tickets. See [Issue tracker](docs/agents/issue-tracker.md).

Keep one active milestone for the next release. Use the roadmap for priority and GitHub for status and dependencies. Keep both roadmap languages in sync when changing the order.

### Triage labels

Use the five default Matt Pocock triage labels. See [Triage labels](docs/agents/triage-labels.md).

### Domain docs

Bloodwing has a single domain context. See [Domain docs](docs/agents/domain.md).

## Commands

```sh
./gradlew test                                   # all tests
./gradlew test --tests '*BloodLexerTest*'        # one class
BLOOD_CORPUS=/path/to/blood ./gradlew test       # also lex every .blood file in a checkout
./gradlew buildPlugin                            # build/distributions/Bloodwing-<version>.zip
./gradlew runIde                                 # sandbox IDE with test-project/ open
```

- In IDEA, the shared run configuration `Run Plugin (test-project)` (in `.run/`) does the same as `runIde`.
- `runIde` opens a window and can stop at a license screen that only a person can answer. Stopping the Gradle task can leave the IDE process running.
- `corpus` is skipped without `BLOOD_CORPUS`. Both `testServerAnswersHover` and `testOnlyOpenedPackagesStartServersAndMembersShareOne` return early without a `blood` executable. Say so if you rely on them.

## Where things are

Kotlin sources are in `src/main/kotlin/io/github/uniquejava/bloodwing/`. Use the [package map](docs/architecture.md#package-map) to find the code for a feature.

- Check `BloodWords.kt` and `isContextualKeyword` in `BloodLexer.kt` together when changing keywords.
- Register extensions in `src/main/resources/META-INF/plugin.xml`. Keep optional LSP registrations in `blood-lsp.xml`.
- For New > Blood File, check `ide/actions/NewBloodFileAction.kt` and `src/main/resources/fileTemplates/internal/` together.

## Rules that are easy to break

- **Contextual keywords.** `from`, `scope`, `all`, `needs`, `type` and others are ordinary names more often than keywords. Never add them to `RESERVED`. Decide from the neighbouring text, and test both readings (`contextualWordsAsKeywords`, `contextualWordsAsNames`).
- **Lexer state.** `getState()` must be 0 only when no string, hole or context is pending, because the editor restarts lexing from state 0. Put anything remembered between tokens into `currentState()`. `testIncrementalHighlightingMatchesFull` guards this.
- **The lexer never fails.** Tokens must be non-empty, contiguous and cover the whole text, even for half-typed code.
- **Strings.** An ordinary or block string is `STRING_START`, parts, then `STRING_END`; a raw string is one `STRING`. Ordinary strings may span lines. Code inside `${}` is lexed as code and can nest.
- **A new token type** needs a color in `BloodSyntaxHighlighter.KEYS`; a new color key also needs an entry in `BloodColorSettingsPage`.
- **LSP stays optional.** Only code under `lsp/` may use `com.intellij.platform.lsp`, and it is registered in `META-INF/blood-lsp.xml`, so the plugin still loads in IDEs without that module. Stay silent when `blood` isn't installed, and don't start it in untrusted projects.
- **Compatibility.** The minimum IDE is 2025.3 (`sinceBuild` 253): JVM 21, and Kotlin language and API level 2.2. The IDE supplies the Kotlin stdlib, so don't bundle it. The LSP classes used here are deprecated in 2027.1 but still needed for 2025.3.
- **Plugin ID.** Keep Bloodwing's ID stable at `io.github.uniquejava.bloodwing`. The published upstream ID `dev.mhartington.blood` belongs to Blood and is listed only as incompatible because both plugins register the same language.

## Working on Blood syntax

Don't guess: Blood is pre-alpha and changes without backward compatibility. When these sources disagree, the compiler wins.

| Question | Source in anomalyco/blood (`dev`) |
|---|---|
| Tokens, numbers, comments | [`compiler/syntax/parse/lex.blood`](https://github.com/anomalyco/blood/blob/dev/compiler/syntax/parse/lex.blood) |
| Strings, escapes, `${}` | [`compiler/syntax/parse/string/scan.blood`](https://github.com/anomalyco/blood/blob/dev/compiler/syntax/parse/string/scan.blood) |
| Reserved and contextual words | [`compiler/syntax/parse/token/kinds.blood`](https://github.com/anomalyco/blood/blob/dev/compiler/syntax/parse/token/kinds.blood) |
| Where a construct is allowed | [`editors/tree-sitter/grammar.js`](https://github.com/anomalyco/blood/blob/dev/editors/tree-sitter/grammar.js) |
| How the compiler colors code | [`compiler/diag/render/highlight.blood`](https://github.com/anomalyco/blood/blob/dev/compiler/diag/render/highlight.blood) |
| What the language server supports | [`compiler/lsp/`](https://github.com/anomalyco/blood/tree/dev/compiler/lsp) |
| Writing Blood | [`skills/blood/SKILL.md`](https://github.com/anomalyco/blood/blob/dev/skills/blood/SKILL.md), [`language.md`](https://github.com/anomalyco/blood/blob/dev/skills/blood/references/language.md), or `blood guide` offline |

After a lexer change, run the tests with `BLOOD_CORPUS` set to a fresh clone. Valid Blood must produce no bad tokens. That doesn't prove the *right* token was chosen, so add a case to `BloodLexerTest` too.

## IntelliJ Platform

- [Custom language support](https://plugins.jetbrains.com/docs/intellij/custom-language-support.html)
- [LSP API](https://plugins.jetbrains.com/docs/intellij/language-server-protocol.html)
- [IntelliJ Platform Gradle Plugin](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html)
- [Plugin Verifier](https://github.com/JetBrains/intellij-plugin-verifier): run `./gradlew verifyPlugin` after using a new platform API. It checks the oldest and newest supported IDEs, set in `build.gradle.kts`; add an installed one with `-PverifyIde="/path/to/IntelliJ IDEA.app"`. The first run downloads the IDEs and takes several minutes.

Use `version` in `gradle.properties` for local builds, reinstalls, IDEA run configurations, tags and both release channels. Leave it unchanged for fixes and features unless the user requests a version change. When starting the next development cycle after release, ask the user to choose the next minor or patch version. Show both concrete `-beta` versions based on the current release before running `.github/scripts/release-version.sh next`. Keep notes under Unreleased in `CHANGELOG.md`.

Releases go through `.github/workflows/release.yml`, described in [Releasing](CONTRIBUTING.md#releasing). Change notes come from `CHANGELOG.md`. Keep them out of `plugin.xml`. Never commit or print signing keys or the Marketplace token, and start a release only when asked.

## Before you finish

1. `./gradlew test buildPlugin` passes, with a test for each behavior you changed.
2. For anything visible, add or update a sample in `test-project/` (see its `AGENTS.md`).
3. Add a line under **Unreleased** in `CHANGELOG.md` for anything a user would notice.
4. Say what you didn't check. Tests can't tell whether the plugin looks right in a running IDE.

## Known gaps

- Completion and formatting run locally. Blood 0.0.26 did not advertise server completion, formatting or rename.
- Uncommenting a `///` line removes only two slashes, `"""` doesn't auto-close, and Enter doesn't continue a `///` comment.
