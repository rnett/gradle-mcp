# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Stale playbook test results**: `.junie/playbook.md:45` says 74 of 76 integration tests pass, with two known REPL failures, `JavaReplIntegrationTest.initializationError` and `KotlinReplIntegrationTest.basic execution works()`, while the last full run recorded in `AGENTS.md` (Build Verification) had none failing.
