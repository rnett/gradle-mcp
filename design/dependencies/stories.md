# Dependencies stories

## The why this version story

The app's tests fail with `NoSuchMethodError` from Jackson. The agent asks `inspect_dependencies` for the full tree of `:app`'s test runtime, filtered to `com\.fasterxml\.jackson.*`. The report shows Jackson databind at 2.13, selected because of a constraint, while the main code was written against 2.17. The agent asks again with consumers and sees that the test configuration gets databind through an old platform BOM a test-fixtures module imports. It now knows which declaration to change, and found it without opening a build file.

## The upgrade pass story

The developer asks the agent to bring dependencies up to date before a release. The agent asks for updates only, stable versions only, across the build. It gets about twenty dependencies and plugins, each with its current and newest version and the projects that use it, and two marked as skipped because their check failed, with Gradle's reason above the list: the company's own repository answered 401 Unauthorized for both. Eight of the twenty are Jackson modules, and a report filtered to `com\.fasterxml\.jackson.*` shows each selected by a constraint from the Jackson BOM the build imports, so the agent moves the BOM once rather than eight versions. It updates the version catalog, asks for updates again to see that nothing it meant to move was left behind, runs the build (the [red test story](../builds/stories.md#the-red-test-story) when a test breaks), and tells the developer which two it couldn't check and that the company repository turned down the build's credentials, so they can renew them and ask for those two again.

## The major upgrade story

The developer asks to move the app to Ktor 3. The agent lists Ktor's released versions and picks the newest stable 3.x, then asks for the consumers of `io\.ktor:.*` across the build. Besides the app's own declarations, a third-party API client brings in Ktor 2. After bumping the catalog it runs the report again and sees every Ktor module at 3.x, the client's request for 2.x having lost a conflict. Compile errors send it to Ktor 3's source to rewrite the calls (the [after a dependency bump story](../dependency-sources/stories.md#the-after-a-dependency-bump-story)). Since the client was built against Ktor 2, the agent runs the tests that go through it and tells the developer the client is now running on a version it wasn't built for.

## The security fix story

A scanner flags the version of an XML library deep in the app's runtime classpath as vulnerable, fixed in a later release. The agent asks for the consumers of that library across the build and finds two libraries that pull it in. An update check filtered to those two finds no newer release of either. So the agent adds a constraint at the fixed version, runs the report again straight away, and sees the fixed version selected by the constraint in every configuration that had the old one. It runs the tests, and tells the developer that the two libraries now run on a newer version than they asked for.

## The adding a library story

The developer asks for a YAML parser. Before writing anything, the agent calls `lookup_maven_versions` for `org.snakeyaml:snakeyaml-engine` to get the newest release and its date, then `inspect_dependencies` over the full tree with that coordinate as a filter, to see whether the project already has it transitively. It isn't there, so the agent adds the declaration at the version it just looked up, not one it remembered.

## The blast radius story

The developer wants to drop a shared utilities module's dependency on Guava. The agent asks for consumers of `com.google.guava:guava` across the build, walks the direct consumer edges itself, and finds the three modules and one library that would need their own declaration. That list goes into its plan before it changes anything.
