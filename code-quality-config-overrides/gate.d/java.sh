# shellcheck shell=bash
# shellcheck disable=SC2154  # REPO_ROOT, HOST_USER and RUN_LABEL are set by gate.sh, JAVA_FILES and JAVA_INSIGNIFICANT by 00-java-files.sh
#
# The JVM gate, instead of the shared java step. Five steps, which `java` runs together:
#
#   java:mvn     `mvn clean install -Dall`: unit tests, every *IT, and the lint suite that parent-pom sets up, without PITest. Drives the CSS build
#                (Node) and packages the fast-jar that java:e2e boots. In an image of its own, not on the host's toolchain
#   java:e2e     The Playwright UI suite, against that jar. Doesn't build anything
#   java:smoke   The deployment-smoke suite, against the real production image: its own stack, database and port
#   java:pitest  The mutation tests: see pitest.sh
#   java:qodana  Whole-program analysis: see qodana.sh
#
# Only java:e2e needs another one. The rest share nothing, so they run at the same time.

add_step java:mvn "Maven: unit and integration tests, and lints" "${JAVA_FILES[@]}"
add_step java:e2e "Playwright UI tests, against the jar of java:mvn" "${JAVA_FILES[@]}"
add_step java:smoke "Deployment tests, against the production image" "${JAVA_FILES[@]}"
runs_after java:e2e java:mvn
ignores_lines java:mvn "${JAVA_INSIGNIFICANT[@]}"
ignores_lines java:e2e "${JAVA_INSIGNIFICANT[@]}"
ignores_lines java:smoke "${JAVA_INSIGNIFICANT[@]}"

E2E_HTTP_PORT="${E2E_HTTP_PORT:-8081}"
SMOKE_HTTP_PORT="${SMOKE_HTTP_PORT:-8082}"

# The dev database, which java:mvn and java:e2e use as well. A compose project of its own, so that it never meets a production stack
DEV_DB_PORT="${DEV_DB_PORT:-5432}"
DEV_DB_PROJECT="diurnal-dev"
DEV_DB_NETWORK="${DEV_DB_PROJECT}_default"
DEV_DB_SERVICE="diurnal-db-dev"

# Fixed names, so that a run can remove what a killed one left behind
MVN_BUILD_IMAGE="local/diurnal-mvn:latest"
MVN_CONTAINER_NAME="diurnal-gate-mvn"
# java:mvn and java:pitest may resolve the same artifact at the same time, so they lock the local repository with files: Maven's own locks are
# only for the threads of one process. The path is named as an unmapped UID has no home directory (see build_mvn_docker_cmd)
MVN_REPOSITORY_ARGS=("-Dmaven.repo.local=${HOME}/.m2/repository" -Daether.syncContext.named.factory=file-lock
    -Daether.syncContext.named.nameMapper=file-gav)
# Only for its `docker` command, with which the POM starts the database. The JDK, Maven and Node are those of the Dockerfile
MVN_DOCKER_CLI_IMAGE="docker:29.10.2-cli"

# Only analysed when a workflow asks for it, with the address and token of the server
SONARQUBE_ANALYSIS="${SONARQUBE_ANALYSIS:-false}"
SONARQUBE_HOST_URL="${SONARQUBE_HOST_URL:-}"
SONARQUBE_PAT="${SONARQUBE_PAT:-}"
SONAR_CONFIG_FILE="code-quality-config-overrides/sonar.properties"

# ── Before starting ───────────────────────────────────────────────────────────

# ── Preflight: is the port every *IT needs actually free? ─────────────────────
# EVERY `*IT` in the Maven gate boots Quarkus on ${E2E_HTTP_PORT}, so anything already listening there
# makes ALL of them fail with "Port already bound" — dozens of identical boot stack traces that never
# mention the port, buried under a generic "There are test failures". The usual holder is a `quarkus:dev`
# left running by scripts/dev-up.sh. Checking once, up front, turns that into a single actionable line.
#
# Reads /proc/net/tcp(6) directly (state 0A = LISTEN) rather than using lsof: it lists every listening
# socket regardless of owner, so it also sees a root- or docker-proxy-held port that an unprivileged lsof
# would miss. Same probe as scripts/dev-teardown.sh, for the same reason.
assert_test_port_free() {
    local port_hex
    port_hex="$(printf ':%04X' "${E2E_HTTP_PORT}")"

    if ! awk -v p="${port_hex}" '$2 ~ p"$" && $4=="0A" {f=1} END{exit !f}' \
            /proc/net/tcp /proc/net/tcp6 2>/dev/null; then
        return 0
    fi

    echo "❌ Port ${E2E_HTTP_PORT} is already in use, and every *IT needs it to boot Quarkus."
    echo "   Without this check the whole gate fails with dozens of 'Port already bound' stack traces."
    echo "   A dev server is the usual cause - stop it with: scripts/dev-teardown.sh"
    echo "   (or re-run with E2E_HTTP_PORT set to a free port)."
    return 1
}

