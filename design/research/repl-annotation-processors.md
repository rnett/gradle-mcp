# Annotation processors and REPL snippets

Whether kapt, KSP or Java annotation processors can run on code declared in a `kotlin_repl` snippet, and what each route would cost. Read from KSP at tag `2.3.15` (released 2026-12-03), Kotlin at tag `v2.5.0`, the docs pages named below, and probes run with KSP 2.3.15 on Temurin 17 on Windows, all on 2026-12-09.

## Neither tool runs inside the REPL

- **kapt** is an `-Xplugin` compiler plugin (`plugins/kapt/kapt-compiler/src/org/jetbrains/kotlin/kapt/KaptCompilerPluginRegistrar.kt`), but its work hangs on `FirAnalysisHandlerExtension`, which only the JVM command-line pipeline consults (`compiler/cli/cli-jvm/src/org/jetbrains/kotlin/cli/pipeline/jvm/JvmFrontendPipelinePhase.kt:100,551-563`). The REPL compiler builds its own session and never reaches it (`plugins/scripting/scripting-compiler/.../K2ReplCompiler.kt:319-430`), so kapt passed to the REPL loads and is never asked. Even in an ordinary compilation, kapt stops the pipeline once it has generated sources, so its output always needs a second compilation. The one request for kapt on scripts and the REPL, [KT-30465](https://youtrack.jetbrains.com/issue/KT-30465), has been open since 2019 with two votes.
- **Java annotation processors** reach Kotlin code only through kapt ([kapt docs](https://kotlinlang.org/docs/kapt.html)). KSP doesn't run them, and google/ksp declined a bridge as out of scope ([#3343](https://github.com/google/ksp/issues/3343), closed 2026-12-08).
- **KSP** is no longer a compiler plugin: KSP1 is gone (its jar 404s on Maven Central from 2.3.0), and KSP2 is a standalone tool on its own embedded Analysis API (Kotlin 2.4.20-dev at 2.3.15, `gradle/libs.versions.toml`), not the project's compiler ([KSP 2.3.0 release notes](https://github.com/google/ksp/releases/tag/2.3.0), `docs/ksp2.md`). It can be called from code or a command line on source files plus a classpath, outside Gradle (`docs/ksp2entrypoints.md`, [command-line docs](https://kotlinlang.org/docs/ksp-command-line.html)); it takes only files, never in-memory sources (`common-deps/.../KSPConfig.kt`), and it never compiles: the compiler compiles the sources together with what it generated ([KSP overview](https://kotlinlang.org/docs/ksp-overview.html)).

## Snippet declarations can't be fed to a processor

- KSP lists a `.kts` file but sees no declarations in it, and says nothing: a probe with `@Gen data class Bar` in `b.kts` exited 0 with zero annotated symbols. The Analysis API's file scope skips script and REPL-snippet declarations (`analysis/analysis-api-fir/.../scopes/KaFirFileScope.kt`, Kotlin `v2.5.0`).
- With `-experimental-psi-resolution=true` KSP does see the class, but reports it as top-level `Bar` with no parent, while in a snippet it is `_3$Bar`, nested in the snippet's class ([Kotlin's K2 REPL](kotlin-k2-repl.md)).
- Processors generate top-level classes named from the annotated class's binary name: Moshi looks up `<Name>JsonAdapter` by `Class.forName` and documents it as always top-level, and Dagger's `Dagger<Component>` is always top-level (Moshi `internal/Util.kt`, Dagger `ComponentNames`, both `master` on 2026-12-09). A nested snippet class therefore gets generated code under a name nothing looks for, or under one that doesn't resolve.

So the only working shape is a separate compilation of ordinary `.kt` files with the processors, whose classes then reach the session's classpath. The REPL can take new classpath entries between snippets (`K2ReplCompiler.kt:385-396`), broken from 2.3.0 to 2.3.1x and fixed in 2.3.20 (KT-82369). Code compiled that way is a library to the session, so a snippet can't also declare the same type.

## Cost of running KSP in a REPL worker

Measured on one source file and only the standard library as the classpath: about 1.5 s for the first run in a JVM, then under 100 ms for later runs in the same JVM. The embeddable jar is 81 MB. After a run, KSP leaves non-daemon threads that keep the JVM alive. Known issues with reusing it in one JVM: leaks on reused threads ([#2742](https://github.com/google/ksp/issues/2742)), `analyze` from another thread crashing ([#3007](https://github.com/google/ksp/issues/3007), open), concurrent runs ([#3286](https://github.com/google/ksp/issues/3286)). Not measured: a realistic project classpath.

## Precedent

No Kotlin REPL, notebook or scripting host runs annotation processors or KSP on snippet code. kotlin-jupyter removed KSP from its own build and has no cell-level request ([#459](https://github.com/Kotlin/kotlin-jupyter/issues/459)); JShell passes `-proc:none` to every compilation (`src/jdk.jshell/share/classes/jdk/jshell/TaskFactory.java`, JDK 21 and 25), with [JDK-8213600](https://bugs.openjdk.org/browse/JDK-8213600) unresolved since 2018. IntelliJ doesn't run either tool and only imports the generated source directories Gradle reports. Tools that run KSP from code do so on ordinary `.kt` files before a separate compilation (kotlin-compile-testing `0.16.0`, `ksp/.../Ksp2.kt:127`).

## Processors agents meet, and their fallbacks

KSP's officially supported list includes Room, Moshi, Dagger, Hilt, Micronaut, Glide, Ktorfit, Kotest and Epoxy; Koin's KSP processor is deprecated in favour of a compiler plugin ([KSP overview](https://kotlinlang.org/docs/ksp-overview.html), 2026-11-23), and compiler plugins already work in snippets. MapStruct, Android Data Binding and AutoFactory remain kapt-only. No usage figures were found.

| Library | Works without generated code | Source |
|---|---|---|
| Moshi | Yes, `KotlinJsonAdapterFactory` from `moshi-kotlin` | Moshi README |
| Koin | Yes, the DSL modules | insert-koin.io |
| Retrofit | Yes, reflective by default | `Retrofit.create()` |
| Arrow optics | Yes, `arrow-optics-reflect` | arrow-kt.io |
| Dagger, Hilt | No (Dagger Reflect archived in 2021) | github.com/JakeWharton/dagger-reflect |
| Room | No, KSP only from Room 3 | Room 3 release notes |
| kotlin-inject, Micronaut, MapStruct | No | each project's docs |
