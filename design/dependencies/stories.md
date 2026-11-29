# Dependencies stories

## The why this version story

The app's tests fail with `NoSuchMethodError` from Jackson. The agent calls `inspect_dependencies` on `:app`'s test runtime with a filter of `com\.fasterxml\.jackson.*`. The report shows Jackson databind at 2.13, selected because of a constraint, while the main code was written against 2.17. The agent asks again with consumers and sees that the test configuration gets databind through an old platform BOM a test-fixtures module imports. It now knows which declaration to change, and found it without opening a build file.

## The upgrade pass story

The developer asks the agent to bring dependencies up to date before a release. The agent asks for updates only, stable versions only, across the build. It gets a list of fourteen dependencies, each with current and latest version and the projects that use it, two marked as skipped because their repository was unreachable. It updates the version catalog, runs the build (the [red test story](../builds/stories.md#the-red-test-story) when a test breaks), and reports the two it couldn't check.

## The adding a library story

The developer asks for a YAML parser. Before writing anything, the agent calls `lookup_maven_versions` for `org.snakeyaml:snakeyaml-engine` to get the newest release and its date, then `inspect_dependencies` with that coordinate as a filter to see whether the project already has it transitively. It isn't there, so the agent adds the declaration at the version it just looked up, not one it remembered.

## The blast radius story

The developer wants to drop a shared utilities module's dependency on Guava. The agent asks for consumers of `com.google.guava:guava` across the build, walks the direct consumer edges itself, and finds the three modules and one library that would need their own declaration. That list goes into its plan before it changes anything.
