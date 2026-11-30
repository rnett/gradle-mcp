# Skills stories

## The skill install story

Right after setting up the server, the developer tells their agent to install the Gradle skills. The agent calls `install_gradle_skills` with its own skills directory. Months later, after updating the server, the developer asks again; the old copies, recognised by their author marker, are replaced, and a skill the developer wrote themselves in the same directory is left alone.

## The picking the right skill story

The developer asks the agent why the build is slow. The agent's skill list shows `using-gradle` for operating and diagnosing builds and `authoring-gradle-builds` for changing them, each saying when to use the other. It loads `using-gradle`, runs the build with a scan once the developer agrees to publish one, and only when the fix means restructuring convention plugins does it load `authoring-gradle-builds` for that part.

## The build doctor story

Before a release, the developer asks for a health check of the build. The agent runs the doctor from `authoring-gradle-builds`. It reads the settings, convention plugins and build files against the best-practices corpus, runs two probes for what reading couldn't settle (whether configuration cache is reused, and what a `help` run configures), and reports a dozen findings, each with the practice it breaks and a proposed change. It changes nothing until the developer picks which to apply.

## The Gradle release story

A new Gradle release comes out. The maintainer has an agent follow the ingest skill: upgrade the wrapper, regenerate the best-practices corpus and review its drift, go through the release notes for anything the shipped skills say that's now wrong, fix those passages, bump each changed skill's version, and run the build's checks. The next server release ships skills and a corpus that match that Gradle version.
