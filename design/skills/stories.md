# Skills stories

## The skills that come with the server story

A developer adds the server to opencode and starts a session. The five Gradle skills are already in the agent's listing, under the server's name. They ask why a test fails, and the agent loads `gradle:using-gradle` and gets to work. Over the afternoon it loads two more. Nothing was installed.

Weeks later a release changes two of the skills. The developer does nothing: the agent has the new ones as soon as it's talking to the new server. What the skills say and what the tools do never drift apart, because both come from the same server.

Another developer does the same in Claude Code. In a session where Claude Code picks the skills up from the server, it asks before loading each one, and once the developer allows a skill it doesn't ask again until a release changes it. In a session where the server took too long to start, the tools are there but the server's skills aren't. This developer also has a nightly job that runs Claude Code from a script, which takes no skills from servers. They want the skills in all of these, so they install copies as well, as in the [skill install story](#the-skill-install-story).

## The leaving installed copies story

A developer who uses only opencode installed the skills months ago. A release then adds them to the server too and changes some of them, so opencode lists each skill twice and the copies are out of date. The first result of the session says the copies are older than the server's. Since the agent has the server's skills as well, it asks the developer whether to update the copies or remove them, and says what else might be using them. The developer says to remove them, and each skill is listed once from then on, with no copies to keep up. A skill they wrote themselves in the same directory is left alone.

Another developer runs opencode and Codex, which read the same directory. Asked the same thing, they have the copies updated, since Codex has no other way to get the skills, and hide the copies from opencode with a rule in its config. In Codex nothing changes: it has only the copies, and updates them when it's told they are older.

## The skill install story

Right after setting up the server, the developer tells their agent to install the Gradle skills. The agent calls `install_gradle_skills` with its own skills directory. From then on the server updates itself each time the client starts it, while the installed copies stay as they were. A few releases later, in the first session after a release that changed a skill, the agent runs the tests and the result ends with a note: the Gradle skills in that directory are older than the server's, and `install_gradle_skills` with that directory updates them. The agent calls it, unless the developer has said not to touch their skills, in which case it asks. The old copies, recognised by their author marker, are replaced, a skill that no longer ships is removed, and a skill the developer wrote themselves in the same directory is left alone. If the developer would rather not update yet, the note comes back once in each later session until they do.

## The picking the right skill story

The developer asks the agent why the build is slow. The agent's skill list shows `using-gradle` for operating and diagnosing builds and `authoring-gradle-builds` for changing them, each saying when to use the other. It loads `using-gradle`, runs the build with a scan once the developer agrees to publish one, and only when the fix means restructuring convention plugins does it load `authoring-gradle-builds` for that part.

## The build audit story

Before a release, the developer asks the agent to check the build against Gradle's best practices. They installed Gradle's skills alongside ours when the README suggested it, so the agent loads `gradle-best-practices`, reads the build against its catalog and reports the findings in order of impact. The developer picks three to apply. The biggest moves two modules onto a convention plugin, so the agent loads `authoring-gradle-builds` for that part and runs the build through the `gradle` tool to check it still configures. On a machine without Gradle's skills, the same request gets the agent's own review: it reads the build and looks up the practices it suspects in `gradle_docs`.

## The Gradle release story

A new Gradle minor release comes out, and Renovate opens its wrapper bump. The build sees the wrapper on a minor the skills were never ingested for and fails, so the pull request doesn't merge itself, and Renovate assigns it to the maintainer. The failure names the releases waiting and what an ingest does. The maintainer has an agent go through the release notes and upgrading guide for each of them, list what the shipped skills say that's now wrong, fix those passages, bump each changed skill's version, record the new minor as ingested, and run the build's checks. Once that lands on main, Renovate brings its pull request up to date, the build passes, and the bump merges itself. The next server release ships skills that match that Gradle version. Patch releases need no ingest and merge on their own as before. The skills point at the best-practices pages through `gradle_docs`, which reads them at the latest release, so the release needs nothing for them. While an ingest is put off, the minor bump stays open and failing, and Renovate offers no patches of the release the wrapper is still on, since it only offers the newest version.

## The wrapper upgrade story

The developer asks the agent to move a project from Gradle 8.14 to the latest release, on Windows. From the listing it loads `authoring-gradle-builds`, which has it read the current version first and run `help --warning-mode all` on it through `gradle` before touching the wrapper. It reads the upgrading guides for the releases in between through `gradle_docs` and fixes the deprecations the run reported. Then it runs the `wrapper` task through `gradle` twice, with the new version and the distribution's checksum, which it takes from Gradle's published sums rather than from a file it downloaded. It builds on the new version and, loading `using-gradle`, triages what broke from the problems report. Nothing in it needed a POSIX shell, where Gradle's own wrapper-upgrade skill would only have printed its commands.

## The convention plugin afternoon

The developer asks the agent to move a ten-module build's repeated configuration into convention plugins and a version catalog. The project is still on Gradle 8.14. From the listing the agent loads `authoring-gradle-builds`, reads the wrapper's version first as the skill says, then the references on convention plugins and version catalogs. Where the skill describes something newer than 8.14, it reads that page through `gradle_docs`, which answers for 8.14, and writes what that version supports. After each module moves it runs the build through `gradle`. When a test breaks, the listing points it to `using-gradle`, and it triages the failure from `query_build` rather than the console. Late in the afternoon one module stops resolving with a variant mismatch, and the listing sends it to `advanced-gradle-dependencies`. Over the afternoon it loads three skills and about eight references, each when the work reached it.

Two things commonly go wrong in a sitting like this. The agent stays in the one skill it loaded first and reads a failure in the shell's console, because nothing at that moment sent it to the other skill. And the developer put off updating the installed copies when the session's first result said they were older than the server's, so a skill names a parameter the server has since changed, and the agent learns it from the error.
