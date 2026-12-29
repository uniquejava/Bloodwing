# Contributing to Bloodwing

Use the [architecture guide](docs/architecture.md) to trace a completion from the editor to its declaration and find the package to change.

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
./gradlew -Pversion=0.1.2 test --tests '*BloodLexerTest.corpus'
grep -E '<testsuite |Lexed ' build/test-results/test/TEST-io.github.uniquejava.bloodwing.lang.syntax.BloodLexerTest.xml
```

1. Unset `BLOOD_CORPUS`. Expect `skipped="1"`.
2. Export `BLOOD_CORPUS` pointing to a fresh temporary directory with just `src/a.blood` containing `// ok`. Expect one file to pass.
3. Repeat unchanged, then add `notes.txt` and repeat. Expect `:test UP-TO-DATE` both times.
4. Replace the contents of `src/a.blood` with `/*`. Expect `failures="1"`. Restore `// ok` and check that it passes again.
5. In the temporary directory, create `.svn/` and copy `src/a.blood` to `.svn/b.blood`. Expect two files to pass, even though Gradle normally excludes `.svn/`. Delete the copy and expect one file again.
6. Switch to a second temporary directory containing only a `.blood` file with `/*`. Expect a failure. Unset `BLOOD_CORPUS` and expect a skip.
