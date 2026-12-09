# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Docs download capped at five minutes** ([Gradle docs](gradle-docs/README.md)): the docs archive is fetched with the shared HTTP client, whose 300-second request timeout covers the whole body, so a recent version's archive of about 86 MB can't be fetched over a connection averaging under about 290 KB/s; the body is also held in memory whole before it's written to disk (`DI.kt:99-103`, `DistributionDownloaderService.kt:55-67`; Ktor 3.6.2's `HttpStatement.kt:202-209` and `HttpTimeout.kt:178-190`).

