# How the agent tooling is wired

Everything under `.claude/` is checked in except `scheduled_tasks.lock` (if it exists).

| Path                            | What it is                                                                                                                                                                                                                      |
|---------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `.claude/settings.json`         | **Project settings — the file that makes the rest work.** Registers every hook below and holds the shared permission allow/deny list. A script in `.claude/hooks/` is NOT auto-discovered; without its entry here it never runs |
| `.claude/settings.local.json`   | Personal overrides, gitignored. Keep machine-specific paths here; anything the whole project wants belongs in `settings.json`, which survives a fresh clone                                                                     |
| `.claude/hooks/*.sh`            | The `PreToolUse` guards. Each exits `2` to block with its reason on stderr; `RELEASE_NOTES.md`/`VERSION` ask instead                                                                                                            |
| `.claude/hooks/tests/`          | Their behaviour tests — the gate's `hooks` step, and  `ai-sandbox/image/final/setup.sh` at session start                                                                                                                        |
| `.claude/skills/`               | The six skills, each with a `references/` folder for the parts only some tasks need                                                                                                                                             |
| `.claude/agents/gate-runner.md` | Subagent that runs a gate step and returns only the triaged verdict - use it for the ~10-minute `java` step so its output stays out of the conversation                                                                         |
| `.claude/commands/precommit.md` | `/precommit` - scopes the gate to the diff, checks the docs kept up, proposes a message. It does NOT commit                                                                                                                     |
| `.claude/*.md`                  | This file and the deep-reference docs                                                                                                                                                                                           |

**Adding or changing a guard means updating `.claude/hooks/tests/run-hook-tests.sh` in the same change.** Each
guard draws a deliberately narrow line — block an edit to an EXISTING migration but not the creation of the next
one, block `docker-compose up` but not `-f docker-compose.dev.yml`, block a command that RUNS `mvn -Dall` but not
prose that quotes it — and every one of those distinctions is a silent regression waiting to happen.

Those tests run in **two places, covering different failures**, because a guard fails silently either way:

- **The `hooks` step** (the gate, and so `.hooks/pre-commit`) invokes the guards directly, which tests their
  LOGIC. It is what stops a broken guard being committed. It cannot see whether they are wired up at all.
- **`ai-sandbox/image/final/setup.sh`** runs them at session start, in the environment that will actually run
  them, which is the half the gate cannot reach: an unregistered `settings.json`, a missing `jq`, a lost `+x` bit.
  A guard that is never invoked blocks nothing and says nothing.

**The guards judge a command SEGMENT, not the whole line.** A bare mention is not enough to block on — `cat
VERSION`, `grep -n 2.0 RELEASE_NOTES.md` and `sed -i 's|VERSION|x|' Foo.java` all pass, and so does reading or
globbing an applied migration. What blocks is a protected path sharing a segment (split on `;`, `&&`, `||`,
newline) with something that WRITES: one of `sed -i`/`tee`/`cp`/`mv`/`rm`/`truncate`/`dd`/`patch`/`shred`/
`sponge`/`install`/`ln`/`chmod`/`touch`, or a `>`/`>>` onto the path itself. That still over-blocks when the
path is only *data* — a test fixture quoting `rm VERSION` is refused even though it writes nothing — which is
the intended direction for a guard; use the `Write`/`Edit` tools for that file instead.

## Directory-scoped `CLAUDE.md`

`frontend/` and `tests/` carry their own `CLAUDE.md`, loaded only when a file in that tree is touched — the cheap
way to put a rule where it is needed without paying for it in every session.

**They must NOT go under `src/main/resources/`.** Anything there is packaged into the jar, and Quarkus registers
every file under `templates/` as a Qute template — so a `CLAUDE.md` there is PARSED, and fails the build on the
first `{word` it meets (`Parser error in template [CLAUDE.md:11]: empty expression found`). This was tried and
reverted; the migration and template rules live in the `db`/`ui` skills and this file's Hard rules instead.

## `.hooks/` is something else entirely — the GIT hooks

Not to be confused with `.claude/hooks/`. Installed by `.hooks/install_hooks.sh`, and both matter before a commit:

- **`commit-msg`** requires `[Category] Text` on **EVERY non-empty line**, not just the subject.
- **`pre-commit`** runs the whole auto-detected gate, so creating a commit takes as long as
  the gate does (~10 minutes) and can fail. It is deliberately pre-commit rather than pre-push — see the comment
  in the script for the SSH-timeout reason, and do not move it.
