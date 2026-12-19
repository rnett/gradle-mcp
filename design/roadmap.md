# Roadmap

Changes the maintainer has decided to build and that aren't built yet, in the order to build them. Ideas not yet decided stay under each feature's "where it's heading". The first item was on the repository's earlier `roadmap.md`.

## Report ignored tests the way the IDE does

[Builds](builds/README.md). From the earlier roadmap: "Investigate how tests with `@Ignore` are reported, compare with IDE." Today the tests view gives pass, fail and skip counts, and shows tests interrupted by a cancel as cancelled rather than skipped. Open: whether a test marked `@Ignore` (or JUnit 5's `@Disabled`) comes through as skipped, with or without the reason given in the annotation, and how that compares with the IDE's ignored state. It starts as an investigation; a change to what the tests view shows would need approval 1.
