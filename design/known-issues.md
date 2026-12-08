# Known issues

Problems in the project that nobody has decided what to do about yet, a line each. Each leaves when the maintainer decides on it: fixed, put on the roadmap, or dropped.

- **Dependency pages counted, not sized** ([Dependencies](dependencies/README.md)): `inspect_dependencies` pages 20 projects or 20 update entries at a time whatever their length (`Pagination.kt:71-104`, `GradleDependencyTools.kt:123,243`), with no character limit, so a page of large projects' trees can pass the 30,000 characters the product's requirement on results arriving whole relies on.

