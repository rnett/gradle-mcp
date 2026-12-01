# Build Environment

Use this to work out why a build behaves differently between runs, machines or users. Reading and passing values for one run is operating; writing a property, init script, toolchain or proxy setting into the build or the user home is a change for `authoring-gradle-builds`.

## Where a value comes from

There is no "nearest file wins" rule. Classify the value first, then look up its precedence:

| Kind | Precedence, highest first |
| :--- | :--- |
| Gradle configuration in general | command-line options, then system properties, then Gradle properties, then environment variables |
| Project properties | `-P`, then `-Dorg.gradle.project.<name>`, then `gradle.properties`, then `ORG_GRADLE_PROJECT_<name>` |
| `gradle.properties` files | `GRADLE_USER_HOME/gradle.properties`, then the project root's, then `<GRADLE_HOME>/gradle.properties` |

The user home's `gradle.properties` beats the project's, so a value set there can make one machine's build differ from everyone else's. Wrapper properties only control how the wrapper fetches and starts Gradle; they are not another property source.

Project properties (`-Penv=ci`) are inputs that build logic reads; system properties (`-Dhttp.proxyHost=...`, `systemProp.*` in `gradle.properties`) are for Gradle, the JVM, or code that reads them explicitly. Check effective values with `:<project>:properties`, or `--property <name>` for one. When comparing runs, record the wrapper version, `GRADLE_USER_HOME`, the property names involved and any explicit `-P` or `-D` flags, without their values when those may be secret.

When a project needs a property to build, it belongs in the checkout's `gradle.properties` or the CI invocation, where everyone gets it; moving it into your user home makes the build pass for you alone. Credentials go in neither tracked files nor diagnostic output.

File-system watching keeps working when the project cache directory is moved with `--project-cache-dir` or `org.gradle.projectcachedir`.

## Environment variables

Record variable names and safe metadata, never values that can hold credentials or tokens.

| Variable | Controls |
| :--- | :--- |
| `GRADLE_USER_HOME` | The user home: caches, daemons, wrapper distributions, init scripts, properties, build cache, downloaded JDKs. Changing it changes everything a cache or daemon comparison depends on. |
| `JAVA_HOME` | The daemon's Java when no daemon JVM settings are in force, in the project or the user home (see [Which JVM a setting controls](#which-jvm-a-setting-controls)), and the Java a command-line `gradlew` client starts on. Not the project's toolchain. |
| `JAVA_OPTS` | JVM options for the client JVM, not the daemon. |
| `GRADLE_OPTS` | JVM options for Gradle's process startup. Not a substitute for `org.gradle.jvmargs`, and it doesn't reach forked workers. |
| `ORG_GRADLE_PROJECT_<name>` | Project property `<name>`; often a CI secret, so don't print it. |
| `NO_COLOR` | Turns off coloured output. Not a logging control. |

A diagnostic snapshot should hold variable names, the `JAVA_HOME` path, the wrapper version, `GRADLE_USER_HOME` and non-secret flags, with proxy credentials, tokens, passwords, cookies and signing material redacted. Builds run through the `gradle` tool inherit the server's environment by default; when a JDK or other variable the shell has is missing, `invocationArguments: { envSource: "SHELL" }` reads a fresh shell's environment instead.

## Which JVM a setting controls

| JVM | Controlled by | Not controlled by |
| :--- | :--- | :--- |
| Gradle client | `JAVA_HOME`, `JAVA_OPTS`, `GRADLE_OPTS`, for a command-line `gradlew`; through these tools the client is the Tooling API inside the server | `org.gradle.jvmargs` |
| Gradle daemon, which must run on Gradle's supported Java range | Its Java, first source present wins: the `gradle` tool's `invocationArguments.javaHome`, then the daemon JVM criteria file `gradle/gradle-daemon-jvm.properties`, then `org.gradle.java.home` (the user home's `gradle.properties` over the project's), then `JAVA_HOME`, then, when `JAVA_HOME` is unset or not a directory, the Tooling API's default, the Java the MCP server runs on. Its heap and flags: `org.gradle.jvmargs` | Test workers and applications |
| Compiler and toolchain | The project's toolchain configuration | Whether the daemon can start |
| Test workers, applications | The `Test` or `JavaExec` task's own settings | The daemon's heap |

Compare these one by one, change only the owner of the failing process, and keep the daemon's Java version, daemon heap, compile toolchain, test-worker memory and application runtime as separate hypotheses. Toolchain provisioning also fails for reasons outside the build (the provisioning repository, vendor and platform availability, network, credentials), so check those and the resolved JDK before suspecting build logic. When the daemon's Java is wrong, change the source that is in force, the first one present in that order: with a criteria file or `org.gradle.java.home` set, changing `JAVA_HOME` changes nothing, and with a criteria file, edit the criteria file rather than `org.gradle.java.home`.

## Proxies

The standard JVM proxy properties, as `systemProp.` entries, configure Gradle's network access:

```text
systemProp.http.proxyHost=proxy.example
systemProp.http.proxyPort=8080
systemProp.https.proxyHost=proxy.example
systemProp.https.proxyPort=8080
systemProp.http.nonProxyHosts=localhost|127.*|[::1]
```

Wrapper download, plugin resolution and dependency resolution are separate network paths; a proxy working for one doesn't show it works for the others, so test the affected path with a narrow operation. Proxy passwords and tokens come from the environment or a secret store, never from a tracked `gradle.properties`, a command example, a scan or diagnostic output.

## Init scripts and other hidden inputs

When a build behaves differently from what the checkout says, look in `GRADLE_USER_HOME/init.d` and at any `--init-script` the invocation passes. Init scripts and user-home configuration can add repositories, tasks, listeners and properties that appear in no project file. Record which exist and their paths; changing them is a change for `authoring-gradle-builds`.

## Gradle docs

- Configuration priorities, properties, environment variables, init scripts: `gradle_docs(path="userguide/build_environment.md")`
- Client and daemon JVMs: `gradle_docs(path="userguide/gradle_daemon.md")`
- Build JVM settings: `gradle_docs(path="userguide/config_gradle.md")`
- Proxies: `gradle_docs(path="userguide/networking.md")`
