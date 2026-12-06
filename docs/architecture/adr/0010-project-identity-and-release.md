# ADR-0010: Project identity, publishing and contributions

Status: accepted (ANSWERS.md, 2026-12-07)

## Decision

- Maven group id and Java root package: `io.github.reqhelme` (namespace verified in the Sonatype
  Central Portal). Repository `https://github.com/reqhelme/reqhelme`, default branch `master`.
  User-facing identifiers stay short: properties `reqhelme.*`, metrics `reqhelme.client.*`.
  Logger categories follow packages (`io.github.reqhelme.http`).
- Publishing uses the Central Portal through `central-publishing-maven-plugin` in a `release` profile
  (sources, Javadoc, CycloneDX SBOM, GPG signing). `autoPublish` is false: an upload is validated but
  only becomes public when a maintainer publishes it in the Portal. The BOM is standalone and has its
  own signing/publishing profile. Credentials come from CI secrets or `settings.xml`, never from the
  repository. Legacy OSSRH/Nexus staging is not used.
- The release workflow is manual and refuses snapshot versions. No artifact is published without the
  owner's explicit approval.
- Contributions use the Developer Certificate of Origin. Every PR commit needs a `Signed-off-by`
  matching its author, checked by `.github/workflows/dco.yml`. No CLA.
- Versioning follows SemVer. Before 1.0.0 the API is experimental. An API/SPI compatibility check
  (japicmp) is added once a first release exists to compare against.

## Release path

`0.1.0-SNAPSHOT` (development) → alpha (core HTTP and execution) → beta (enterprise features) →
release candidates (all approved phases, final verification) → `1.0.0`.
