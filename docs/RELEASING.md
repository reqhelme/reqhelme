# Releasing ReqHelme

ReqHelme is published to Maven Central from the maintainer's own machine, through IntelliJ IDEA
run configurations and the Sonatype Central Portal. There is no CI publishing: GitHub Actions only
build and check. Credentials and the signing key never leave the maintainer's machine, and nothing
becomes public until the maintainer presses **Publish** in the Central Portal.

Commands are for PowerShell on Windows, run from the repository root. On Linux or macOS use `./mvnw`
instead of `.\mvnw.cmd`.

- [What gets published](#what-gets-published)
- [Maven profiles](#maven-profiles)
- [One-time setup](#one-time-setup)
- [Development workflow](#development-workflow)
- [Release preparation](#release-preparation)
- [Deployment](#deployment)
- [After publication](#after-publication)
- [Hotfixes](#hotfixes)
- [Snapshots](#snapshots)
- [Signing key maintenance](#signing-key-maintenance)
- [Troubleshooting](#troubleshooting)

## What gets published

Group id `io.github.reqhelme`. All artifacts share one version.

| Artifact | Packaging | Contents |
|---|---|---|
| `reqhelme-parent` | pom | Parent POM (needed by every module POM) |
| `reqhelme-bom` | pom | Version alignment for all modules below; standalone, no parent |
| `reqhelme-core` | jar | Execution primitives |
| `reqhelme-client` | jar | Client API and JDK transport |
| `reqhelme-jackson` | jar | Jackson 3 converter |
| `reqhelme-micrometer` | jar | Micrometer timers |
| `reqhelme-resilience4j` | jar | Resilience4j adapter |
| `reqhelme-transport-okhttp` | jar | OkHttp transport |
| `reqhelme-test` | jar | Mock transport, mock server, JUnit extension |
| `reqhelme-openapi` | jar | OpenAPI-driven mocks |
| `reqhelme-spring-boot-autoconfigure` | jar | Spring Boot 4 auto-configuration |
| `reqhelme-spring-boot-starter` | jar | Starter |
| `reqhelme-dashboard` | jar | Optional diagnostics page |

Every jar module ships the jar, `-sources.jar`, `-javadoc.jar`, a CycloneDX SBOM (`-cyclonedx.json`),
the POM, an `.asc` signature for each file and MD5/SHA-1 checksums. POM-only artifacts ship the POM with signature and checksums (the parent also its SBOM).

Never published:

- `examples/` and `reqhelme-benchmarks/` are local only (gitignored) and not in the default reactor.
  If benchmarks are built with `-Pbenchmarks` together with a publishing profile, the benchmark
  POM sets `skipPublishing`, so it stays out of the bundle.
- No published artifact depends on either of them.

Ordinary library jars, no Spring Boot repackaging, no shading. Optional integrations stay optional:
the client and the starter do not pull in OkHttp, Resilience4j, the dashboard or the test module.

## Maven profiles

| Profile | Command | Effect |
|---|---|---|
| none | `.\mvnw.cmd clean verify` / `clean install` | Normal build and tests. No signing, no credentials, no network calls to Sonatype. |
| `release-dry-run` | `.\mvnw.cmd clean deploy -Prelease-dry-run` | Release checks, tests, sources, Javadoc, SBOM, signing, checksums and the Central bundle. Stops before uploading (`skipUpload`). No Sonatype credentials needed. |
| `release` | `.\mvnw.cmd clean deploy -Prelease` | The same build, then uploads the bundle and waits until the Portal has validated it. Publication stays manual (`autoPublish=false`). |
| `snapshot` | `.\mvnw.cmd clean deploy -Psnapshot` | Uploads a `-SNAPSHOT` version to the Central Portal snapshot repository. Refuses release versions. |

The plugin configuration lives once in the parent POM's `pluginManagement`; the profiles only switch
plugins on and set two properties. The BOM has no parent and carries a small copy of the signing and
publishing setup; keep it in step when plugin versions change.

Release checks (both `release` and `release-dry-run`, Maven Enforcer `release-checks` execution):

- the version is not a SNAPSHOT, and no dependency is a SNAPSHOT;
- description, URL and SCM metadata are present.

Always active: JDK 21 or newer, Maven 3.9 or newer, dependency convergence, no Spring Security.

Plugins: central-publishing-maven-plugin 0.12.0, maven-gpg-plugin 3.2.8, maven-source-plugin 3.3.1,
maven-javadoc-plugin 3.12.0, cyclonedx-maven-plugin 2.9.3, maven-enforcer-plugin 3.6.2,
versions-maven-plugin 2.18.0. Maven Wrapper 3.3.4 running Maven 3.9.11.

## One-time setup

### 1. Sonatype Central Portal

- Account at <https://central.sonatype.com> (signed in with GitHub).
- Namespace `io.github.reqhelme` must show as **Verified** under *Namespaces*.
- For snapshots only: enable **SNAPSHOTs** for the namespace on the same page.
- Generate a publishing token under *Account → Generate User Token*. The token is a username and a
  password pair. A token that was ever shown in a chat, a log or a commit must be revoked in the
  Portal and replaced before use.

### 2. Credentials in your Maven settings

Your real `settings.xml` lives in `%USERPROFILE%\.m2\settings.xml`, outside the repository. Add a
server with id `central` to it; keep everything already there (mirrors, other servers, profiles).

Environment-variable variant:

```xml
<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0">
    <servers>
        <server>
            <id>central</id>
            <username>${env.CENTRAL_USERNAME}</username>
            <password>${env.CENTRAL_PASSWORD}</password>
        </server>
    </servers>
</settings>
```

Set the variables for your Windows user without putting the values on a command line (each command
prompts):

```powershell
[Environment]::SetEnvironmentVariable('CENTRAL_USERNAME', (Read-Host 'Central token username'), 'User')
$secret = Read-Host 'Central token password' -AsSecureString
[Environment]::SetEnvironmentVariable('CENTRAL_PASSWORD', [Net.NetworkCredential]::new('', $secret).Password, 'User')
Remove-Variable secret
```

Restart IntelliJ IDEA afterwards (close all windows) so it inherits the new variables.

Encrypted-password variant (Maven 3.9), instead of environment variables:

```powershell
.\mvnw.cmd --encrypt-master-password
```

The command prompts for a master password and prints `{...}`. Save it in
`%USERPROFILE%\.m2\settings-security.xml`:

```xml
<settingsSecurity>
    <master>{output of the command above}</master>
</settingsSecurity>
```

Then encrypt the token password (it prompts again) and put the printed value in `settings.xml`:

```powershell
.\mvnw.cmd --encrypt-password
```

```xml
<server>
    <id>central</id>
    <username>token-username</username>
    <password>{output of --encrypt-password}</password>
</server>
```

Never put credentials in `pom.xml`, `.mvn/maven.config`, `.run/` files, the repository or command
lines. The release profile does not need credentials until the upload; the dry run needs none.

### 3. GPG

Install [Gpg4win](https://www.gpg4win.org/) (it adds `gpg` to `PATH` and provides a pinentry
window). Check from a new PowerShell window:

```powershell
gpg --version
gpg --list-secret-keys --keyid-format long
```

The current release key:

| | |
|---|---|
| Owner | Kamil Abiyev (ReqHelme Release Signing) |
| Primary key | `2270C40742527F6F`, RSA 4096, sign + certify |
| Fingerprint | `ED9BD9B1E902160EC9D79C032270C40742527F6F` |
| Expires | 2028-12-05 |

Artifacts are signed with the primary key. The encryption subkey (`F359E4534CB8D6AF`) is not used
for signing.

Select the key in your own `settings.xml` (the project POM does not name a key, so another maintainer
uses their own):

```xml
<profiles>
    <profile>
        <id>reqhelme-signing</id>
        <properties>
            <gpg.keyname>ED9BD9B1E902160EC9D79C032270C40742527F6F</gpg.keyname>
        </properties>
    </profile>
</profiles>
<activeProfiles>
    <activeProfile>reqhelme-signing</activeProfile>
</activeProfiles>
```

Without `gpg.keyname`, gpg uses its default secret key.

The passphrase is entered in the gpg-agent pinentry window when Maven signs. It is never put in
Maven settings, environment variables, run configurations or command lines; the POM enables the GPG
plugin's `bestPractices` mode, which refuses passphrases from Maven settings. Check that the agent and
pinentry work before the first release:

```powershell
"signing test" | gpg --clearsign --local-user ED9BD9B1E902160EC9D79C032270C40742527F6F
```

### 4. Publish the public key

Maven Central checks signatures against public key servers.

```powershell
gpg --keyserver keyserver.ubuntu.com --send-keys ED9BD9B1E902160EC9D79C032270C40742527F6F
```

Verify that the key can be retrieved (a local secret key proves nothing):

```powershell
gpg --keyserver keyserver.ubuntu.com --recv-keys ED9BD9B1E902160EC9D79C032270C40742527F6F
```

or open
<https://keyserver.ubuntu.com/pks/lookup?search=0xED9BD9B1E902160EC9D79C032270C40742527F6F&op=index>.
Uploading to `keys.openpgp.org` as well is optional (that server asks you to confirm the email).

### 5. IntelliJ IDEA

1. **Project SDK**: *File → Project Structure → Project → SDK* = a JDK 21 or newer (25 recommended). *Language level* = 21.
2. **Maven**: *Settings → Build, Execution, Deployment → Build Tools → Maven*:
   - *Maven home path* = **Use Maven wrapper**.
   - *User settings file* = `%USERPROFILE%\.m2\settings.xml` (the default; override only if yours
     lives elsewhere).
3. **Importer JDK**: *Maven → Importing → JDK for importer* = Project JDK (25).
4. **Runner JRE**: *Maven → Runner → JRE* = Use Project JDK (25). The project SDK and the runner JRE
   are separate settings; check both. If the runner uses an older JDK, the build stops at the
   enforcer with *ReqHelme requires JDK 21 or newer to build.*
5. **Environment variables**: if you use `CENTRAL_USERNAME`/`CENTRAL_PASSWORD`, IntelliJ only sees
   them after a full restart. *Maven → Runner → Environment variables* must stay empty of secrets.
6. **GPG**: IntelliJ only sees a newly installed `gpg` on `PATH` after a restart. The pinentry
   window can open behind the IDE; check the taskbar if a release seems to hang at signing.
7. **Run configurations**: shared in `.run/` and listed in the run configuration drop-down:

| Configuration | Maven goals | Profile |
|---|---|---|
| ReqHelme \| Build & Test | `clean verify` | none |
| ReqHelme \| Install Locally | `clean install` | none |
| ReqHelme \| Validate Release | `clean deploy` | `release-dry-run` |
| ReqHelme \| Deploy Release | `clean deploy` | `release` |
| ReqHelme \| Deploy Snapshot | `clean deploy` | `snapshot` |

They run from the project root with the project's Maven settings (wrapper, runner JRE, user
settings), and contain no paths, credentials or passphrases.

## Development workflow

### Versions

Semantic Versioning, one version for all modules. Development versions end in `-SNAPSHOT`
(currently `0.1.0-SNAPSHOT`). Pre-releases use `-alpha.N`, `-beta.N`, `-rc.N`:
`0.1.0-alpha.1`, `1.0.0-rc.1`, `1.0.0`, `1.0.1`. Before 1.0.0 the API may change between minor
versions. Publishing a pre-1.0 or pre-release version needs the owner's explicit approval.

Change the version of the whole reactor (parent, every module and the BOM) in one step:

```powershell
.\mvnw.cmd versions:set -DnewVersion=1.0.0
```

The plugin is configured to process all modules and keep no backup POMs. If you keep the local
`reqhelme-benchmarks` module, add `-Pbenchmarks` so its parent reference moves too. Check the result:

```powershell
.\mvnw.cmd help:evaluate -Dexpression=project.version -q -DforceStdout
git grep -n "SNAPSHOT" -- "pom.xml" "*/pom.xml"
```

The second command must print nothing for a release version. Module dependencies use
`${project.version}`, so published POMs resolve to the same version without flattening (no
CI-friendly `${revision}` placeholders are used).

### Branches

| Branch | Purpose |
|---|---|
| `master` | Stable, released code. Every stable release is a commit on `master`. |
| `develop` | Active development (optional while the project has a single maintainer; until then work lands on `master` through short-lived branches). |
| `release/<version>` | Stabilising one release, e.g. `release/1.0.0` (its alpha/beta/rc too). |
| `feature/<description>` | New functionality, e.g. `feature/token-refresh`. |
| `fix/<description>` | Ordinary bug fixes. |
| `hotfix/<version>` | Urgent fix of a released version, e.g. `hotfix/1.0.1`. |
| `refactor/`, `perf/`, `docs/`, `test/`, `chore/` + `<description>` | Internal, performance, documentation, test and maintenance work. |
| `support/<line>` | Maintenance of an older line, e.g. `support/1.x`. |

Descriptions are lowercase kebab-case. Release and hotfix branches are deleted after they are
merged (with the owner's approval); tags keep the history.

### Tags

Annotated tags with a `v` prefix that match the Maven version exactly: `v0.1.0-alpha.1`,
`v1.0.0-rc.1`, `v1.0.0`. A tag is pushed only after the release is verified on Maven Central. A
published tag is never moved or reused.

### Commits

[Conventional Commits](https://www.conventionalcommits.org/) with a DCO sign-off
(see [CONTRIBUTING.md](../CONTRIBUTING.md)):

```powershell
git commit -s -m "fix(core): preserve parent deadlines"
git commit -s -m "chore(release): prepare version 1.0.0"
```

## Release preparation

Example for `1.0.0`; replace the version throughout.

1. Start from up-to-date source and a clean tree:

   ```powershell
   git switch master
   git pull
   git status
   git switch -c release/1.0.0
   ```

2. Set the version and check it (see [Versions](#versions)):

   ```powershell
   .\mvnw.cmd versions:set -DnewVersion=1.0.0
   git grep -n "SNAPSHOT" -- "pom.xml" "*/pom.xml"
   ```

3. Changelog: in `CHANGELOG.md` rename `## [Unreleased]` to `## [1.0.0] - YYYY-MM-DD` and start a new
   empty `## [Unreleased]` above it. Check the release notes describe the real scope and known
   limitations.

4. Check that the version is not already on Central (versions are immutable):
   <https://repo1.maven.org/maven2/io/github/reqhelme/reqhelme-client/> must not list it.

5. Commit and note the exact commit:

   ```powershell
   git commit -s -am "chore(release): prepare version 1.0.0"
   git rev-parse HEAD
   git status
   ```

   `git status` must report a clean working tree.

6. Run **ReqHelme | Validate Release** (`clean deploy -Prelease-dry-run`). Enter the GPG passphrase
   when pinentry asks. This compiles, runs all tests, builds sources, Javadoc and SBOMs, signs, and
   writes the bundle without uploading. The log ends with the bundle path, normally
   `target\central-publishing\central-bundle.zip` under the root project.

7. Inspect the bundle:

   ```powershell
   $bundle = 'target\central-publishing\central-bundle.zip'
   Remove-Item target\bundle-check -Recurse -Force -ErrorAction SilentlyContinue
   Expand-Archive $bundle -DestinationPath target\bundle-check
   Get-ChildItem target\bundle-check\io\github\reqhelme -Directory | Select-Object Name
   ```

   Expect exactly the 13 artifacts in [What gets published](#what-gets-published), each holding
   files for one version only, and nothing for `reqhelme-benchmarks` or examples.

8. Verify every signature:

   ```powershell
   Get-ChildItem target\bundle-check -Recurse -Filter *.asc | ForEach-Object {
       gpg --verify $_.FullName ($_.FullName -replace '\.asc$', '')
   }
   ```

   Each must report *Good signature* from the release key.

9. Check that nothing confidential got packaged:

   ```powershell
   Get-ChildItem target\bundle-check -Recurse -Filter *.jar | ForEach-Object {
       tar -tf $_.FullName | Select-String -Pattern 'settings.*\.xml|\.env$|\.p12$|\.pfx$|\.key$|\.gpg$|\.jks$|credentials'
   }
   ```

   No output expected. Spot-check one POM from the bundle for name, description, URL, license,
   developer and SCM, and that it contains no `${...}` placeholders other than `${project.version}`.

To rehearse the dry run without preparing a release, set a throwaway pre-release version, run
**ReqHelme | Validate Release**, then put the development version back without committing:

```powershell
.\mvnw.cmd versions:set -DnewVersion=0.1.0-alpha.0
# run ReqHelme | Validate Release and inspect the bundle as above
.\mvnw.cmd versions:set -DnewVersion=0.1.0-SNAPSHOT
git status
```

A successful dry run checks the build and the bundle locally. Sonatype runs its own validation
after upload, which can still reject a deployment (for example a public key it cannot find).

## Deployment

1. Run **ReqHelme | Deploy Release** (`clean deploy -Prelease`) from the same commit. Enter the GPG
   passphrase in pinentry.
2. The build uploads the bundle and waits (up to 30 minutes) until the Portal has validated it. The
   build fails if validation fails.
3. Open <https://central.sonatype.com/publishing/deployments>. The deployment *ReqHelme 1.0.0*
   shows **VALIDATED**. Review the component list.
4. Press **Publish** to release it, or **Drop** to discard it. Publishing cannot be undone. The
   state moves to **PUBLISHING** and then **PUBLISHED**.
5. Merge and tag (local first; push after the next section checks out):

   ```powershell
   git switch master
   git merge --no-ff release/1.0.0
   git tag -a v1.0.0 -m "ReqHelme 1.0.0" <release commit from step 5 of preparation>
   ```

## After publication

### Check Maven Central

It can take from a few minutes up to a few hours after **PUBLISHED** before files appear.

- Files: <https://repo1.maven.org/maven2/io/github/reqhelme/> (`reqhelme-parent`, `reqhelme-bom` and
  each module: jar, sources, javadoc, POM and `.asc` files).
- Search: <https://central.sonatype.com/namespace/io.github.reqhelme>.

Resolve from Central only, with an empty local repository, so nothing installed locally hides a
missing artifact:

```powershell
$repo = Join-Path $env:TEMP 'reqhelme-central-check'
.\mvnw.cmd dependency:get "-Dmaven.repo.local=$repo" -Dartifact=io.github.reqhelme:reqhelme-spring-boot-starter:1.0.0
.\mvnw.cmd dependency:get "-Dmaven.repo.local=$repo" -Dartifact=io.github.reqhelme:reqhelme-bom:1.0.0:pom
```

Then build a small consumer project outside this repository (a plain Java app with
`reqhelme-client`, a Spring Boot 4 app with `reqhelme-spring-boot-starter`, one importing
`reqhelme-bom`, and a Gradle build with
`implementation 'io.github.reqhelme:reqhelme-spring-boot-starter:1.0.0'`) using the same empty
repository, and send a few real requests to a local test server. Consumers must not need any
extra repository, credentials, profiles or access to this Git repository.

### Push and continue

Once the artifacts resolve:

```powershell
git push origin master
git push origin v1.0.0
```

Then, by hand (the project has no CI/CD):

- **GitHub release page:** on GitHub, *Releases -> Draft a new release*, choose the tag, title
  `ReqHelme 1.0.0`, and paste the version's `CHANGELOG.md` section as the notes.
- **Documentation site** (https://reqhelme.github.io/reqhelme/): publish the `docs/` folder with
  MkDocs from your machine. This builds the site and pushes it to the `gh-pages` branch, which
  GitHub Pages serves (Settings -> Pages -> Deploy from a branch: `gh-pages`, once):

  ```powershell
  pip install mkdocs-material==9.5.44
  mkdocs gh-deploy --force
  ```

Then start the next development version on the development branch:

```powershell
.\mvnw.cmd versions:set -DnewVersion=1.1.0-SNAPSHOT
git commit -s -am "chore(release): start 1.1.0 development"
```

Delete `release/1.0.0` once merged, with the owner's approval.

## Publishing limits

Sonatype counts every uploaded file (signatures and checksums included), the release size and the
number of releases per organization and month. Above the limits (set where the top 10% of publishers
begin; see *Usage* in the Central Portal for the current values and your usage) a 30-day grace
period starts, after which releases that would stay over the limit are refused. Published artifacts
are never removed.

A ReqHelme release is about 230 files (13 artifacts; per file the file itself, its signature and two
checksums). To stay within the limits:

- run the dry run until it passes, then upload once; avoid repeated uploads of the same version;
- collect fixes into fewer patch releases;
- publish patches for an older line (`support/1.0.x`) only when users need them, for example for
  security or data-loss bugs;
- if the project needs more, ask central-support@sonatype.com for an adjusted limit.

## Hotfixes

1. `git switch -c hotfix/1.0.1 v1.0.0`
2. Fix, test, set version `1.0.1`, update the changelog, commit.
3. Validate, deploy and publish as above.
4. Merge into `master` (or the `support/` branch), tag `v1.0.1`, merge the fix into the development
   branch.

A published version is never replaced: a bad `1.0.0` is fixed by `1.0.1`.

## Snapshots

Optional; needs the owner's approval each time. The namespace must have SNAPSHOTs enabled in the
Portal. With a `-SNAPSHOT` version, run **ReqHelme | Deploy Snapshot** (`clean deploy -Psnapshot`).
Snapshots are not signed and are removed by Sonatype after about 90 days.

Consumers who want them add:

```xml
<repository>
    <id>central-portal-snapshots</id>
    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
    <releases><enabled>false</enabled></releases>
    <snapshots><enabled>true</enabled></snapshots>
</repository>
```

## Signing key maintenance

- **Expiry** (2028-12-05): extend before it passes, then send the key again:

  ```powershell
  gpg --quick-set-expire ED9BD9B1E902160EC9D79C032270C40742527F6F 2y
  gpg --keyserver keyserver.ubuntu.com --send-keys ED9BD9B1E902160EC9D79C032270C40742527F6F
  ```

- **Rotation**: create a new signing key, publish it to the key server, change `gpg.keyname` in your
  `settings.xml`, and update the fingerprint in this file and in `SECURITY.md`. Earlier releases stay
  verifiable with the old public key.
- **Compromise**: import the revocation certificate that gpg created with the key
  (`%APPDATA%\gnupg\openpgp-revocs.d\`), send the revoked key to the key server, rotate, and announce
  it in `SECURITY.md`. Do this only as an owner decision.
- Keep the private key and the revocation certificate backed up offline. Never commit, upload or
  paste them.

## Troubleshooting

| Problem | What to check |
|---|---|
| `gpg` not found / *Cannot run program "gpg"* | Gpg4win installed, new terminal shows `gpg --version`, IntelliJ restarted. |
| Wrong key used | `gpg.keyname` in the active `settings.xml` profile; `gpg --list-secret-keys --keyid-format long`. |
| Signing hangs | Pinentry window hidden behind the IDE; or restart the agent: `gpg-connect-agent reloadagent /bye`. |
| *No pinentry* / *Inappropriate ioctl* | Use the Gpg4win gpg (not the one bundled with Git for Windows) first on `PATH`: `(Get-Command gpg).Source`. |
| Key expired | `gpg --list-keys ED9BD9B1E902160EC9D79C032270C40742527F6F`; extend (see above) and resend. |
| Portal: *Invalid signature* / public key not found | Key sent to `keyserver.ubuntu.com` and retrievable (`--recv-keys`); wait a few minutes after sending. |
| 401/403 on upload | Token revoked or mistyped; server id must be `central`; variables visible to the IDE (restart). |
| Credentials not picked up | IntelliJ uses the expected user settings file (*Maven → User settings file*). |
| Namespace not allowed | `io.github.reqhelme` shows **Verified** in the Portal, and the token belongs to that account. |
| *ReqHelme requires JDK 21 or newer* | Maven runner JRE in IntelliJ, or `JAVA_HOME` for the terminal. |
| Maven version rejected | Run through the wrapper (`.\mvnw.cmd`, or IntelliJ *Use Maven wrapper*). |
| *A release cannot have a SNAPSHOT version* | Set the release version first; snapshots use `-Psnapshot`. |
| Missing sources or Javadoc jar | A publishing profile was active? Javadoc errors are printed by the javadoc plugin; fix the comments, do not disable doclint. |
| Portal: invalid POM metadata | Name, description, URL, license, developer and SCM in the reported POM. |
| Portal: missing parent POM or BOM | Both must be in the bundle; the full reactor must be built (no `-pl`). |
| Unresolved module dependency | A module depends on something outside the bundle; every ReqHelme dependency must be one of the 13 artifacts. |
| *Component already exists* | That version is already published. Use a new version; never re-release. |
| Validation failed after upload | Read the errors on the deployment page, **Drop** the deployment, fix, and deploy again with the same version (it was never published). |
| Build timed out waiting | The upload happened. Check the deployment page; publish or drop there instead of deploying again. |
| Deployed but not on Central yet | Propagation can take hours after **PUBLISHED**. Check repo1 directly before searching. |

When a release fails, establish where it stopped before retrying: build failure (nothing uploaded),
upload or validation failure (deployment visible in the Portal, not published), or after publication
(version taken, release a new version). Avoid repeated uploads of the same bundle.
