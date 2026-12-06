# Skills stories

## The skill install story

Right after setting up the server, the developer tells their agent to install the Gradle skills. The agent calls `install_gradle_skills` with its own skills directory. From then on the server updates itself each time the client starts it, but the installed copies stay as they were, and nothing tells the developer to install them again, so they fall behind the server release by release. When the developer does ask again, the old copies, recognised by their author marker, are replaced, a skill that no longer ships is removed, and a skill the developer wrote themselves in the same directory is left alone.

## The picking the right skill story

The developer asks the agent why the build is slow. The agent's skill list shows `using-gradle` for operating and diagnosing builds and `authoring-gradle-builds` for changing them, each saying when to use the other. It loads `using-gradle`, runs the build with a scan once the developer agrees to publish one, and only when the fix means restructuring convention plugins does it load `authoring-gradle-builds` for that part.

## The build audit story

Before a release, the developer asks the agent to check the build against Gradle's best practices. They installed Gradle's skills alongside ours when the README suggested it, so the agent loads `gradle-best-practices`, reads the build against its catalog and reports the findings in order of impact. The developer picks three to apply. The biggest moves two modules onto a convention plugin, so the agent loads `authoring-gradle-builds` for that part and runs the build through the `gradle` tool to check it still configures. On a machine without Gradle's skills, the same request gets the agent's own review: it reads the build and looks up the practices it suspects in `gradle_docs`.

## The Gradle release story

A new Gradle release comes out, and Renovate merges the wrapper bump on its own, touching nothing in the skills. To bring the skills along, the maintainer has an agent follow the ingest skill: go through the release notes and upgrading guide for every release since the last ingest, list what the shipped skills say that's now wrong, fix those passages, bump each changed skill's version, and run the build's checks. The next server release ships skills that match that Gradle version. The skills point at the best-practices pages through `gradle_docs`, which reads them at the latest release, so the release needs nothing for them. When an ingest is put off, nothing flags it, and the skills fall a few releases behind the wrapper.

## The wrapper upgrade story

The developer asks the agent to move a project from Gradle 8.14 to the latest release, on Windows. From the listing it loads `authoring-gradle-builds`, which has it read the current version first and run `help --warning-mode all` on it through `gradle` before touching the wrapper. It reads the upgrading guides for the releases in between through `gradle_docs` and fixes the deprecations the run reported. Then it runs the `wrapper` task through `gradle` twice, with the new version and the distribution's checksum, which it takes from Gradle's published sums rather than from a file it downloaded. It builds on the new version and, loading `using-gradle`, triages what broke from the problems report. Nothing in it needed a POSIX shell, where Gradle's own wrapper-upgrade skill would only have printed its commands.

## The convention plugin afternoon

The developer asks the agent to move a ten-module build's repeated configuration into convention plugins and a version catalog. The project is still on Gradle 8.14. From the listing the agent loads `authoring-gradle-builds`, reads the wrapper's version first as the skill says, then the references on convention plugins and version catalogs. Where the skill describes something newer than 8.14, it reads that page through `gradle_docs`, which answers for 8.14, and writes what that version supports. After each module moves it runs the build through `gradle`. When a test breaks, the listing points it to `using-gradle`, and it triages the failure from `query_build` rather than the console. Late in the afternoon one module stops resolving with a variant mismatch, and the listing sends it to `advanced-gradle-dependencies`. Over the afternoon it loads three skills and about eight references, each when the work reached it.

Two things commonly go wrong in a sitting like this. The agent stays in the one skill it loaded first and reads a failure in the shell's console, because nothing at that moment sent it to the other skill. And the installed copies are older than the server, so a skill names a parameter the server has since changed, and the agent learns it from the error.
