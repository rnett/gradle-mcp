# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **REPL variables keep both cases on Windows** ([Project runtime](project-runtime/README.md)): a variable an agent passes to a REPL session is added beside an inherited one that differs only in case, such as `PATH` beside `Path`, where a build's replaces it (`ReplTools.kt:131` against `GradleArgs.kt:128-137`). Which of the two the worker sees wasn't tried.
- **Stopped REPL's child processes may live on** ([Project runtime](project-runtime/README.md)): stopping a session kills the worker before it lists the worker's child processes to kill them too, so by then they may no longer be found as its descendants (`ReplManager.kt:262-266`). Not tried.

