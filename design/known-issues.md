# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Fresh shell reads no profile** ([Builds](builds/README.md)): `envSource: SHELL` is offered for variables missing because the server started before the shell's environment was loaded, but the shell it starts inherits the server's own environment and reads no profile, so it mostly returns what `INHERIT` would: `cmd.exe /c set` doesn't re-read the registry, `bash -c` and `sh -c` read no startup file, and `zsh -c` reads only `.zshenv` (`EnvProvider.kt:30-35`, `GradleArgs.kt:59`, [research](research/shell-environment.md)). The server's working day story relies on it ([server stories](server/stories.md)).
- **REPL variables keep both cases on Windows** ([Project runtime](project-runtime/README.md)): a variable an agent passes to a REPL session is added beside an inherited one that differs only in case, such as `PATH` beside `Path`, where a build's replaces it (`ReplTools.kt:131` against `GradleArgs.kt:128-137`). Which of the two the worker sees wasn't tried.
- **Stopped REPL's child processes may live on** ([Project runtime](project-runtime/README.md)): stopping a session kills the worker before it lists the worker's child processes to kill them too, so by then they may no longer be found as its descendants (`ReplManager.kt:262-266`). Not tried.

