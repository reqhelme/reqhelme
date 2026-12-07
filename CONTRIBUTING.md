# Contributing to ReqHelme

Thanks for helping. This page covers what we need from a contribution; everything else is normal
GitHub flow.

## Sign your commits (DCO)

ReqHelme uses the [Developer Certificate of Origin](DCO) instead of a CLA. By adding a
`Signed-off-by` line to each commit you certify the statements in that file: that you wrote the
change or otherwise have the right to submit it under the Apache License 2.0.

```bash
git commit -s -m "Fix redirect loop detection"
```

This adds `Signed-off-by: Your Name <you@example.com>`, using your git `user.name` and
`user.email`. Pull requests are checked automatically; a commit without a sign-off fails the check.
To sign off earlier commits: `git rebase --signoff origin/master` and force-push your branch.

The DCO does not transfer copyright. You keep the copyright to your contribution and license it
under the Apache License 2.0.

## Branches and commit messages

Branch from `master` with a lowercase kebab-case name that says what kind of change it is:
`feature/token-refresh`, `fix/deadline-propagation`, `docs/complete-reference`,
`refactor/…`, `perf/…`, `test/…`, `chore/…`. Release and hotfix branches are maintainer-only.

Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) where practical:

```text
feat(client): add reusable request templates
fix(core): preserve parent deadlines
docs(client): document custom serializers
```

Contributors never need a Maven Central account, signing key or credentials: `./mvnw verify` is all
a pull request requires. The release process is in [docs/RELEASING.md](docs/RELEASING.md).

## Before opening a pull request

- **Build and tests pass:** `./mvnw verify` with JDK 25.
- **Tests come with behavior changes.** Network behavior is tested against a local loopback
  server, never external services. No real credentials in tests or fixtures.
- **Keep the invariants** in `docs/architecture/architecture.md`: every wait bounded by the deadline,
  resources released exactly once, no secrets in messages or logs, builders and templates
  immutable, no common-pool usage.
- **Public API and SPI changes** need a short rationale in the PR. Larger design changes start as an
  issue or an ADR in `docs/architecture/adr/`.
- **Documentation:** update the relevant docs when behavior, configuration or defaults change.
- **Comments:** explain why, not what. Skip comments that restate the code.

## Security issues

Do not open public issues for vulnerabilities. See [SECURITY.md](SECURITY.md).

## Code of conduct

Be respectful and constructive. Maintainers may moderate discussions that are not.
