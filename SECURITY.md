# Security policy

## Reporting a vulnerability

Please report vulnerabilities privately through
[GitHub private vulnerability reporting](https://github.com/reqhelme/reqhelme/security/advisories/new).
Do not open a public issue.

Include what you can: affected version or commit, a description of the impact, and steps or a
minimal example to reproduce. We aim to acknowledge reports within 5 working days and will keep you
updated while a fix is prepared. Credit is given in the release notes unless you prefer otherwise.

## Supported versions

ReqHelme is pre-1.0. Only the latest development version receives fixes.

## Security defaults

TLS certificate and hostname verification are on by default, redirects are not followed by
default, and credentials are never written to logs, exception messages or diagnostics. Settings
that weaken these defaults are explicit opt-ins and are logged when used.
