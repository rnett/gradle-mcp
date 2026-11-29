# Project runtime decisions

- **The REPL runs in its own JVM** (2026-02-10). Each session is a separate worker process, shipped inside the server and built for Java 8, that loads the project's classpath ahead of its own and talks to the server over a line protocol on its standard streams. Gains: the project's classes and dependencies never clash with the server's. Costs: a JVM start per session, and a protocol module the server and the worker must agree on. Rejected: none recorded.
