# shellcheck shell=bash
# shellcheck disable=SC2154  # REPO_ROOT is set by gate.sh, JAVA_FILES and JAVA_INSIGNIFICANT by 00-java-files.sh

add_step perf "k6: start-up and load, against the production image" "${JAVA_FILES[@]}" 'tests/perf/*' tests/run-perf.sh tests/docker-compose.perf.yml
ignores_lines perf "${JAVA_INSIGNIFICANT[@]}"
# It measures the application, so anything beside it would be in the results
runs_alone perf

step_perf() {
    tests/run-perf.sh "${PERF_HTTP_PORT:-8083}" "${REPO_ROOT}"
}
