# Gradle docs

Searching and reading the official Gradle documentation for the Gradle version the project actually uses, so an agent's advice matches the build in front of it rather than the latest release or its training data. The tool is `gradle_docs`, and the same docs feed the best-practices corpus shipped in the [skills](../skills/README.md).

## What it does

`gradle_docs` searches or reads the user guide, DSL reference, release notes, samples and javadoc. Searches can be narrowed by tag (`userguide`, `dsl`, `samples`, `javadoc`, `best-practices`, `upgrading`, and others), and best-practices and upgrading pages carry their own tags as well as the user guide's. Called with no arguments it lists the sections; a `path` of `.` shows the page tree; a page path reads that page as Markdown. A page path can carry a `#fragment` to read one section; a fragment that doesn't resolve is an error naming the page and fragment, and a `?query` is ignored with a note. A page, section or directory listing comes back whole unless it's longer than 30,000 characters, when it comes in pages of whole lines; `offset` and `limit` read a range of lines. Search results and the section list are paged.

The docs are for the version the agent names, else the project's wrapper version when it gives a project root, else the latest stable release. The server resolves the latest stable release at startup from `services.gradle.org`, and when that isn't reachable it falls back to the Gradle version it was built with, and says so. Every version alias is resolved to a concrete version before anything is cached or read, and links to `docs.gradle.org/current/` in the pages are pinned to that version.

At build time, the best-practices pages of the Gradle version the server is built with are converted to a small Markdown corpus with an index grouped by area, and shipped inside the authoring skill. Agents read it as files, without calling the tool.

## Not this

- Not a web search, and not for documentation of anything but Gradle.
- No search through a `?query` on a page path.
- Not Gradle's source; that's [dependency sources](../dependency-sources/README.md).

## Where it's heading

Nothing recorded.

## Notes

- The docs index reports no progress while it's being built, unlike extraction, which reports per file.
- The best-practices index doesn't state the date it was generated or point agents at `gradle_docs` for the same pages; only each section's footer does.
- Search returns at most 20 hits: an `offset` past them finds nothing, and the total it reports is never more than 20, however many pages match.
