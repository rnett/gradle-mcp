# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Week-based year in log lines** ([Server](server/README.md)): each log line's date is written with `YYYY`, the week-based year, so lines from the last days of December or the first days of January can carry the wrong year, `src/main/resources/logback.xml:14`.
