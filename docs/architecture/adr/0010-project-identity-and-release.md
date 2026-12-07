# ADR-0010: Project identity, publishing and contributions

Status: accepted (ANSWERS.md, 2026-12-07; local publishing per DEPLOYMENT_PROMPT.md, 2026-12-07)

## Decision

- Maven group id and Java root package: `io.github.reqhelme` (namespace verified in the Sonatype
  Central Portal). Repository `https://github.com/reqhelme/reqhelme`, default branch `master`.
  User-facing identifiers stay short: properties `reqhelme.*`, metrics `reqhelme.client.*`.
  Logger categories follow packages (`io.github.reqhelme.http`).
- Publishing uses the Central Portal through `central-publishing-maven-plugin` in a `release` profile
  (sources, Javadoc, CycloneDX SBOM, GPG signing). `autoPublish` is false: an upload is validated but
  only becomes public when a maintainer publishes it in the Portal. The BOM is standalone and has its
  own signing/publishing profile. Legacy OSSRH/Nexus staging is not used.
- Releases are deployed from the maintainer's machine through IntelliJ IDEA run configurations
  (`.run/`): `release-dry-run` builds and signs the bundle without uploading (`skipUpload`),
  `release` uploads it, `snapshot` deploys SNAPSHOT versions. Enforcer checks refuse SNAPSHOT
  releases and inconsistent module versions. Credentials stay in the maintainer's `settings.xml`;
  signing uses the local gpg-agent with the key chosen by `gpg.keyname`. GitHub Actions build and
  check but never publish, and hold no Sonatype or GPG secrets. Procedure: `docs/RELEASING.md`.
- No artifact is published without the owner's explicit approval.
- Contributions use the Developer Certificate of Origin. Every PR commit needs a `Signed-off-by`
  matching its author, checked by `.github/workflows/dco.yml`. No CLA.
- Versioning follows SemVer. Before 1.0.0 the API is experimental. An API/SPI compatibility check
  (japicmp) is added once a first release exists to compare against.

## Release path

`0.1.0-SNAPSHOT` (development) → alpha (core HTTP and execution) → beta (enterprise features) →
release candidates (all approved phases, final verification) → `1.0.0`.
