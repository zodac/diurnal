# shellcheck shell=bash
# shellcheck disable=SC2154  # RUN_LABEL, REPO_ROOT and MVN_* are set by gate.sh and java.sh, JAVA_* by 00-java-files.sh
#
# java:pitest, the mutation tests. A step of its own, as they are the longest part of the Maven build by far (6m42s of 10m56s when they were
# still in java:mvn) and nothing uses their result: in java:mvn they only kept the ITs and java:e2e waiting.
#
# A `mvn clean install -Dall` by hand still includes them. java:mvn turns them off with -Dpitest-skip=true.

add_step java:pitest "PITest: mutation tests of the unit tests" "${JAVA_FILES[@]}"
ignores_lines java:pitest "${JAVA_INSIGNIFICANT[@]}"

PITEST_CONTAINER_NAME="diurnal-gate-pitest"

# Runs in the container. It has a build directory of its own there, as java:mvn cleans target/ while this runs. Nothing of it remains on the
# host, so the mutants that survived are printed: that is what a failure is about.
# shellcheck disable=SC2016  # expanded by the bash in the container, not here
PITEST_SCRIPT='
build_dir=/tmp/pitest-target
"${@}" "-Dbuild-directory=${build_dir}" && exit 0
rc=$?
report="${build_dir}/pit-reports/mutations.csv"
if [[ -f "${report}" ]]; then
    echo "Mutants that no test killed (file, class, mutator, method, line, status):"
    grep -E ",(SURVIVED|RUN_ERROR|MEMORY_ERROR)," "${report}" || echo "(none)"
fi
exit "${rc}"
'

sweep_pitest() {
    docker rm -f "${PITEST_CONTAINER_NAME}" >/dev/null 2>&1 || true
}

# It compiles the sources itself rather than waiting for java:mvn, which is the point of the step. Without a database, as no *IT is run, and
# without the linters and coverage, which are for java:mvn.
step_java_pitest() {
    local host_uid host_gid
    host_uid="$(id -u)"
    host_gid="$(id -g)"

    ensure_mvn_image
    sweep_pitest
    trap sweep_pitest EXIT
    docker run --rm --label "${RUN_LABEL}" --name "${PITEST_CONTAINER_NAME}" \
        -v "${REPO_ROOT}:${REPO_ROOT}" -w "${REPO_ROOT}" \
        -v "${HOME}:${HOME}" -e "HOME=${HOME}" \
        -u "${host_uid}:${host_gid}" \
        "${MVN_BUILD_IMAGE}" bash -c "${PITEST_SCRIPT}" pitest \
        mvn "${MVN_REPOSITORY_ARGS[@]}" test-compile org.pitest:pitest-maven:mutationCoverage \
        -Dtests -Dpitest-skip=false -Dcss.build.skip=true -Djacoco.skip=true
}
