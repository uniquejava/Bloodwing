# Contributing to Bloodwing

Use the [architecture guide](docs/architecture.md) to trace a completion from the editor to its declaration and find the package to change.

## Try the shop example

Use JDK 21 to build the plugin and open [test-project](test-project/) in a sandbox IDE. Bloodwing supports JetBrains IDEs starting with 2025.3. Local builds and the shared IDEA run configuration use the version in [gradle.properties](gradle.properties).

```sh
./gradlew test buildPlugin
./gradlew runIde
```

After indexing, open only [shop_tests.blood](test-project/src/shop_tests.blood). Undo each edit before trying the next.

- In the last test, clear the contents of the `Line` initializer and choose **Fill required fields**. Only `sku` is required.
- Retype the dot after `cart[0]`. Look for `sku`, `qty`, `status`, and `total()`.
- In `unit_price`, complete `Prices` in `needs`. Delete `.cents`, retype the dot, and accept `cents` with Tab. The call should keep `l.sku` and the hint for `price` should read `u64`.

In [shop.blood](test-project/src/shop.blood), compare the `qty` hints in `Line.total` and `shop.invoice.units`. Expect `u64` and `str`, respectively. For formatting and folding, try [editing.blood](test-project/src/editing.blood).

## Releasing

Automatic CI runs only on new version tags. Run `./gradlew test buildPlugin` locally before pushing changes. Branch pushes and pull requests do not trigger builds, and there is no scheduled build.

Set the version once in [gradle.properties](gradle.properties). To release `0.4.0-beta` as `0.4.0`, remove `-beta`, review **Unreleased** in [CHANGELOG.md](CHANGELOG.md), and run `./gradlew patchChangelog`. Commit both files together on `main` and push the commit. The [release workflow](.github/workflows/release.yml) requires a stable version and its release notes.

- **GitHub** — Run `version=$(.github/scripts/release-version.sh tag) && git push origin "refs/tags/v$version"` from the repository root. The script creates a local tag from the committed version. CI rejects a mismatched tag before building the unsigned ZIP.
- **JetBrains Marketplace** — Run **Actions → Release** on the same `main` commit. The default dry run checks and signs without publishing. A live run publishes to Marketplace and attaches the signed ZIP to the matching GitHub release, creating the tag and release if needed.

For both ZIPs, publish the unsigned GitHub build first. Running Marketplace alone creates a release with just the signed ZIP.

Confirm the release succeeded, fetch tags and run `.github/scripts/release-version.sh next`. It checks the file against the latest local release tag on this branch. Choose `minor` for `0.5.0-beta` or `patch` for `0.4.1-beta` after `0.4.0`. There is no default. Commit the resulting change to `gradle.properties` to start the next development cycle.

## Commit messages

Use `type(scope): message` for each commit.

```text
feat(completion): suggest missing struct fields (#2)
fix(lsp): start separate servers for non-member packages
docs(readme): show the plugin in IntelliJ IDEA
```

Choose a lowercase type such as `feat`, `fix`, `docs`, `test`, `refactor`, `build`, `ci` or `chore`.
Use the affected area as the scope. Check recent commits for existing scopes.

Start the English description with an imperative verb and omit the final period.
Aim for a subject of 72 characters or fewer, including any issue reference.
Leave a blank line before the body. Put closing references such as `Closes #12` in the body.

## Check lexer corpus caching

Run these commands from the project root after each step, keeping both Gradle caches enabled.
The XML reports one test. A pass should show `skipped="0"`, `failures="0"` and the expected file count.

```sh
./gradlew test --tests '*BloodLexerTest.corpus'
grep -E '<testsuite |Lexed ' build/test-results/test/TEST-io.github.uniquejava.bloodwing.lang.syntax.BloodLexerTest.xml
```

1. Unset `BLOOD_CORPUS`. Expect `skipped="1"`.
2. Export `BLOOD_CORPUS` pointing to a fresh temporary directory with just `src/a.blood` containing `// ok`. Expect one file to pass.
3. Repeat unchanged, then add `notes.txt` and repeat. Expect `:test UP-TO-DATE` both times.
4. Replace the contents of `src/a.blood` with `/*`. Expect `failures="1"`. Restore `// ok` and check that it passes again.
5. In the temporary directory, create `.svn/` and copy `src/a.blood` to `.svn/b.blood`. Expect two files to pass, even though Gradle normally excludes `.svn/`. Delete the copy and expect one file again.
6. Switch to a second temporary directory containing only a `.blood` file with `/*`. Expect a failure. Unset `BLOOD_CORPUS` and expect a skip.
