# Skills stories

## The skill install story

Right after setting up the server, the developer tells their agent to install the Gradle skills. The agent calls `install_gradle_skills` with its own skills directory. Months later, after updating the server, the developer asks again; the old copies, recognised by their author marker, are replaced, and a skill the developer wrote themselves in the same directory is left alone.

## The picking the right skill story

The developer asks the agent why the build is slow. The agent's skill list shows `using-gradle` for operating and diagnosing builds and `authoring-gradle-builds` for changing them, each saying when to use the other. It loads `using-gradle`, runs the build with a scan once the developer agrees to publish one, and only when the fix means restructuring convention plugins does it load `authoring-gradle-builds` for that part.

## The build audit story

Before a release, the developer asks the agent to check the build against Gradle's best practices. They installed Gradle's skills alongside ours when the README suggested it, so the agent loads `gradle-best-practices`, reads the build against its catalog and reports the findings in order of impact. The developer picks three to apply. The biggest moves two modules onto a convention plugin, so the agent loads `authoring-gradle-builds` for that part and runs the build through the `gradle` tool to check it still configures. On a machine without Gradle's skills, the same request gets the agent's own review: it reads the build and looks up the practices it suspects in `gradle_docs`.

## The Gradle release story

A new Gradle release comes out. The maintainer has an agent follow the ingest skill: upgrade the wrapper, go through the release notes for anything the shipped skills say that's now wrong, fix those passages, bump each changed skill's version, and run the build's checks. The next server release ships skills that match that Gradle version. The skills point at the best-practices pages through `gradle_docs`, which reads them at the latest release, so the release needs nothing for them.
