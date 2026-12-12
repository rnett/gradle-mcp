# What Gradle publishes as docs, per version

Which documentation each Gradle release publishes and where, as it bears on which versions `gradle_docs` can cover and what an agent gets for each. Read 2026-12-05 from `services.gradle.org/distributions/` (archive listings and their central directories), HEAD probes of `docs.gradle.org/<version>/`, and the release notes linked below.

## Where a version's docs come from

- **`-docs.zip`** exists from **6.1** on (`gradle-6.1-docs.zip`, 31 MB). Nothing earlier has one, apart from eight ad-hoc `-patched-docs` archives. `gradle_docs` downloads this archive, so 6.0.1 and earlier fail with a 404.
- **`-all.zip`** carries a `docs/` folder for every release from 0.7 to 9.9.3, at two to three times the size of the `-docs.zip` (9.9.3: 229 MB against 86 MB).
- Size of the `-docs.zip`: 9.9.3 is 86 MB, 8.14.8 is 77 MB, 8.0 is 38 MB, 6.1 is 31 MB. On disk after conversion and indexing, one recent version takes about 375 to 395 MB, zip included, and 6.1.1 about 190 MB (this machine's cache, 2026-12-05).
- Version names: 9.x releases are named with a patch number (`9.2.0`), so `9.2` has no archive and 404s. 8.x and earlier minors have none (`8.10`), so `8.10.0` 404s too (read 2026-12-12).
- A missing archive ends in a 404 only after a redirect: a name Gradle doesn't know (`9.2`, `9.99`) goes 301 to `downloads.gradle.org` and 404s there; a wrong-named 8.x (`8.10.0`) goes 307 to GitHub's release assets and 404s there (read 2026-12-12).
- Release candidates and milestones publish a `-docs.zip` in `distributions/` too (`gradle-9.9.0-rc-1-docs.zip`, `gradle-9.10.0-milestone-1-docs.zip`); nightlies publish theirs in `distributions-snapshots/` (read 2026-12-12).

## Gradle's version lists

Read 2026-12-12. `https://services.gradle.org/versions/all` lists every version, about 440 KB and 543 entries, 182 of them final releases; only `"final": true` marks a final release, while `rcFor`, `milestoneFor` and `snapshot` mark the others. No releases-only listing exists. `https://services.gradle.org/versions/current` returns the one entry for latest stable, in the same shape.

## What each version contains

| From | Change |
|---|---|
| 0.9 | Groovy DSL reference (`dsl/`) |
| 6.1 | Samples index on the site and in `-docs.zip`; before, samples were only in `-all.zip` |
| 8.2 | Kotlin DSL reference (`kotlin-dsl/`) ([8.2 notes](https://docs.gradle.org/8.2/release-notes.html#kotlin-dsl-reference)) |
| 8.14 | Best-practices pages (`userguide/best_practices.html`); the user guide PDF goes |
| 8.14.8, 9.0.0 | Best practices split into `best_practices_{dependencies,general,performance,tasks}` |
| 9.1.0 | `best_practices_index` |
| 9.5.0 | Samples removed: "The samples page has been removed. Code examples can now be found on their corresponding documentation pages" ([9.5.0 notes](https://docs.gradle.org/9.5.0/release-notes.html)); 9.5.0 to 9.8.2 keep an empty index, 9.9.0 drops the folder |
| 9.9.0 | Every user-manual page also as Markdown, in the zip and at `.md` URLs ([9.9.0 notes](https://docs.gradle.org/9.9.0/release-notes.html)) |

User guide, javadoc and release notes exist in every version checked (0.7 to 9.9.3).

## Markdown and machine-readable docs on the site

- Static `.md` pages exist only from 9.9.0; every older version checked 404s on them.
- `Accept: text/markdown` returns Markdown for any version's pages, converted at Cloudflare's edge from the HTML; on old versions it leaves raw HTML in places. No date for when this started.
- `docs.gradle.org/llms.txt` and `llms-full.txt` (3.8 MB) cover only the current release; no per-version copies exist.

## How fast versions move

- Latest stable is 9.9.4 (built 2026-12-10, read from `versions/current` on 2026-12-12). Gradle says releases come "approximately every six weeks" ([feature lifecycle](https://docs.gradle.org/current/userguide/feature_lifecycle.html#eol_support)); 2026 had a 9.x minor roughly every six weeks and patches between them.
- Support ([releases](https://gradle.org/releases/)): the latest minor of the current major gets fixes and features; the last minor of the previous major (8.14.x) gets critical and security fixes "until Gradle 10 ships"; everything else is end of life.
