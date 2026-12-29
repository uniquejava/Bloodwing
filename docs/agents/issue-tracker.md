# GitHub Issues

Write new issue titles and bodies in English by default.

Track Bloodwing specs and tickets in [uniquejava/Bloodwing](https://github.com/uniquejava/Bloodwing/issues). This checkout also has an upstream remote. Pass `--repo uniquejava/Bloodwing` to every `gh issue` and `gh pr` command. Before the first write, verify the target with `gh repo view uniquejava/Bloodwing --json nameWithOwner`.

## Ticket size

Search open and closed issues with `gh issue list --repo uniquejava/Bloodwing --state all --search QUERY`. Reuse the existing ticket for follow-ups. A clear request can go straight to one ticket without a spec.

Start with the smallest number of tickets that covers the user workflow. If the same walkthrough verifies several cases, keep them as acceptance criteria together. For example, completing a type from another file, filling its fields and calling its methods can all be checked in one editor session. Keep the shared lookup code and regression tests with that behavior.

Propose a split only when the results are useful and independently deliverable, or a concrete constraint requires staged work. Explain why one ticket would be impractical, what each ticket delivers and which prerequisites genuinely block it. Confirm the split and dependencies with the user before publishing.

## Publish and verify

- Use `/to-spec` for a shared specification and `/to-tickets` for implementation tickets. Include the observable outcome, scope, acceptance criteria and any references needed to work without the original conversation.
- Create an implementation ticket with `gh issue create --repo uniquejava/Bloodwing --title TITLE --body-file FILE --label ready-for-agent`.
- When deriving tickets from an existing issue, pass `--parent NUMBER` and include the parent's title and link in each child. Omit the Parent section for standalone tickets. Verify the children appear on the parent. Leave the parent open for its own review.
- Create prerequisites first. Use `--blocked-by NUMBER` only when work cannot start without that ticket. A parent link alone creates no dependency. Omit the Blocked by section when GitHub records the dependencies. If native links are unavailable, list the blocking issue numbers in the body.
- For existing issues, use `gh issue edit PARENT --repo uniquejava/Bloodwing --add-sub-issue CHILD` or `gh issue edit CHILD --repo uniquejava/Bloodwing --add-blocked-by BLOCKER`.

## Read and update

- Verify each published ticket with `gh issue view NUMBER --repo uniquejava/Bloodwing --json title,body,comments,labels,parent,blockedBy`. Read the comments and any linked spec before implementation.
- For `/implement`, count open blockers with `gh issue view NUMBER --repo uniquejava/Bloodwing --json blockedBy --jq '[.blockedBy.nodes[] | select(.state == "OPEN")] | length'`. Check any fallback links in the body too. Closed blockers allow work to proceed.
- Use `gh issue edit` to update labels or scope. Post the outcome with `gh issue comment` before running `gh issue close`.

**PRs as a request surface: no.**
