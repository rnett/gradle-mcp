# Dependency sources

Reading and searching the source code of a project's dependencies, its plugins, the JDK it builds against, and Gradle itself, so an agent learns an API from its source instead of guessing it. Shell tools can't do this because the sources aren't on disk until something downloads them. The tools are `read_dependency_sources` and `search_dependency_sources`. The feature is frozen (where it's heading).

## What it does

Every call names a scope: a project, a configuration, or a source set (`:buildscript` for the project's plugins), or Gradle's own source. There is no unscoped "all sources". Within a scope the agent can narrow to the dependencies whose coordinates match a regex, or to `jdk` alone. JVM scopes include the JDK's sources automatically, from the project's Java toolchain, else its Kotlin toolchain, else the daemon's JDK; a JDK without sources is skipped without an error. Plugins stay out of project-wide scopes and appear only under `:buildscript`.

Sources appear as one tree per scope, laid out as `group/name/...` with no version in the path, and the JDK under `jdk/sources/...`. In Kotlin Multiplatform projects, a platform artifact shows only its platform files when its common artifact is also in the scope, so common code appears once.

`read_dependency_sources` reads a file, lists a directory two levels deep with a count of what's below the cut-off, or lists a package by its dotted name: its sub-packages two levels down and the symbols in each, capped at 30 sub-packages with a note when there are more. A file comes back whole unless it's longer than a page, about 10 KB, when it comes in pages of whole lines, apart from a line longer than a page, which is cut with a note; `offset` and `limit` read a range of lines.

`search_dependency_sources` has three modes:

- **Declaration**: classes, functions and properties by name or fully qualified name, case-sensitive, in Lucene syntax with wildcards and `/regex/` on the qualified name. Java and Kotlin sources only.
- **Full text**: case-insensitive Lucene search, where exact word matches rank above matches inside longer identifiers, and code ranks above import and package lines.
- **Glob**: file paths, such as `**/plugin.properties`, or a plain substring.

Each search echoes the query as Lucene interpreted it, and a syntax error comes back as guidance on escaping, not a stack trace. Results and listings are paged.

The first call on a scope asks Gradle for the dependencies and downloads, extracts and indexes whatever isn't cached yet. Each artifact is processed once per content and then shared by every project and every server process on the machine; plain reads don't wait for indexing, which happens on the first search or package listing. While the server runs, later calls on the same scope and filter reuse its tree without asking Gradle again, until it has gone half an hour unused, and the output says when the tree was made. `fresh` asks Gradle again, for when dependencies changed; `forceDownload` re-downloads and re-indexes, only for corrupt or missing files. Progress names one dependency at a time. A call waiting on work another process holds gets an error after a timeout rather than hanging.

## Not this

- Not the project's own sources, which the agent can read directly.
- No declaration search in Groovy, or in any language but Java and Kotlin.
- No hand-off before a client's call time limit, unlike builds and docs reads, so a slow first call on a large scope can be cut off with no result. Left alone deliberately: the tools are frozen until sources-mcp takes them over.

## Where it's heading

Source reading, indexing and search move to sources-mcp, a separate server being built to take them over, whose own design now plans the takeover. Until then these tools are frozen: they are no longer developed here, fixes included, and stay as they are. They retire once an agent can learn through sources-mcp everything they let it learn, using its own search and file reading on sources-mcp's tree wherever those serve, rather than once sources-mcp has a tool matching each of these. The README already tells users the move is coming. What sources-mcp covers so far, against these tools, is in [research](../research/sources-mcp.md).

These ideas for the source tools go with the move for sources-mcp to weigh, the first four in the order they were planned:

- Load tree-sitter without native-access warnings, as is already done for the vector API.
- Tree-sitter query-language queries over dependency sources. A 2026-04 attempt to move to the tree-sitter language pack's C library, for more languages, was paused on upstream issues before it landed on main.
- The project's own sources in scope trees, reads and searches.
- Maybe: Gradle's own sources always included in buildscript scopes.
- Each dependency in a scope tree carries a file listing its dependencies and consumers.
- Semantic search of sources with a vector index in Lucene, once there's a way to compute embeddings: MCP sampling can't, and few clients support it.
- Full-text search ranks declarations a little higher, by a cheap heuristic.
- An option to return at most one result per file, or only the files.

## Notes

- Cache cleanup is only half built. Old scope trees are pruned after 24 hours, but only when a call misses the in-process cache. Unreferenced artifacts are never removed, except when the cache format version changes, and stale lock files are never pruned. Neither is Gradle's own source for a version no project uses any more. On the maintainer's machine on 2026-12-05 the artifact cache held about 5.2 GB in some 2,100 entries, and Gradle's source another 600 MB for five versions.
- A library with no published sources, or whose sources fail to download or extract, is left out of the scope tree with nothing in the output saying so, and the cached tree keeps the gap until `fresh`. When Gradle fails to resolve the sources at all, its error reaches only the build's console. Found 2026-12-05.
- In real use from 2026-11-29 to 12-04, a repeat search took about a second at the median, but one in ten took 25 seconds or more. The cause isn't known.
- `fresh` on Gradle's own source deletes and re-downloads that version, though nothing about it changes between calls.
- Each new server process asks Gradle again for a scope's dependencies, though the artifacts are reused. Two processes resolving the same scope at once can both run Gradle.
- In declaration search, `*` in a qualified name crosses dots, as a Lucene wildcard does. The old spec wanted it to match one segment, with `**` for many.
- Declaration results have no symbol kind, and there's no way to search for only interfaces, say. The parser captures the kind but it isn't stored.
- Glob results show the first lines of each file, not the first meaningful lines the old spec described.
- A declaration-indexing failure is swallowed and leaves that artifact without declarations, instead of failing the call.
- A tree-sitter parser library with no published hash is loaded unverified, with only a warning.
