# Roadmap

Changes the maintainer has decided to build and that aren't built yet, in the order to build them. Ideas not yet decided stay under each feature's "where it's heading". Both items were on the repository's earlier `roadmap.md` and stay in that order.

## Report ignored tests the way the IDE does

[Builds](builds/README.md). From the earlier roadmap: "Investigate how tests with `@Ignore` are reported, compare with IDE." Today the tests view gives pass, fail and skip counts, and shows tests interrupted by a cancel as cancelled rather than skipped. Open: whether a test marked `@Ignore` (or JUnit 5's `@Disabled`) comes through as skipped, with or without the reason given in the annotation, and how that compares with the IDE's ignored state. It starts as an investigation; a change to what the tests view shows would need approval 1.

## Report test retries and flaky tests

[Builds](builds/README.md). From the earlier roadmap: "Support for test retry reporting and highlighting flaky tests." Open: how the attempts of one retried test (from the test-retry plugin or Develocity's retry) arrive through the Tooling API, how the summary counts a test that failed and then passed, and what marks it as flaky. A new behaviour in the tests view, so approval 1. Last, as it was on the earlier list.
