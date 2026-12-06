# sources-mcp against this server's source tools

sources-mcp (`C:\Users\rnett\Projects\Personal\sources-mcp`, a separate repository) is being built to take over reading, indexing and searching sources from this server's `read_dependency_sources` and `search_dependency_sources`. First read 2026-11-30; re-read 2026-12-05 at its commit `2e9130f`, from its design pages and code (paths below are in that repository unless they name this one). Ten of its design files had uncommitted changes then, noted where they matter.

## How it plans the takeover

Since `0115db1` (2026-12-05) its design names the takeover as a direction: "An agent should learn here everything those tools let it learn, with its own tools on the tree: the JDK's source in a JVM project's tree, Gradle's own source, sources from private repositories, and a first call that finishes within the client's limits" (`design/README.md:63`). Search and reading mostly don't move over as tools: "built-in search covers text and file paths, and the agent's own read covers files", with finding declarations as the exception (`:63`). Its principles say the same: "searching is the agent's job wherever the agent's own tools can do it" (`:29`, `:34`).

Its roadmap (`design/roadmap.md`) holds, in order: a tree the agent's own tools can search (plain hard-linked files instead of directory links, which built-in search skips; `:5-9`), the JDK's and Gradle's own source (`:11-15`), each language's standard library, an ORT config fix, a first call that works with any agent (`:29-33`), sources from private repositories (`:35-39`), tool provisioning, build-tool dependencies from ORT, and finding declarations last, "so those tools can retire after it" (`:53-57`). It also keeps a record of how agents used this server's tools (`design/research/gradle-mcp-source-tools.md`), from which the usage figures in [dependency sources](../dependency-sources/README.md) are taken.

## What it covers

| What these tools do | sources-mcp on 2026-12-05 |
|---|---|
| Scope by project, configuration or source set | Partly: an ORT scope name, matched in every module (`design/source-views/README.md:18`, `stories.md:13`). No design text for one module or source set |
| Plugins (`:buildscript`) | As `build:gradlePlugins` (`ScopeFilterService.kt:30`); a `buildscript:` alias is planned once an ORT PR lands (`design/dependency-analysis/README.md:38`, `design/roadmap.md:47-51`) |
| Gradle's own source | No; on the roadmap, with where it comes from still open (`design/roadmap.md:13-15`) |
| JDK sources | No; on the roadmap, from the project's toolchain (`design/roadmap.md:11-15`) |
| Kotlin Multiplatform common code once | Yes, by file content (`design/normalization/kmp-dedup/README.md:8`) |
| Declaration search | No; last on the roadmap, needing discovery and a design (`design/roadmap.md:53-57`) |
| Full-text and glob search | Left to the agent's own search on the tree (`design/README.md:63`), which finds nothing in today's tree of directory links until the first roadmap item lands (`design/roadmap.md:7`). `docs/index.md:13,15` still say search is deferred |
| Package listing | No, and no design text |
| Cache shared across server processes | Yes, by design (`design/cas/README.md:9`), with per-key locks (`src/main/kotlin/dev/rnett/sources/mcp/DependencySourcesDownloader.kt:97,126`) |
| Private repositories | No. The requirement is now stated, "using whatever the project's build tools already have configured, with nothing set up for the server itself" (`design/README.md:64`), with the route per ecosystem open (`design/roadmap.md:35-39`). Downloads today carry no credentials (`design/research/private-repositories.md:10`). This server resolves through the project's own Gradle build, which uses the project's credentials |

Built: four tools (`read_dependency_sources`, `check_dependencies`, `sync_dependencies`, `show_active_config`, `docs/architecture.md:43`) and the sources half of its content-addressed cache; the index half is deferred (`docs/architecture.md:31`).

## Its dependency fetching

ORT 99.3.0 (`gradle/libs.versions.toml:23`). Two findings of 2026-11-30 are fixed by `5b8db8c` (2026-12-05): the downloader now tries the sources artifact before the VCS repository (`DependencySourcesDownloader.kt:61-63`), as its design says (`design/cas/README.md:7`), and a source's provenance is ORT's own, with the VCS-URL rule only as a fallback when ORT returns none (`:141-145`, `:211-214`). Still true: only the analyzer section of its ORT config is read, so the downloader can't be configured from it (`config/OrtConfigLoader.kt:228`, `:239`). ORT's own claims (its Gradle inspector's TODO on authentication, `GradleDependencyHandler.kt:358`, and its TODO on non-JVM Kotlin Multiplatform targets, `:144`) were read on 2026-11-30 and not re-read.
