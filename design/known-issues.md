# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Stopped REPL's child processes may live on** ([Project runtime](project-runtime/README.md)): stopping a session kills the worker before it lists the worker's child processes to kill them too, so by then they may no longer be found as its descendants (`ReplManager.kt:265-269`). Not tried.
- **A REPL session's `envSource` adds to the server's environment** ([Project runtime](project-runtime/README.md)): the worker starts from the server's own environment and the chosen source's variables are set over it, so `NONE` doesn't start empty and `SHELL` keeps server variables the shell lacks, where a build's environment is the source's alone (`ReplManager.kt:162-166`). Seen in the code, not run.

