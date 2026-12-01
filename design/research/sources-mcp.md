# sources-mcp against this server's source tools

sources-mcp (`C:\Users\rnett\Projects\Personal\sources-mcp`, a separate repository) is being built to take over reading, indexing and searching sources from this server's `read_dependency_sources` and `search_dependency_sources`. What it covered on 2026-11-30, read from its design pages and code (paths below are in that repository unless they name this one); its design never mentions gradle-mcp.

| What these tools do | sources-mcp |
|---|---|
| Scope by project, configuration or source set | Partly: an ORT scope name, matched in every module (`design/source-views/README.md:18`, `stories.md:13`) |
| Plugins (`:buildscript`) | As `build:gradlePlugins`; plugins from private repositories fail (`design/dependency-analysis/README.md:9-11`) |
| Gradle's own source | No |
| JDK sources | No |
| Kotlin Multiplatform common code once | Yes, by file content (`design/normalization/kmp-dedup/README.md:8`) |
| Declaration, full-text and glob search | No; search is deferred (`docs/index.md:13-15`, `design/README.md:47`) |
| Package listing | No |
| Cache shared across server processes | Yes, by design (`design/cas/README.md:9`) |

Built: four tools (`read_dependency_sources`, `check_dependencies`, `sync_dependencies`, `show_active_config`, `docs/architecture.md:43`) and the sources half of its content-addressed cache; the index half is deferred (`docs/architecture.md:31`).

Findings in its dependency fetching (ORT 99.3.0, `gradle/libs.versions.toml:23`):

- Its design says each source comes from "a sources artifact where one exists, otherwise its VCS repository" (`design/cas/README.md:7`), but it builds ORT's downloader with defaults (`src/main/kotlin/dev/rnett/sources/mcp/DependencySourcesDownloader.kt:36`), and ORT's default tries VCS first (ORT `DownloaderConfiguration.kt:47`). Its ORT config can't change that: only the analyzer section is read (`config/OrtConfigLoader.kt:221`).
- A source is labelled as from VCS whenever the package has a VCS URL and revision (`DependencySourcesDownloader.kt:76-81`), even when the artifact was used; the provenance ORT returns is discarded (`:114`).
- Private repositories: ORT's Gradle inspector carries `// TODO: How to handle authentication for private repositories here, or rely on Gradle for the download?` (ORT `plugins/package-managers/gradle-inspector/src/main/kotlin/GradleDependencyHandler.kt:358`), and its README says checksum retrieval needs a `.netrc` for private repositories. sources-mcp's design doesn't address authentication. This server resolves through the project's own Gradle build, which uses the project's credentials.
- The same ORT file has `// TODO: Support more than just "jvm" targets for KMP projects.` (`:144`) on the binary-artifact path; sources-mcp's dedup covers non-JVM suffixes by name.
