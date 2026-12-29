# GitHub Issues

Write new issue titles and bodies in English by default.

Track Bloodwing specs and tickets in [uniquejava/Bloodwing](https://github.com/uniquejava/Bloodwing/issues). This checkout also has an upstream remote. Always pass `--repo uniquejava/Bloodwing` to `gh` when working on this project.

- Check for related work with `gh issue list --repo uniquejava/Bloodwing --state all`. Reuse the existing issue for follow-ups to the same requirement.
- Read the issue and comments with `gh issue view NUMBER --repo uniquejava/Bloodwing --json title,body,comments,labels,parent,blockedBy`. Read any linked spec before implementation.
- Use `/to-spec` to publish the specification as an issue. Use `/to-tickets` to publish independently verifiable changes. Create each issue with `gh issue create --repo uniquejava/Bloodwing --title TITLE --body-file FILE --label ready-for-agent`.
- When working from a spec, link to it in each ticket and pass `--parent SPEC_NUMBER` so GitHub lists the tickets on the spec. Create blockers first. Use `--blocked-by NUMBER` for actual prerequisites and list those dependencies in the ticket body.
- For `/implement`, pick an open ticket with no open blockers. Use `gh issue comment`, `gh issue edit` and `gh issue close` with the same repository flag for updates. Leave completion of the overall spec to its own review.

**PRs as a request surface: no.**
