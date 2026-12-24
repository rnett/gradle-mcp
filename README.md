[![Maven Central Version](https://img.shields.io/maven-central/v/dev.rnett.gradle-mcp/gradle-mcp?style=for-the-badge)](https://central.sonatype.com/artifact/dev.rnett.gradle-mcp/gradle-mcp)
[![Maven snapshots](https://img.shields.io/maven-metadata/v?metadataUrl=https%3A%2F%2Fcentral.sonatype.com%2Frepository%2Fmaven-snapshots%2Fdev%2Frnett%2Fgradle-mcp%2Fgradle-mcp%2Fmaven-metadata.xml&strategy=latestProperty&style=for-the-badge&label=SNAPSHOT&color=yellow)]()
[![Documentation](https://img.shields.io/badge/Documentation-2C3E50?style=for-the-badge&logo=googledocs&logoColor=D7DBDD)](https://gradle-mcp.rnett.dev/latest/)
[![GitHub License](https://img.shields.io/github/license/rnett/gradle-mcp?style=for-the-badge)](./LICENSE)
[![Revved up by Develocity](https://img.shields.io/badge/Revved%20up%20by-Develocity-06A0CE?logo=Gradle&labelColor=02303A&style=for-the-badge)](https://community.develocity.cloud/scans?search.rootProjectNames=gradle-mcp)

# Gradle MCP server

A Model Context Protocol (MCP) server for Gradle. It gives AI agents the tools they need to explore project structures, run tasks, audit dependencies, and interact with the JVM runtime.

##### Features

**Source downloading and indexing tools will be moving to a dedicated MCP/cli soon.**

* **Agent Skills**: Built-in workflows that guide AI agents through complex Gradle tasks.
* **Project Mapping**: Easily explore multi-project structures, modules, tasks, and properties.
* **Smart Task Execution**: Run builds in the background, monitor progress, and capture specific task outputs without the noise. Supports advanced environment control and shell environment sourcing.
* **Advanced Testing**: Run filtered test suites and get full access to logs and stack traces for every test case.
* **Dependency & Source Search**: Search and browse dependency, JDK standard library, and Gradle source code.
* **Interactive Kotlin REPL**: Test project utilities and explore APIs in a persistent REPL with access to all your classes.
* **Compose UI Previews**: Render UI components directly to images from the project runtime for visual auditing.
* **Gradle Documentation**: Instant access to searchable, indexed Gradle User Guides and DSL references.
* **Develocity Build Scans**: One-click publishing of Build Scans for deep troubleshooting.
* **Token Optimized**: Compact data formats designed to keep context usage low.

### Configuration

The `GRADLE_MCP_PROJECT_ROOT` environment variable can provide the default Gradle project root when a tool call omits `projectRoot`.

## Getting started

> [!IMPORTANT]
> JDK 21 or higher is required to run `gradle-mcp`.
> You can use JBang to install JDKs too: [docs](https://www.jbang.dev/documentation/jbang/latest/javaversions.html).

Use [jbang](https://www.jbang.dev/documentation/jbang/latest/installation.html):

```shell
# For releases
jbang run --quiet --fresh gradle-mcp@rnett

# For snapshots
jbang run --quiet --fresh gradle-mcp-snapshot@rnett
```

```json
{
  "mcpServers": {
    "gradle": {
      "command": "jbang",
      "args": [
        "run",
        "--quiet",
        "--fresh",
        "gradle-mcp@rnett"
      ]
    }
  }
}
```

Claude Code, pi and Antigravity take this entry, or the GAV form below, as it is:

- **Claude Code**: `.mcp.json` at the project root, or `claude mcp add gradle -- jbang run --quiet --fresh gradle-mcp@rnett`.
- **pi**: `~/.pi/agent/mcp.json`, or `.pi/mcp.json` in a project, which pi reads once you trust the project.
- **Antigravity**, the app and the `agy` CLI alike: `~/.gemini/config/mcp_config.json`, or `.agents/mcp_config.json` in a project. The app also edits it from Customizations, MCP Servers.

> [!TIP]
> Antigravity asks before every MCP call that no permission rule allows, in its default and Auto modes (Turbo allows them).
> To let the tools that only read run without asking, allow the six tools marked read-only, the same ones Codex runs without asking.
> They change nothing outside the server's caches, but `inspect_dependencies` and the first source call on a scope run Gradle, which configures the build.
> Builds and REPL snippets still ask.
> In the `agy` CLI, the rules go under `permissions.allow` in `~/.gemini/antigravity-cli/settings.json`, or use `/permissions`; in the app, under Settings, General, Global Permissions.
> `mcp(gradle/*)` allows every tool.
>
> ```json
> {
>   "permissions": {
>     "allow": [
>       "mcp(gradle/wait_build)",
>       "mcp(gradle/gradle_docs)",
>       "mcp(gradle/lookup_maven_versions)",
>       "mcp(gradle/inspect_dependencies)",
>       "mcp(gradle/read_dependency_sources)",
>       "mcp(gradle/search_dependency_sources)"
>     ]
>   }
> }
> ```

Alternatively, run the GAV directly:

```shell
jbang run --fresh dev.rnett.gradle-mcp:gradle-mcp:+
```

```json
{
  "mcpServers": {
    "gradle": {
      "command": "jbang",
      "args": [
        "run",
        "--fresh",
        "dev.rnett.gradle-mcp:gradle-mcp:+"
      ]
    }
  }
}
```

To stay on one release, put its version in place of `+`, from the [releases page](https://github.com/rnett/gradle-mcp/releases).
`--fresh` only makes jbang check for something newer, so a fixed version doesn't need it.
The same args go in the MCP config above.
The `gradle-mcp@rnett` alias always runs the newest release and can't be pinned.

```shell
jbang run dev.rnett.gradle-mcp:gradle-mcp:<version>
```

opencode doesn't read `mcpServers`: its entry goes in `opencode.json` (`~/.config/opencode/opencode.json` for every project, or the project's own), under `mcp.servers`:

```jsonc
{
  "mcp": {
    "servers": {
      "gradle": {
        "type": "local",
        "command": ["jbang", "run", "--quiet", "--fresh", "gradle-mcp@rnett"]
      }
    }
  }
}
```

The command and its arguments are one array, and a default project root goes in `environment`, not `env`.

For Codex, the same server goes in `~/.codex/config.toml`:

```toml
[mcp_servers.gradle]
command = "jbang"
args = ["run", "--quiet", "--fresh", "gradle-mcp@rnett"]
env_vars = ["JAVA_HOME", "GRADLE_USER_HOME"]
```

Codex passes a server only a few of its own environment variables, so add to `env_vars` any other variable your builds read, such as an Android SDK path, a proxy, or a credential a build script reads.
`env_vars` copies a variable from Codex's own environment; `env` sets a literal value and doesn't expand `${...}`, so a default project root goes in `env` as a path: `env = { GRADLE_MCP_PROJECT_ROOT = "/path/to/project" }`.

> [!TIP]
> If you experience errors related to CDS (Class Data Sharing), typically caused by native JVMTI agents from security software (e.g., SentinelOne), you can disable it by adding `--no-cds` to the `jbang` command.
> See the [documentation](https://gradle-mcp.rnett.dev/latest/) for more details.

## Agent Skills

Agent Skills are specialized guides that help AI agents navigate common Gradle workflows reliably.

Included skills:

- `using-gradle`: Inspect, run, and diagnose existing Gradle builds — project mapping, test diagnostics, dependency auditing, and source research.
- `authoring-gradle-builds`: Modify build definitions, wiring, and project structure — dependency declarations, module creation, toolchain configuration, and best practices.
- `advanced-gradle-dependencies`: Diagnose and resolve complex dependency issues involving variants, capabilities, verification, and repository governance.
- `interacting-with-project-runtime`: Execute and verify project logic in real-time using a persistent Kotlin REPL with full classpath access.
- `verifying-compose-ui`: Visually audit Compose UI components by rendering them to images from the project runtime.

Claude Code and opencode can load these skills from the server itself, with nothing to install; [Agent Skills](https://gradle-mcp.rnett.dev/latest/skills/) says when that works and which agents need copies.
To install copies, ask your agent to run `install_gradle_skills` with its skills directory. Installed copies don't update with the server, so run it again after the server updates; a tool result also says when the copies in an agent's usual skills directories are older than the server's.

Gradle publishes its own skills at [gradle/gradle-skills](https://github.com/gradle/gradle-skills); install them from there. Its `gradle-best-practices` skill audits a build against Gradle's best practices, which these skills leave to it. Its `gradle-wrapper-upgrade` skill acts only in a POSIX shell, while `authoring-gradle-builds` upgrades the wrapper through the `gradle` tool on any OS.

For instructions on how to use these skills, see the [Agent Skills](https://gradle-mcp.rnett.dev/latest/skills/) documentation.
