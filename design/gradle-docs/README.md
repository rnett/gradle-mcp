# Gradle docs

Searching and reading the official Gradle documentation for the Gradle version the project actually uses, so an agent's advice matches the build in front of it rather than the latest release or its training data. The tool is `gradle_docs`.

## Who uses it

Agents, in three ways. Most often it's a quick check in the middle of build-definition work: one search and one section read before writing a piece of DSL. During an upgrade it's a sitting of its own, reading the target version's upgrading guide and release notes section by section against a build that is still on the old wrapper. And the shipped [skills](../skills/README.md) send agents into it: nearly every skill file points at a doc section as a `gradle_docs` call rather than a URL, and the best-practices pointers read the latest release.

The maintainer's agent uses it when ingesting a new Gradle release, reading the same page at the old and the new version to see what changed. The developer never calls it, but the version-correct answer is for them.

## Principles

- **Fetch a version once, then work from disk while it's in use.** The first call on a version downloads Gradle's whole docs archive for it, about 80 MB for a recent release, and indexes it; every later search and read of that version, from any project or server process, is local. A version no call has used for about a month is removed, and fetched again if it's asked for later. It trades a slow first call and a few hundred MB of disk per version in use for searches that come back at once and docs that keep working offline.

## User requirements

- An agent gets the docs for the Gradle version the project builds with without looking the version up, and can name another version when it's working toward one, such as an upgrade's target.
- An agent knows which Gradle version the docs it's reading are for, including when the server had to choose the version for it.
- An agent can find the passage that answers a Gradle question by searching across the user guide, the DSL references, javadoc and release notes, and can narrow a search to one kind of doc, the upgrading guide and the best-practices pages among them.
- An agent can read just the section it needs, by the same anchor a docs link carries, and follow a link from that page without leaving the version it's on.
- A skill can send an agent to one exact section of Gradle's docs, and a pointer that has gone stale fails when it's followed rather than reading the wrong text.
- The maintainer can read the same page at two versions to see what a release changed.

## Non-functional requirements

- **The versions projects are on.** Every Gradle release from 6.1, the first to publish its docs as an archive of their own, is covered where that's practical.
- **New releases at once.** A Gradle release's docs can be read as soon as Gradle publishes them, with no new server release.
- **Offline for what's been read lately.** A version read in the last month stays readable with no network; only a version never read, or not read for a month, needs it.
- **Doesn't pile up.** Docs for versions nobody reads any more are cleaned up rather than kept on disk forever.
- **As Gradle wrote it.** A converted page keeps the text, code samples, tables and section anchors of Gradle's own page, never a summary.

## Things and words

- **Page path**: a page's path inside one version's docs, such as `userguide/command_line_interface.md`, as search results give it.
- **Fragment**: the `#id` on a page path that reads one section of the page, the same anchor a link to that section carries.
- **Tag**: a kind of doc a search can be narrowed to, such as `userguide`, `dsl`, `javadoc`, `upgrading` or `best-practices`.
- **Section list**: what a call with no arguments returns: the kinds of doc in that version, each with its tag and page count.
- **Bundled version**: the Gradle version the server was built with, which stands in for latest stable when the server can't reach `services.gradle.org`.

## What it does

`gradle_docs` searches or reads the user guide, the Groovy DSL reference, the Kotlin DSL reference from 8.2, release notes, javadoc and, before 9.5.0 removed them, the samples. Searches can be narrowed by tag, and best-practices and upgrading pages carry their own tags as well as the user guide's. Called with no arguments it returns the section list; a `path` of `.` lists the top level of the docs and a directory's path lists what's in it; a page path reads that page as Markdown, and an image's path returns the image. A page path can carry a `#fragment` to read one section; a fragment that doesn't resolve is an error naming the page and fragment, and a `?query` is ignored with a note. A page, section or directory listing comes back whole unless it's longer than a page, about 10 KB, when it comes in pages of whole lines, apart from a line longer than a page, which is cut with a note; `offset` and `limit` read a range of lines. Search results and the section list are paged.

Every result but an image, an error or the still-preparing message opens by naming the Gradle version it's for and, when the agent didn't name one, how the server chose it: the project's wrapper, the latest stable release because there was no project or its wrapper names no release, or the bundled version standing in for latest stable offline. A search says when there are more hits than it shows and pages through all of them. A version Gradle publishes no docs for fails saying what to name instead, such as `9.2.0` for `9.2`.

The docs are for the version the agent names, else the project's wrapper version when it gives a project root, else the latest stable release, which is also what a project without a wrapper, or on a nightly wrapper, gets; a release-candidate or milestone wrapper gets that pre-release's own docs. The server resolves the latest stable release at startup from `services.gradle.org`, and when that isn't reachable it falls back to the bundled version, and its instructions say so. Every version alias is resolved to a concrete version before anything is cached or read, and links to `docs.gradle.org/current/` in the pages are pinned to that version. A call that arrives while another server process is downloading and indexing the same version waits for it, and gives up with an error after ten minutes. In a client that ends long calls on its own, a call still waiting for a version's download and indexing shortly before that point returns saying so, and the work carries on in the background, so calling again soon reads the docs. After a server release that converts pages better, a version already on disk is converted again from its kept archive on its next call, which waits the same way.

Each version's docs stay on disk while they're used. Once no call from any server process has used a version for about a month, a running server removes its docs, checking when it starts and once a day after, and a later call on that version downloads it again.

## Not this

- Not a web search, and not for documentation of anything but Gradle.
- No search through a `?query` on a page path.
- Not Gradle's source; that's [dependency sources](../dependency-sources/README.md).
- No docs for Gradle before 6.1. Those releases have no docs archive of their own, only a copy inside the full distribution at two to three times the size ([research](../research/gradle-docs-distributions.md)).

## Where it's heading

Nothing recorded.

## Notes

- The docs index reports no progress while it's being built, unlike extraction, which reports per file.
