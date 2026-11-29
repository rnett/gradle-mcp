# Releasing

How to ship a version of gradle-mcp. It's written for an agent the user has told to "do a release", and a person can follow it too. A release is two version commits on GitHub's `main`, one run of the `Release` workflow (`.github/workflows/release.yaml`), and publishing the draft GitHub release that run creates.

Copy this checklist into your notes and tick it off as you go:

```
- [ ] 1. Authority understood
- [ ] 2. Time window checked
- [ ] 3. Prep commit pushed
- [ ] 4. Workflow dispatched and passed
- [ ] 5. (only on a failure) Stopped and reported
- [ ] 6. Notes written, target checked, release published
- [ ] 7. Snapshot bump pushed, worktree removed
- [ ] 8. Reported
```

## 1. Authority

The user asking for a release is their instruction to make and push the two version commits, dispatch the workflow and publish the GitHub release. Nothing else is pushed. Dispatching publishes to Maven Central, and that can't be undone: a version can't be published twice.

The release is cut from `origin/main`. Local commits that haven't been pushed stay local and aren't in the release. Commits are signed as usual (`git commit -S`) and carry no co-author trailers.

## 2. When

If it's Monday to Friday between 01:00 and 17:00 local time, stop before doing anything and tell the user why. The user's global pre-push guard refuses weekday commits timestamped 02:00 to 16:59, and its fix (the `fix_commit_times` skill) needs the user to review the new times. A release takes about half an hour, and a bump refused after the publish would leave `main` on the release version.

## 3. Prep commit

Work in a scratch worktree on `origin/main`, so the user's local checkout is never touched (`.worktrees/` is already ignored):

```
git fetch origin
git worktree add --detach .worktrees/release origin/main
```

The release version is `version.txt` without `-SNAPSHOT` (`0.0.17-SNAPSHOT` releases as `0.0.17`), unless the user named another version. Patch is the default; a minor or major release happens only when the user names the version. In the worktree, write the version to `version.txt`, then:

```
git commit -S -am "Prep release <v>"
git push origin HEAD:main
```

If the push is rejected because `origin/main` moved, `git fetch origin`, `git rebase origin/main`, and push again.

## 4. Run

```
gh workflow run release.yaml --ref main
```

Then find the run that dispatch created: the newest `release.yaml` run created after the dispatch, from `gh run list --workflow release.yaml --json databaseId,createdAt,headSha,url`. It can take a few seconds to appear, so check `createdAt` against the time you dispatched; `--limit 1` straight away can still return the previous run.

Watch it in the background with `gh run watch <id> --exit-status`. A run takes about 7 to 11 minutes. The jobs run in order: `ci` (the build's `check`), then the docs deployed as `latest`, then Maven Central, then a draft GitHub release targeted at the commit the run built. The run builds whatever `main`'s HEAD was at dispatch, so a Renovate merge that lands just before it simply ships in the release.

## 5. If the run fails, stop and wait for the user's instructions

This is the user's rule: "surface any release workflow failure to the user and wait for instructions if it happens". Don't re-run the run or dispatch a new one. Report:

- the failed job and step, with the relevant lines of `gh run view <id> --log-failed` quoted;
- what has already gone out, going by which jobs passed (docs deployed as `latest`? published to Maven Central?);
- that `main` is left on the release version and `.worktrees/release` is still in place.

Any other check that fails on the way, such as the target check in step 6, gets the same stop.

## 6. Notes and publish

Write the title and notes yourself. The generated body, a list of Renovate PRs, is replaced entirely; the user's words are "do not use the defaults and make it human oriented, human readable, and not AI slop - see existing releases for examples".

Before writing, read the last few releases with `gh release view <tag>` and match them. The plain ones (0.0.12, 0.0.13, 0.0.14, 0.0.16) are the voice to follow. The longer ones (0.0.10, 0.0.11) show the structure a big release needs, but not their phrasing.

Work out what changed from `git log <previous tag>..<run's headSha>`, reading a commit's body or diff where its subject doesn't say what a user would notice. Then:

- **Title:** `<v> - <what the release is about, in a few words>`, like "0.0.13 - Restore JVM 21 compatability" or "0.0.16 - Small fixes and dependency updates".
- **Body:** under `## What's Changed`, sized to the release. One or two plain sentences when there's one thing (0.0.12, 0.0.13), a short bullet per change for a handful (0.0.14), headed sections only for a big release (0.0.10, 0.0.11).
- Each item says what someone using the server notices: a tool or skill by name, what it now does, or what no longer breaks. It links the issue it fixes. Commit subjects and internal refactors nobody would notice stay out.
- Dependency updates get one line naming only what users care about, mainly the Gradle version the Tooling API now supports.
- Breaking changes, such as a renamed or removed tool or a changed default, are called out. External contributors are thanked by handle, with their PR.
- The last line is `**Full Changelog**: https://github.com/rnett/gradle-mcp/compare/<previous>...<v>`, as in every recent release.
- Write plainly, the way the user does: no hype adjectives ("richer", "smarter", "seamless"), no bullets that open with a bold label and a colon, no em-dashes, and no closing line about what the release means.

0.0.14's body, for the shape of a small release:

```
## What's Changed

 * Fixed https://github.com/rnett/gradle-mcp/issues/239
 * Restructured shipped skills, adding `authoring-gradle-builds` and `advanced-gradle-dependencies`.


**Full Changelog**: https://github.com/rnett/gradle-mcp/compare/0.0.13...0.0.14
```

Write the notes to a temporary file outside the repo. Check that `gh release view <v> --json targetCommitish` shows the run's `headSha`; if it doesn't, stop as in step 5, because publishing cuts the `<v>` tag on that target. Then publish:

```
gh release edit <v> --title "<title>" --notes-file <tmp> --draft=false
```

## 7. Bump

In the worktree:

```
git fetch origin
git checkout --detach origin/main
```

Set `version.txt` to the next patch snapshot (`0.0.17` → `0.0.18-SNAPSHOT`), then:

```
git commit -S -am "Bump to next snapshot"
git push origin HEAD:main
```

From the repository root, `git worktree remove .worktrees/release`. The next CI run on `main` publishes snapshots and snapshot docs again.

## 8. Report

Give the version, the release and run URLs, the commit the tag is on, and any commits on local `main` that aren't on `origin/main`, since those aren't in the release. Don't wait for Maven Central's search to list the version. Nothing else needs a per-release edit: the jbang catalog and the install snippets resolve `:+`, and the project isn't in the MCP registry.
