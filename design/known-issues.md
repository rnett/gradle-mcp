# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Stray REPL workers from cancelled or racing starts** ([Project runtime](project-runtime/README.md)): a `start` cancelled while its worker is setting up leaves the worker running under an ID the agent never got, until its idle exit (`ReplManager.kt:172-184`, nothing ends it on a cancel); and two starts on one ID aren't ordered, so an earlier start that fails removes whatever session is under the ID, the newer one's included (`ReplManager.kt:174-181,310-311`). Read from the code, not reproduced.