# ── Preflight: is the dev/IT database port usable? ───────────────────────────
# The Maven and E2E tiers both stand the dev database up on ${DEV_DB_PORT}. If something ELSE already
# holds that port, compose cannot publish it and every *IT fails to boot - dozens of connection stack
# traces for what is one occupied port. Our OWN database already being up is fine and expected: compose
# reuses it, which is what makes a re-run fast.
assert_dev_db_port_free() {
    local port_hex
    port_hex="$(printf ':%04X' "${DEV_DB_PORT}")"

    if ! awk -v p="${port_hex}" '$2 ~ p"$" && $4=="0A" {f=1} END{exit !f}' \
            /proc/net/tcp /proc/net/tcp6 2>/dev/null; then
        return 0
    fi

    # Listening - but ours? A container in our own compose project is the expected case, not a clash.
    local ours=""
    ours="$(docker compose -p "${DEV_DB_PROJECT}" -f "${REPO_ROOT}/docker-compose.dev.yml" ps -q diurnal-db-dev 2>/dev/null || true)"
    if [[ -n "${ours}" ]]; then
        return 0
    fi

    echo "❌ Port ${DEV_DB_PORT} is in use by something this gate did not start, and the Maven and E2E tiers need it for the test database."
    echo "   Cancelling before the build rather than after every *IT has failed to connect."
    echo "   Usual causes: a local PostgreSQL service, a production 'docker compose up' stack, or a dev DB"
    echo "   started before this project namespaced its own (${DEV_DB_PROJECT})."
    echo "   Stop it with scripts/dev-teardown.sh, or re-run with DEV_DB_PORT set to a free port."
    return 1
}

# ── Preflight: is there a fast-jar for the E2E tier to boot? ──────────────────
# Only reachable when `java:e2e` was selected WITHOUT `java:mvn`: the E2E tier deliberately does not
# build anything, it boots the jar the Maven tier packaged. Run on its own after a `mvn clean` (or on a
# fresh clone) there is nothing to boot, and run-e2e.sh discovers that only after standing its database
# up. Say so here instead, and name the two ways out.
assert_fast_jar_present() {
    [[ -f "${REPO_ROOT}/target/quarkus-app/quarkus-run.jar" ]] && return 0

    echo "❌ No packaged application at target/quarkus-app, and the E2E tier boots it rather than building it."
    echo "   Run '.github/scripts/lint_and_tests.sh java:mvn,java:e2e' to package it first, or 'mvn package' by hand."
    return 1
}

# ── Maven ─────────────────────────────────────────────────────────────────────

# The toolchain: the JDK, Maven and Node that the Dockerfile pins, in one image. Nothing is built again until one of them moves
ensure_mvn_image() {
    local jdk maven node
    jdk="$(project_image eclipse-temurin)"
    maven="$(project_image maven)"
    node="$(project_image node -trixie)" # Debian, as Playwright and the CSS build need glibc
    build_output=$(
        docker build -t "${MVN_BUILD_IMAGE}" - 2>&1 <<EOF
FROM ${jdk} AS jdk
FROM ${maven} AS maven
FROM ${MVN_DOCKER_CLI_IMAGE} AS dockercli
FROM ${node}
COPY --from=jdk       /opt/java/openjdk /opt/java/openjdk
COPY --from=maven     /usr/share/maven  /opt/maven
COPY --from=dockercli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=dockercli /usr/local/libexec/docker/cli-plugins /usr/local/libexec/docker/cli-plugins
ENV JAVA_HOME=/opt/java/openjdk
ENV MAVEN_HOME=/opt/maven
ENV PATH=/opt/java/openjdk/bin:/opt/maven/bin:/usr/local/bin:\${PATH}
EOF
    )
    local rc=$?
    if [[ "${rc}" -ne 0 ]]; then
        echo "❌ Maven toolchain image build failed"
        echo "${build_output}"
        return 1
    fi
}

# Pre-flight reachability check for the SonarQube server, hit with the SAME host/token the
# sonar-maven-plugin itself would use (SONARQUBE_HOST_URL / SONARQUBE_PAT). step_java_mvn calls this BEFORE
# deciding whether to append -Dsonarqube: if the server doesn't answer (down, unreachable, any non-200 —
# including the 502 that prompted this check), the analysis is skipped for this run entirely rather than
# letting a bootstrap failure fail the whole gate. If the server IS reachable but the analysis itself
# then fails for some other reason (bad token, quality-gate failure, ...), that still fails the build
# normally — this only gates whether the analysis is attempted at all.
#
# The token goes as a bearer token: SonarQube's public address refuses passwords, which are sent as basic auth.
sonarqube_reachable() {
    local http_code
    http_code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 \
        -H "Authorization: Bearer ${SONARQUBE_PAT}" \
        "${SONARQUBE_HOST_URL%/}/api/server/version" 2>/dev/null) || return 1
    [[ "${http_code}" == "200" ]]
}

