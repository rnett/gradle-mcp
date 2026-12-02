# Upgrading and release notes

For a wrapper upgrade, a deprecation fix or a migration off a removed API. Read the current version from `gradle/wrapper/gradle-wrapper.properties` first; what is deprecated, and when it is removed, depends on it.

| Page | `gradle_docs` call | Covers |
|---|---|---|
| Upgrading within 9.x | `gradle_docs(path="userguide/upgrading_version_9.md")` | Deprecations and behaviour changes per 9.x minor, newest first |
| Upgrading within 8.x | `gradle_docs(path="userguide/upgrading_version_8.md")` | The same for 8.x |
| Upgrading to 9.0 | `gradle_docs(path="userguide/upgrading_major_version_9.md")` | Breaking changes from 8.x to 9.0 |
| Release notes | `gradle_docs(path="release-notes.md")` | New features and known issues |

The upgrading pages are long; search them instead of reading them whole: `gradle_docs(query="tag:upgrading <api or behaviour>")`, or `gradle_docs(query="tag:release-notes <term>")`.

## Gotchas

- The 9.x guide is grouped under "Upgrading from 9.N and earlier" headings: a change listed there arrives in the next minor, 9.(N+1).
- Upgrade the wrapper with the `wrapper` task (`--gradle-version`), not by editing the properties file by hand, so the wrapper scripts and JAR move with it. Run it twice, since the second run uses the new version to regenerate its own files.
  Every upgrade also pins the distribution's checksum, `distributionSha256Sum` (rationale: `gradle_docs(path="userguide/best_practices_security.md#validate_gradle_checksum", version="current")`). The `wrapper` task never fetches one, so pass `--gradle-distribution-sha256-sum=<sum>` with `--gradle-version` on both runs. Once a project pins a sum, a run that changes the version without a new sum fails (since Gradle 8.0); a run that keeps the version keeps the sum. The sum must be for the zip in `distributionUrl`: `-bin` and `-all` differ, and from 9.9 an existing `-all` URL is kept on upgrade. Take it from `https://services.gradle.org/distributions/gradle-<version>-<bin|all>.zip.sha256` (it redirects to a bare hex line) or `https://gradle.org/release-checksums/`, never from a file you downloaded, which proves nothing. A label like `latest` has no sum, so resolve it to a version first; a custom distribution's sum comes from its provider.
- Each Gradle release embeds a Kotlin and a Groovy version, and Gradle 9.0 moved build scripts to Kotlin language version 2.2. Build logic and plugins compiled against the old version can break even when nothing in the build files changed.
- Kotlin Gradle Plugin and Android Gradle Plugin support depends on the Gradle version. Check their own compatibility pages for the target version rather than assuming.
- Run `help --warning-mode all` (or the affected tasks) on the current version before upgrading, fix what it reports, then upgrade. A deprecation that will be removed in the next major fails the build once you get there.
- For the 8 to 9 move, check toolchain enforcement and test tasks. On 9.0 the `test` task fails when it has test sources and no filter but discovers no tests, and a custom `Test` task registered without its own `testClassesDirs` and `classpath` no longer borrows the `test` suite's, so it runs no tests at all.
