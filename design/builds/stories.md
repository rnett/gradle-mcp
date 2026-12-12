# Builds stories

## The red test story

The developer asks the agent to fix a failing test. The agent runs `gradle` with `:app:test --tests 'com.example.ParserTest'` in the foreground and watches the pass, fail and skip counts climb. The summary says two tests failed. It asks `query_build` for the tests of that build, sees both failures under `ParserTest`, and expands the first by name to read its stack trace and the output it printed. It fixes the parser, runs the same command again, and both pass. It never reads the console.

## The flaky test story

The developer's project applies the test-retry plugin, so a test that fails is run again, up to twice, before the build gives up on it. After changing how a cache is filled, the agent runs `:app:test`. One test times out on its first attempt and passes on its second, so the build passes. The summary says the tests passed and names that one as flaky, rather than counting it as a failure. The agent opens it in the tests view, reads the timeout its first attempt hit, sees the test reads the cache it just changed, and goes looking for the race it introduced instead of reporting a green build. A later run fails: another test failed on all three attempts. The tests view lists it once, as failed, with each attempt's failure a step away, and the failures match, so the agent treats it as a real break.

## The broken build story

After the developer bumps a plugin, the build fails during configuration. Before opening any build file, the agent asks `query_build` for the build's problems. The problems report names the deprecated API the new plugin removed and the build file and line that still uses it. The agent fixes that line. When a later build passes but warns about the configuration cache, the dashboard gives the report's path, and the agent opens that file itself.

## The dev server story

The agent needs to check an endpoint by hand. It starts `:server:run` in the background, gets a Build ID, and calls `wait_build` until the console prints `Started Application`, with a two-minute timeout. It sends its requests, reads the server's log lines with a regex over the console, and stops the build by its ID when it's done, so no server is left running.

## The wrong JDK story

A project pins its daemon to Java 21 in `gradle/gradle-daemon-jvm.properties`, while the agent's environment has `JAVA_HOME` on Java 17. The agent's build runs on Java 21, as the project asks, so it passes. For one experiment the agent passes `javaHome` pointing at a Java 25 install, and that build runs on Java 25. When it mistypes the path, the call fails and says the path doesn't exist, instead of quietly using another JVM.

## The afternoon of iterating story

Over an afternoon, an agent working through a feature runs dozens of builds: a quick foreground compile after each edit, the module's tests again and again, and a full `check` in the background while it writes docs. Plenty of them fail. A compile error shows in the summary with its file and line. A failing test is read by name in the tests view. Once, an edit to a build file breaks configuration, and the agent reads the problems report before opening the file.

Halfway through, the background `check` ends as failed with Gradle's message that its daemon disappeared, most often a sign it ran out of memory. The agent tells the developer, and the next build starts a fresh daemon. The rerun of `check` fails on a task, and forty minutes after it finished the agent goes back to that Build ID, reads the failed task and the skip reasons of the tasks that didn't run, and checks which plugin registered the failing one. The developer wants to see one build in a scan, so the agent runs that one with a scan and hands over the link.

Each call returns a few dozen lines, so the whole afternoon's builds cost less context than one raw console would have.