# Prints this project's SonarQube analysis properties (SONAR_CONFIG_FILE) as one `-Dkey=value` per line,
# for step_java_mvn to append to the same `mvn` the analysis runs in. The SonarScanner for Maven reads only
# Maven properties and ignores a `sonar-project.properties` entirely, so an external file has to be
# handed over explicitly - the same arrangement grype (-c) and Qodana (--config) already use, keeping the
# rule exclusions in a documented file rather than buried in the pom.
#
# Emitting one arg per LINE (rather than echoing them space-separated) is what keeps a value containing
# spaces or a glob intact: step_java_mvn reads this with `mapfile`, so nothing is word-split or expanded. The
# file is OPTIONAL - a project needing no overrides simply has none, and this prints nothing.
sonar_property_args() {
    [[ -f "${SONAR_CONFIG_FILE}" ]] || return 0

    local line
    while IFS= read -r line || [[ -n "${line}" ]]; do
        line="${line#"${line%%[![:space:]]*}"}"    # strip leading whitespace
        [[ -z "${line}" || "${line}" == '#'* ]] && continue
        printf -- '-D%s\n' "${line}"
    done < "${SONAR_CONFIG_FILE}"
}

# The argv that runs `mvn` inside MVN_BUILD_IMAGE, populated into MVN_DOCKER_RUN. Four of these flags are
# load-bearing and none is decoration:
#
#   --network <db>    the container joins the IT database's own compose network and reaches it by SERVICE
#                     NAME (DB_HOST), rather than through its published port. That is what avoids
#                     --network host, which is Linux-only and would make the gate unrunnable on Docker
#                     Desktop. The database's port stays bound to 127.0.0.1 for host-side callers, so no
#                     hardening is given up to get here. :8081 is now container-internal, which also stops
#                     the Maven tier contending with the host-side e2e/smoke tiers for it.
#   docker.sock       the POM runs `docker compose up` for the IT database itself; without the socket (and
#                     --group-add for its group, since we run as the host UID) that exec fails.
#   same-path mount   the repo is mounted AT ITS HOST PATH so target/ paths match on both sides - the e2e
#                     tier (whose JVM gets the same mount) consumes the fast-jar this tier packages.
#   maven.repo.local  an unmapped UID has no passwd entry, so the JVM cannot resolve user.home and Maven
#                     silently picks the wrong local repository - every artifact then "has not been
#                     downloaded" and even the parent POM fails to resolve. Naming the path sidesteps it.
build_mvn_docker_cmd() {
    local socket_gid host_uid host_gid
    socket_gid="$(stat -c '%g' /var/run/docker.sock 2>/dev/null || true)"
    host_uid="$(id -u)"
    host_gid="$(id -g)"

    MVN_DOCKER_RUN=(docker run --rm --label "${RUN_LABEL}" --name "${MVN_CONTAINER_NAME}" --network "${DEV_DB_NETWORK}"
        -v /var/run/docker.sock:/var/run/docker.sock
        -v "${REPO_ROOT}:${REPO_ROOT}" -w "${REPO_ROOT}"
        -v "${HOME}:${HOME}" -e "HOME=${HOME}"
        -e "DB_HOST=${DEV_DB_SERVICE}"
        -e "PMD_JAVA_DISABLE_AUX_CLASSPATH_WARNINGS=true"
        -u "${host_uid}:${host_gid}")
    # PMD_JAVA_DISABLE_AUX_CLASSPATH_WARNINGS: PMD (7.27+) warns on every build that the aux classpath
    # maven-pmd-plugin hands it carries no lib/jrt-fs.jar, so it falls back to the JDK running it - which here
    # IS the JDK the code targets, so the fallback is correct and the
    # warning is noise. The plugin has no setting to add jrt-fs.jar, and PMD reads this switch ONLY from the
    # environment, so no pom can turn it off; it is set wherever Maven runs the linters.
    [[ -n "${socket_gid}" ]] && MVN_DOCKER_RUN+=(--group-add "${socket_gid}")

    # The SonarQube analysis runs INSIDE this container - it is a goal of the same `mvn ... -Dsonarqube`
    # invocation, bound to the `install` phase, so it is the LAST thing the build does. The parent POM
    # resolves its two credentials straight from the environment (`<sonar.host.url>${env.SONARQUBE_HOST_URL}`,
    # `<sonar.token>${env.SONARQUBE_PAT}`), which stopped being the host's environment the moment mvn was
    # containerised: unforwarded, both resolve to nothing and the analysis fails after the whole build has
    # already passed. The host-side reachability pre-flight cannot catch it - that curl runs out here, where
    # the variables do exist.
    #
    # Forwarded by NAME (`-e VAR`, which takes the value from this shell) rather than as `-e VAR=value`: the
    # token would otherwise sit in the container's argv, readable by `ps` and by `docker inspect`. Only when
    # set, so a local run - where SONARQUBE_ANALYSIS is false and there are no credentials - adds neither.
    [[ -n "${SONARQUBE_HOST_URL}" ]] && MVN_DOCKER_RUN+=(-e SONARQUBE_HOST_URL)
    [[ -n "${SONARQUBE_PAT}" ]] && MVN_DOCKER_RUN+=(-e SONARQUBE_PAT)

    MVN_DOCKER_RUN+=("${MVN_BUILD_IMAGE}" mvn "${MVN_REPOSITORY_ARGS[@]}" -Ddb.lifecycle.skip=true)
}

