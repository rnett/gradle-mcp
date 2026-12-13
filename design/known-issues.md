# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Em-dash in code samples** ([Gradle docs](gradle-docs/README.md)): a converted page turns an em-dash inside a code block into `---`, so the sample no longer reads as Gradle wrote it; seen in 9.0.0's upgrading guide and every era checked ([research](research/gradle-docs-html.md)).
- **Code in table cells** ([Gradle docs](gradle-docs/README.md)): a code block inside a table cell is flattened into the table's one row, fences and all, as in 14 Groovy and Kotlin samples of 9.9.4's `upgrading_version_9` ([research](research/gradle-docs-html.md)).
- **Docs unit test on the network** ([Gradle docs](gradle-docs/README.md)): `MarkdownServiceTest` downloads a page from docs.gradle.org in the `test` task, against the invariant that unit tests don't touch the network, and the `downloadAsMarkdown` it tests has no caller in the server (`src/test/kotlin/dev/rnett/gradle/mcp/dependencies/gradle/docs/MarkdownServiceTest.kt:18-35`, `MarkdownService.kt:17-37`).
