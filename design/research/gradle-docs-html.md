# Gradle's docs HTML across releases, and what the converter makes of it

How the HTML in each Gradle release's docs differs, era by era, and what the `gradle_docs` converter (jsoup, then flexmark-html2md 0.64.8) turns each difference into. Read 2026-12-12 from docs.gradle.org (one representative page per kind and minor, boundaries pinned on adjacent releases) and from the `-docs.zip` archives cached on the maintainer's machine (6.1.1 to 9.9.4), converted with the server's own `HtmlConverter` and checked against its own `extractSection`.

## What flexmark does with the HTML

Established by converting minimal snippets through `DefaultMarkdownService.convertHtml`, 2026-12-12.

- **Code language.** The fence's info string is `<code>`'s `class` attribute verbatim, minus a leading `language-`: `language-groovy` gives `groovy`, `language-kotlin hljs` gives `kotlin hljs`, `block lang-kotlin` gives `block lang-kotlin`. `data-lang`, and any class on `<pre>`, are ignored; `<pre><code>` with no class becomes an indented block with no fence, and `<pre>` with no `<code>` a bare fence.
- **Heading ids.** An `id` on the heading, an empty `<a name>` or `<a id>` inside it before the text, and a `<section id>` around it all come out as ` {#id}` at the end of the heading line, which fragments resolve by. Two forms don't: an `<a href id>` wrapping the text gives `## [Text](#x){#x}` with no space before `{#`, and an `<a name>` that is the heading's only child before the text gives `# {#x}Text`.
- **Anchors outside headings** (an `<a name>` before an `<h3>`, an `<a id>` before a table row) come out as bare `{#id}` text, attached to nothing.
- **Headings inside list items** (javadoc's layout lists) come out indented, so they aren't Markdown headings at all.
- **Typography.** By default flexmark writes em-dashes, en-dashes, ellipses and curly quotes back as `---`, `--`, `...` and straight quotes, in prose, inline code and code blocks alike; its `TYPOGRAPHIC_SMARTS` and `TYPOGRAPHIC_QUOTES` options, which the server turns off, do this (checked 2026-12-16).
- Code blocks inside table cells are flattened into the one table row, fences and all, since a Markdown table cell is one line; the converter turns a table holding a code block into a list of its rows, each cell under its column's header, before flexmark sees it. In 9.9.4's `upgrading_version_9` the one such table is the `getProperties()` migration table, with 14 Groovy and Kotlin samples (docs.gradle.org, checked 2026-12-16).

## Eras, by kind of doc

The live site injects `div.llms-txt-directive`, analytics and cookie elements, and on 9.9.4 a site header and footer the archive lacks; none of it falls inside the converter's content root except a different footer on 8.10. Archives are what the server reads.

**User guide and upgrading guides.** Every era puts the id on the heading (`<h2 id="x"><a class="anchor" href="#x"></a><a class="link" href="#x">Text</a></h2>`), and every id converts reachable.

| Releases | Code blocks | Site footer |
|---|---|---|
| 6.1 to 6.9.4 | `<code class="language-groovy" data-lang="groovy">` | outside the content |
| 7.0 to 7.3.3 | `<code data-lang="groovy">` only | outside the content |
| 7.4 to 9.0.0 | `<code data-lang="groovy">` only | inside `main.main-content`, about 23 lines of links and a newsletter form |
| 9.1.0 to 9.3.1 | `class="language-kotlin hljs" data-lang` | outside |
| 9.4.0 on | `class="language-kotlin" data-lang` | outside; none in the 9.9.4 archive |

Each page's own contents list (`#toc`, "Contents", then "On this Page" from 9.4.0) sits inside the content in every era.

**Groovy DSL reference.** Unchanged in every era: `<h3 class="title"><a name="N149E4" class="section-anchor" href="#N149E4"></a>Lifecycle</h3>`, member signatures as `<h4>` with an `<a name>` inside, the page title as `<h1><a name="org.gradle.api.Project"></a>Project</h1>` (the one id that converts unreachable), code as `<pre class="programlisting">` with no language. The site footer is inside the content from 7.4 to 9.7.1.

**Release notes.** Content in `div.container`, contents list in `section.table-of-contents`, code as `<pre><code class="language-kotlin">` (9.0.0's have `class=""`).

| Releases | Heading anchor | Converts |
|---|---|---|
| 6.1 to 8.12.1 | `<h2 id="x">` | reachable |
| 8.13 on | `<h2><a href="#x" id="x">Text</a></h2>` | unreachable (`[Text](#x){#x}`) |

Standalone `<a name="config-cache"></a>` anchors appear in some releases.

**Javadoc.** No language on any code. Before 8.8 there is no `<main>`, and the navigation bars are `div.topNav`, `div.subNav`, `div.fixedNav`, `div.bottomNav`.

| Releases | Member and section anchors | Converts |
|---|---|---|
| 6.1 to 8.7 | `<a name="getRootDir--"></a>` before the heading, inside `ul.blockList > li` | unreachable |
| 8.8 to 8.11.1 | the same with `<a id>` | unreachable |
| 8.12 on | `<section class="detail" id="getRootDir()"><h3>`, inside list items | id kept but the heading is indented, so unreachable |

Class-description headings from 8.14 (`<h2 id="lifecycle-heading">`) sit outside the lists and convert reachable.

**Kotlin DSL reference** (from 8.2). Doc headings have no id. Each member's anchor is an empty `<a id="-1204247655%2FFunctions%2F-1793262594" anchor-label="…">` before its table row, and each member also has a page of its own. Code is `<code class="block lang-kotlin">`. A "Link copied to clipboard" popup repeats once per member.

## Gradle's own Markdown

From 9.9.0 every user-manual page also ships as Markdown ([9.9.0 notes](https://docs.gradle.org/9.9.0/release-notes.html)); the cached 9.9.2 to 9.9.4 archives carry a `.md` beside each of the 261 user-guide `.html` pages, and no cached archive before 9.9 has any (9.9.0 and 9.9.1 weren't cached). Their headings carry no ids (an `<a id="sec:introduction"></a>` on the line before), their samples are mostly Kotlin only (one Groovy block against 20 Kotlin on `building_java_projects`), and their links are absolute `.md` URLs.
