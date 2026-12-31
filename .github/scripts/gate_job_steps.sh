#!/bin/bash
# ------------------------------------------------------------------------------
# Script Name:  gate_job_steps.sh
#
# Description:  Prints which steps of the gate one CI job must run. The release splits the gate over several jobs, and its `gate-steps` input
#               chooses steps for all of them. This prints the steps that are in both, separated by commas, or nothing.
#
#               The gate itself says what a name means (`java` is all of java:mvn, java:e2e...), so a new step can't be forgotten here.
#
# Usage:        .github/scripts/gate_job_steps.sh <requested> <job-steps>
#               .github/scripts/gate_job_steps.sh 'docker,java' 'java:mvn,java:e2e'     prints java:mvn,java:e2e
#
# Exit codes:   0 - success, including when nothing is in both
#               1 - an unknown step
#               2 - wrong arguments
# ------------------------------------------------------------------------------
set -euo pipefail
shopt -s inherit_errexit

if [[ "$#" -ne 2 ]]; then
    echo "Usage: $(basename "${0}") <requested> <job-steps>" >&2
    exit 2
fi

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"

# The steps that a selection stands for, one per line, sorted
steps_of() {
    local list
    list="$("${SCRIPT_DIR}/lint_and_tests.sh" --list "${1}")"
    sed -nE 's/^▶ +([a-z0-9:-]+): .*/\1/p' <<< "${list}" | sort
}

requested="$(steps_of "${1}")"
of_job="$(steps_of "${2}")"
comm -12 <(echo "${requested}") <(echo "${of_job}") | sed '/^$/d' | paste -sd, -
