# Security policy

## Reporting a vulnerability

Please report vulnerabilities privately through
[GitHub private vulnerability reporting](https://github.com/reqhelme/reqhelme/security/advisories/new).
Do not open a public issue.

Include what you can: affected version or commit, a description of the impact, and steps or a
minimal example to reproduce. We aim to acknowledge reports within 5 working days and will keep you
updated while a fix is prepared. Credit is given in the release notes unless you prefer otherwise.

## Supported versions

Security fixes are released for the latest minor version (currently 1.0.x).

## Verifying release artifacts

Every artifact on Maven Central is signed with the ReqHelme release key:

```text
Kamil Abiyev (ReqHelme Release Signing)
Fingerprint: ED9B D9B1 E902 160E C9D7  9C03 2270 C407 4252 7F6F
```

```bash
gpg --keyserver keyserver.ubuntu.com --recv-keys ED9BD9B1E902160EC9D79C032270C40742527F6F
gpg --verify reqhelme-client-<version>.jar.asc reqhelme-client-<version>.jar
```

A key change is announced here.

## Security defaults

TLS certificate and hostname verification are on by default, redirects are not followed by
default, and credentials are never written to logs, exception messages or diagnostics. Settings
that weaken these defaults are explicit opt-ins and are logged when used.
