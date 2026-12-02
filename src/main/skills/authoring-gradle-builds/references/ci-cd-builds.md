# CI builds

CI is another environment running the same build, not a second build definition: it runs the checked-in wrapper against the same declared inputs. Before writing CI configuration, read the workflows the repository already has; they show the task paths, JDKs and flags the project relies on.

## Gotchas

- Run `gradlew`/`gradlew.bat`, never a `gradle` from the runner image, which picks its own version. Keep the wrapper properties and JAR under version control.
- Give each job its own `GRADLE_USER_HOME` and carry it between runs only through the CI provider's cache. Parallel jobs sharing one writable Gradle user home corrupt each other's caches. Caching `build/` is no substitute: it is one checkout's output, not the dependency or build cache.
- Enable the build cache and the configuration cache in `gradle.properties` (`org.gradle.caching=true`, `org.gradle.configuration-cache=true`) when the build should always use them, or with `--build-cache` and `--configuration-cache` in the CI command when only CI should. They are separate: the build cache reuses task outputs, the configuration cache reuses the configured task graph. Enable the configuration cache only after the exact CI task set runs with it, since one incompatible plugin or task stops reuse.
- Let only trusted builds (the main branch, not pull requests from forks) write to a remote build cache, or an untrusted change can plant outputs other builds reuse.
- A cache hit isn't proof a task ran, and it can't fix a task with undeclared inputs, absolute paths, timestamps or network reads in its outputs; declare the inputs rather than disabling caching.
- CI conditionals (`CI`, branch names, feature flags) must be read through `providers.environmentVariable(...)`, `providers.gradleProperty(...)` or a `ValueSource` and wired into task properties. `System.getenv` during configuration is an undeclared input, so the configuration cache can reuse a stale configuration when it changes. See [Advanced configuration](advanced-configuration.md).
- `--no-daemon` still starts a daemon for the single build; it saves nothing on a runner that runs several Gradle commands. Don't set `org.gradle.daemon=false` in the repository just because one CI provider is ephemeral.
- Set `--max-workers` from the runner's real capacity when it differs from the host's CPU count.
- Use `--refresh-dependencies` only to diagnose stale dependencies, never on every build.
- Don't add `--scan` to the shared CI command; scan publication is a policy decision ([Build scans](build-scans.md)).

## More info

- Wrapper: `gradle_docs(path="userguide/gradle_wrapper.md")`
- Build cache: `gradle_docs(path="userguide/build_cache.md")`
- Configuration cache requirements: `gradle_docs(path="userguide/configuration_cache_requirements.md")`
- `gradle.properties` and the build environment: `gradle_docs(path="userguide/build_environment.md")`
- Rationale: Use the build cache: `gradle_docs(path="userguide/best_practices_performance.md#use_build_cache", version="current")`; Use the configuration cache: `gradle_docs(path="userguide/best_practices_performance.md#use_configuration_cache", version="current")`; Set build flags in `gradle.properties`: `gradle_docs(path="userguide/best_practices_general.md#use_the_gradle_properties_file", version="current")`