# Starts the database, and with it DEV_DB_NETWORK, before the Maven container that joins it. The POM can't do so itself here: it runs inside
# that container, hence -Ddb.lifecycle.skip=true. A `mvn -Dall` by hand still manages its own database.
ensure_test_db() {
    local output
    if ! output=$(docker compose -p "${DEV_DB_PROJECT}" -f "${REPO_ROOT}/docker-compose.dev.yml" \
            up -d --wait "${DEV_DB_SERVICE}" 2>&1); then
        echo "❌ Could not start the IT database (${DEV_DB_SERVICE})"
        echo "${output}"
        return 1
    fi
}

# Removes the Maven container of a run that was stopped, then the database. The container first, as it holds the database's network open
sweep_mvn() {
    docker rm -f "${MVN_CONTAINER_NAME}" >/dev/null 2>&1 || true
    docker compose -p "${DEV_DB_PROJECT}" -f "${REPO_ROOT}/docker-compose.dev.yml" rm -sf "${DEV_DB_SERVICE}" >/dev/null 2>&1 || true
}

step_java_mvn() {
    local release_version
    local -a mvn_args=(clean install -Dall -Dpitest-skip=true) sonar_args=()
    MVN_DOCKER_RUN=()
    assert_test_port_free
    assert_dev_db_port_free

    if [[ "${SONARQUBE_ANALYSIS}" == "true" ]]; then
        if sonarqube_reachable; then
            mapfile -t sonar_args < <(sonar_property_args || true)
            mvn_args+=(-Dsonarqube "${sonar_args[@]}")
            # The scanner's default is the pom's <version>, which on master is always the -SNAPSHOT of the NEXT release: every issue would be
            # filed under a version that was never released. VERSION is the one being released (see ReleaseVersion.java). A -D wins over the pom.
            release_version="$(tr -d '[:space:]' < VERSION)"
            [[ -z "${release_version}" ]] || mvn_args+=("-Dsonar.projectVersion=${release_version}")
        else
            echo "⚠️  SonarQube at ${SONARQUBE_HOST_URL} is unreachable: this run has no analysis"
        fi
    fi

    ensure_mvn_image
    # For the CSS build, on a fresh checkout. An existing one is left alone, as the developer's own tools use it too
    if [[ ! -d frontend/node_modules ]]; then
        docker run --rm --label "${RUN_LABEL}" -u "${HOST_USER}" -e HOME=/tmp -v "${REPO_ROOT}/frontend:/frontend" -w /frontend \
            "${MVN_BUILD_IMAGE}" npm ci --no-audit --no-fund
    fi
    sweep_mvn
    # Also when the gate is stopped: the database must never stay behind
    trap sweep_mvn EXIT
    ensure_test_db
    build_mvn_docker_cmd
    echo "mvn ${mvn_args[*]}"
    "${MVN_DOCKER_RUN[@]}" "${mvn_args[@]}"
}

# ── The suites against a running application ──────────────────────────────────

step_java_e2e() {
    local jdk
    assert_test_port_free
    assert_dev_db_port_free
    assert_fast_jar_present
    jdk="$(project_image eclipse-temurin)"
    # The JDK that compiled the jar, as an older one on the host exits without a word
    E2E_JAVA_IMAGE="${jdk}" PLAYWRIGHT_IN_DOCKER=true tests/run-e2e.sh "${E2E_HTTP_PORT}" "${REPO_ROOT}/target" "${REPO_ROOT}"
}

step_java_smoke() {
    PLAYWRIGHT_IN_DOCKER=true tests/run-smoke.sh "${SMOKE_HTTP_PORT}" "${REPO_ROOT}"
}
