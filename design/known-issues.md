# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **A REPL session's `envSource` adds to the server's environment** ([Project runtime](project-runtime/README.md)): the worker starts from the server's own environment and the chosen source's variables are set over it, so `NONE` doesn't start empty and `SHELL` keeps server variables the shell lacks, where a build's environment is the source's alone (`ReplManager.kt:162-166`). Seen in the code, not run.

