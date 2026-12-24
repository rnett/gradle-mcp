# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Tagged docs search** ([Gradle docs](gradle-docs/README.md)): a `gradle_docs` search such as `tag:userguide toolchain` returns pages of every kind, because the tag only adds to a page's rank instead of narrowing the search, `src/main/kotlin/dev/rnett/gradle/mcp/lucene/LuceneUtils.kt:113`; seen in live searches of the 9.9.4 docs on 2026-12-23.
- **MCP test teardown race**: a test that closes the client and then the server over the SDK's `ChannelTransport` can, rarely, fail with "expected transport state Operational, but found ShuttingDown", because both ends then close the server's transport at once and the SDK's `AbstractClientTransport.close` checks its state before changing it, `src/testFixtures/kotlin/dev/rnett/gradle/mcp/fixtures/mcp/McpServerFixture.kt:162` and most tests in `McpSdkIntegrationTest`; seen once on 2026-12-23, then not in 1,000 repeats. Waiting for the session's `onClose` between the two closes avoids it, as `assertClaudeCodeIsUnboundedOverStdio` does.
