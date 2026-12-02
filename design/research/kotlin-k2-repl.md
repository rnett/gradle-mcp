# Kotlin's K2 REPL

How the K2 REPL that `repl-worker` drives keeps state across snippets, as far as the worker relies on it. Read from the Kotlin sources at tag `v2.4.21` (the version in `gradle/libs.versions.toml`) and checked by probes against the worker's 2.4.21 jars, 2026-12-01. Paths below are in the Kotlin repo at that tag. Check them again when Kotlin is upgraded: upstream has moved since (see the last section).

## How a snippet holds its state

- Each snippet compiles to an `object` named for the snippet (`_1`, `_2`, …) with a `$$eval()` method. Its top-level properties become fields of that object, and their initializers move into `$$eval` as assignments (`PsiRawFirBuilder.kt:1644-1688`, `Fir2IrVisitor.kt:986-988`). Functions and classes become members and nested classes of the object.
- The first snippet in the history also emits `ReplState`, an `object` extending `HashMap<Any?, Any?>`; "first" is whatever the `FirReplHistoryProvider` says (`Fir2IrReplSnippetConfiguratorExtensionImpl.kt:137-145, 186-263`).
- The first statement of every `$$eval` puts the snippet's instance into `ReplState` under its class name, before any of the snippet's own code runs (`ReplSnippetLowering.kt:100-109`). A later snippet reads an earlier one's declarations through `ReplState.get("_N") as _N` (`ReplSnippetLowering.kt:175-219`).
- So a snippet that throws part-way is already registered, with its unset fields at JVM defaults. A later read of `val y: Int = error("late")` gives `0`, a `String` gives `null`, and functions and classes from that snippet stay callable. Kotlin's own test `exception_in_variable_initializer.repl.kts` (commit `07eac4d3`, KT-74354, 2026-10-05) expects exactly this ([source](https://github.com/JetBrains/kotlin/blob/597e33c6faa44ae2db94dd5edb1974e21a1cdaae/plugins/scripting/scripting-tests/testData/codegen/repl/exception_in_variable_initializer.repl.kts)).

## What each part keeps per snippet

- **The FIR history provider** decides what later snippets can resolve, which snippet is first, and the `res<N>` numbering. The compiler adds a snippet to it during resolution, before it knows whether the snippet compiles (`FirDeclarationsResolveTransformer.kt:890-893`). It is the only per-snippet state that later name resolution reads.
- **The compiler's module-data history** (`K2ReplCompiler.kt:375`) gets an entry for every snippet, failed or not. It only grants `internal` visibility between snippets, and a probe showed no effect from entries whose snippet is gone from the history; it costs memory.
- **The compiler's `lastCompiledSnippet` chain** grows on each successful compile. The evaluator walks it back to the last snippet it evaluated, and evaluates everything after (`K2ReplEvaluator.kt:33-39`).
- **The evaluator** links a snippet whose `$$eval` threw (`ResultValue.Error`) into its chain like any other, and that snippet's class loader becomes the parent of the next one's (`K2ReplEvaluator.kt:48-74, 103-104`). Only a failure to load or refine the snippet class (`ResultWithDiagnostics.Failure`, `:61-66`) returns before linking, which leaves the compiler's chain ahead of the evaluator's, so the next `eval` tries that snippet again.

## Dropping a snippet that threw from the history

Probed 2026-12-01: after a snippet throws, taking it out of the history provider makes its declarations unresolved in later snippets and leaves everything else working.

- If it was the first snippet, the next one emits a second `ReplState` class, but class loading is parent-first (`CompiledScriptClassLoader.kt:14-20`) and the thrown snippet's loader stays in the chain, so every snippet still finds the one `ReplState` class and map. This holds only because the evaluator linked the thrown snippet.
- Snippet class names never repeat and user classes are nested in them (`_1$Foo`, `_4$Foo`), so redeclaring a dropped snippet's names compiles and runs cleanly.
- A name the dropped snippet redeclared resolves to the earlier snippet's again: after `val y = 5` and a dropped `val y: Int = error("late")`, `y` gives `5` (kept, it gives `0`); after `fun f() = 1` and a dropped `fun f() = 2; error("x")`, `f()` gives `1` (kept, `2`). Imports the dropped snippet made are gone too.
- Side effects stay. A lambda the snippet handed to an earlier snippet's state before throwing still reads the dropped snippet's unset fields as defaults.

## Upstream since 2.4.21

At Kotlin's `master` on 2026-12-01 (`597e33c6`), `K2ReplCompiler` rolls its history back itself when a snippet fails to compile (KT-89747, KT-89838, [PR #9237](https://github.com/JetBrains/kotlin/pull/9237)), and `K2ReplEvaluator` has moved to `libraries/scripting/jvm`. Neither rolls back a snippet that threw. kotlin-jupyter's K2 mode (`InternalEvaluatorImpl.kt:134-165` at `0cf9aba0`) leaves a snippet that threw in place too.
