# shellcheck shell=bash

# They read the real tree too, so more than the guards' own files can break them
add_step hooks "The tests of the Claude Code guards" '.claude/hooks/*' 'src/main/resources/db/migration/*' VERSION RELEASE_NOTES.md

# These call the guards directly. That .claude/settings.json registers them is checked by the sandbox, at the start of a session. A guard whose
# pattern no longer matches doesn't fail: it just stops guarding, and nothing else would notice.
step_hooks() {
    .claude/hooks/tests/run-hook-tests.sh
}
