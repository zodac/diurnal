# shellcheck shell=bash
# shellcheck disable=SC2154  # REPO_ROOT and RUN_LABEL are set by gate.sh, JAVA_FILES and JAVA_INSIGNIFICANT by 00-java-files.sh
#
# java:qodana, the one analysis that sees the whole project at once.

add_step java:qodana "Qodana: whole-program analysis" "${JAVA_FILES[@]}"
ignores_lines java:qodana "${JAVA_INSIGNIFICANT[@]}"

QODANA_CONFIG_FILE="code-quality-config-overrides/qodana.yaml"
QODANA_WORK_DIR="${REPO_ROOT}/.qodana"
QODANA_CONFIG_DIR="${REPO_ROOT}/code-quality-config/java/qodana"
QODANA_OVERRIDES_DIR="${QODANA_CONFIG_DIR}/overrides"
QODANA_PROFILE_FILE="${QODANA_CONFIG_DIR}/profiles/java.yaml"
QODANA_IDEA_DIR="${QODANA_WORK_DIR}/idea-config"

# The mirror the scan's Maven resolves through. NOT Maven Central, and not a choice this script makes -
# it is baked into the linter image, and is named in every `.lastUpdated` marker the scan leaves behind
# (`https\://cache-redirector.jetbrains.com/maven-central/.error=`), which is where this was read from.
QODANA_MAVEN_MIRROR="https://cache-redirector.jetbrains.com/maven-central"

# An artifact that has been on Central for years and must therefore be on any working mirror. Used only to
# tell "our artifact is missing" apart from "this URL is no longer the mirror, or the network is down" -
# see the fail-open below.
QODANA_MIRROR_CONTROL="junit/junit/4.13.2/junit-4.13.2.pom"

# Fails the run in seconds when the scan could not possibly succeed, instead of after ~6 minutes of it
# analysing a project with no classpath.
#
# EVERYTHING hangs off the parent POM: without it Maven cannot build an effective POM, so the module has
# no dependencies, so nothing on the classpath resolves, so no annotated code looks reachable. Measured on
# 2026-08-21, when net.zodac:parent-pom:1.1.0 was 200 on Central and 404 on the mirror: 3,984 findings,
# 2,003 of them `unused` on ordinary @Test methods, every one false, and no error anywhere.
#
# The local repositories are checked FIRST and the network only if both miss, which is what keeps this
# honest: qodana_prepare seeds ~/.m2's `net.zodac` artifacts into the scan's repository, so a parent the
# mirror has never heard of is perfectly fine as long as it is on this machine - and failing on a 404 for
# an artifact the scan is never going to ask for would be a false alarm.
#
# It FAILS OPEN on anything that is not a clear 404 for our artifact: a SNAPSHOT parent (never mirrored,
# resolved locally by definition), no curl, a timeout, or a control probe that also fails - the last one
# meaning the mirror moved or the network is down, neither of which is this project's problem to report.
# The cost of a false negative is the old behaviour (qodana_resolution_guard still catches it after the
# scan); the cost of a false positive is a red build nobody can act on.
# The parent POM's path inside a Maven repository, derived from this project's own pom.xml, or empty when
# there is no parent to find one for. Shared by the two guards that care about it, since they ask the same
# question of different places - one of the mirror before the scan, one of the marker files after it.
qodana_parent_pom_path() {
    local parent group artifact version
    parent="$(awk '/<parent>/{inside=1} inside{print} /<\/parent>/{inside=0}' pom.xml 2>/dev/null || true)"
    group="$(sed -n 's:.*<groupId>\(.*\)</groupId>.*:\1:p' <<< "${parent}" | head -1 || true)"
    artifact="$(sed -n 's:.*<artifactId>\(.*\)</artifactId>.*:\1:p' <<< "${parent}" | head -1 || true)"
    version="$(sed -n 's:.*<version>\(.*\)</version>.*:\1:p' <<< "${parent}" | head -1 || true)"
    [[ -n "${group}" && -n "${artifact}" && -n "${version}" ]] || return 0
    echo "${group//.//}/${artifact}/${version}/${artifact}-${version}.pom"
}

qodana_parent_guard() {
    local path
    path="$(qodana_parent_pom_path)"
    [[ -n "${path}" ]] || return 0
    [[ "${path}" == *-SNAPSHOT.pom ]] && return 0

    [[ -f "${QODANA_WORK_DIR}/cache/.m2/${path}" ]] && return 0
    [[ -f "${HOME}/.m2/repository/${path}" ]] && return 0
    command -v curl >/dev/null 2>&1 || return 0

    local status control
    status="$(curl -sL -o /dev/null -w "%{http_code}" --max-time 10 "${QODANA_MAVEN_MIRROR}/${path}" 2>/dev/null || true)"
    [[ "${status}" == "404" ]] || return 0
    control="$(curl -sL -o /dev/null -w "%{http_code}" --max-time 10 "${QODANA_MAVEN_MIRROR}/${QODANA_MIRROR_CONTROL}" 2>/dev/null || true)"
    if [[ "${control}" != "200" ]]; then
        echo "⚠️  Could not check the Qodana mirror for ${path} (control probe answered '${control}')."
        echo "   Continuing - the scan's own resolution guard reports it afterwards if it really is missing."
        return 0
    fi

    echo "❌ Qodana cannot run: its Maven mirror has no ${path} (404), and neither"
    echo "   local repository holds a copy to seed from."
    echo "   The scan resolves through JetBrains' cache-redirector, not Maven Central, and a just-published"
    echo "   release is 404 there for a while after Central has it. Without the parent POM there is no"
    echo "   effective POM, no classpath, and the scan reports THOUSANDS of false 'unused' findings rather"
    echo "   than failing - so it is stopped here instead, before it starts."
    echo "   Fix it by building the project once (mvn -N validate is enough) so ~/.m2 holds the parent and"
    echo "   the scan can be seeded from it, or wait for the mirror to catch up."
    return 1
}

qodana_config_guard() {
    if [[ ! -f "${QODANA_CONFIG_FILE}" ]]; then
        echo "❌ Qodana's configuration is missing - expected ${QODANA_CONFIG_FILE}"
        echo "   That file is tracked in this repository; restore it (or fix the --config path) and try again."
        return 1
    fi

    [[ -f "${QODANA_PROFILE_FILE}" && -f "${QODANA_OVERRIDES_DIR}/misc.xml" ]] && return 0
    echo "❌ Qodana's configuration is missing - the code-quality-config submodule is not checked out."
    echo "   Expected ${QODANA_PROFILE_FILE#"${REPO_ROOT}/"} and ${QODANA_OVERRIDES_DIR#"${REPO_ROOT}/"}/misc.xml"
    echo "   Run 'git submodule update --init' and try again."
    return 1
}

# Prepares Qodana's working dirs, pulls the pinned image, and assembles the `docker run` argv into the
# QODANA_CMD global. There is one caller (the java gate's tier), which is the point: `java:qodana` scopes
# the gate down to that same tier rather than running a scan of its own, so a standalone run and a full
# gate cannot drift into analysing the project differently.
#
# This is the one analysis that sees the WHOLE project at once. PMD, ErrorProne and SpotBugs all report
# unused code, but only for private members: each reads one compilation unit, so a public method could be
# called from anywhere they cannot see. Dead public/package-private methods have reached master through
# that gap. Configuration (profile, exclusions, the no-baseline policy) lives in QODANA_CONFIG_FILE.
qodana_prepare() {
    local uid gid image
    # Pinned in the configuration, for a scan by hand as well
    image="$(sed -nE 's/^linter: *(\S+).*/\1/p' "${QODANA_CONFIG_FILE}")"
    uid="$(id -u)"
    gid="$(id -g)"
    # The SARIF in results/ is READ BACK to report findings, so it must never outlive the scan that wrote
    # it: a run that dies before writing (killed, out of disk, a container the daemon reaped) would
    # otherwise leave the PREVIOUS run's findings in place, reading as current - a fixed problem still
    # reported, or worse a new one hidden behind a stale clean report. cache/ is deliberately NOT touched:
    # CI restores it precisely to keep the scan warm, and it holds no findings.
    rm -rf "${QODANA_WORK_DIR:?}/results"
    mkdir -p "${QODANA_WORK_DIR}/results" "${QODANA_WORK_DIR}/cache"

    # Named so the container can be removed outright when the tier is stopped early. Signalling the
    # `docker run` CLI is not enough - the daemon owns the container, so killing the client can leave a
    # multi-GB analysis running with nothing attached to it. PID-scoped so two runs never collide.
    QODANA_CONTAINER="diurnal-qodana-${BASHPID}"

    # The scan's own IDE configuration, built fresh from the submodule's overrides/ (QODANA_OVERRIDES_DIR)
    # and mounted OVER /data/project/
    # .idea inside the container (see the mount below). The developer's own .idea/ is therefore invisible to
    # the scan and is never read, written or restored - which is the point. An earlier version swapped the
    # tracked file into .idea/misc.xml for the duration of a run and put the original back afterwards; that
    # works, but for those minutes the config an open IDE is watching has no ProjectRootManager in it, so
    # IntelliJ drops the project JDK and writes back a stripped file. Shadowing the whole directory keeps
    # the scan hermetic and leaves the working tree alone even if the run is killed.
    #
    # The cache's copy has to go too: the scan keeps its own `.idea` under /data/cache and restores it at
    # the start of every run, so a warm cache would analyse the PREVIOUS overrides and an edit to them would
    # appear to do nothing at all - a silent failure that costs an afternoon. Dropping just that directory
    # is cheap; the index and the downloaded JBR are what make the cache worth keeping, and neither moves.
    # Built FRESH every run, from the tracked overrides alone. Keeping the project model the scan writes
    # here between runs was tried as an optimisation and reverted: the second run then fails outright with
    # "Cannot configure project to run inspections", because what is left behind is a partial model that no
    # longer agrees with the overrides copied over it. It also bought nothing measurable - a warm scan costs
    # the same either way, since the index (the expensive part) lives in the cache below, not here.
    #
    # The cache's own copy of `.idea` goes too: the scan restores that over the project's at start-up, so a
    # stale one would silently reinstate the PREVIOUS overrides. That directory is the project model only -
    # the index and the downloaded JBR are siblings of it and are untouched, so this costs nothing.
    rm -rf "${QODANA_WORK_DIR:?}/cache/.idea" "${QODANA_IDEA_DIR:?}"

    # The IDE's own module model under cache/idea/*/projects/ is deliberately NOT touched here, though it is
    # what goes stale in a cache written before ExternalStorageConfigurationManager was removed from the
    # overrides (symptom: "This project contains no modules", on every run, forever). Deleting it per-run
    # was tried and is worse than the problem: the run doing the deleting fails outright, and the next one
    # re-indexes from scratch - measured at 9m57s against 2m30s warm, on every single run.
    #
    # The IDE's imported module model lives in cache/idea/*/projects/, NOT in `.idea` - a Maven project is
    # imported by the external-system integration, which always writes there (see the header of
    # code-quality-config/java/qodana/overrides/misc.xml for the two attempts to change that, and why
    # neither could). So the model
    # outlives the `.idea` rebuilt above, and when the two disagree every run fails with "This project
    # contains no modules". Because the bad state is in the CACHE, it survives a git pull and looks
    # machine-specific: whoever ran an older set of overrides keeps failing, and whoever did not, cannot
    # reproduce it.
    #
    # So it is dropped on EVERY run, unconditionally. `.idea` is rebuilt from the overrides each time, so a
    # model that outlives it is a model describing a project that no longer exists - and the second run is
    # where that bites, which is why a clean cache passes and the run straight after it fails.
    #
    # This costs nothing. Measured: the run that drops the model takes 2m34s against 2m36-2m38s for one
    # that keeps it, because the expensive artefact is the INDEX, and that is a sibling of this directory
    # (caches/ and index/, hundreds of MB, against ~280KB here) which is never touched. Re-importing a
    # single-module Maven project against a warm index is seconds.
    #
    # Two narrower forms were tried and are worse. Deleting only the external_build_system and
    # project-model-cache children fails the very run that does it - the state left behind is half a model.
    # Stamping the cache with a hash of the overrides and dropping it only on change looks tidier, but the
    # model goes stale WITHOUT the overrides changing, so the stamp simply never fires when it matters.
    if compgen -G "${QODANA_WORK_DIR}/cache/idea/*/projects" > /dev/null; then
        rm -rf "${QODANA_WORK_DIR:?}"/cache/idea/*/projects
    fi

    # A half-extracted JBR, on the other hand, IS worth healing here: the scan downloads its own JDK into
    # the cache, and an interrupted or truncated download leaves the directory in place with the runtime
    # missing from it. Nothing retries, so every later run dies before it reads a line of Java with
    #     Error: missing `server' JVM at .../qodana-jbr/.../lib/server/libjvm.so
    # which reads like a broken local toolchain rather than a bad download. The marker file below is the
    # one the scan itself looks for, so this fires ONLY when the runtime really is absent; a complete JBR
    # and a cold cache both leave it alone, and the ~72MB re-download costs nothing next to the index,
    # which lives elsewhere and is untouched.
    if [[ -d "${QODANA_WORK_DIR}/cache/qodana-jbr" ]] \
        && [[ -z "$(find "${QODANA_WORK_DIR}/cache/qodana-jbr" -name libjvm.so -print -quit 2>/dev/null || true)" ]]; then
        echo "   Cached Qodana JDK is incomplete (no libjvm.so) - removing it so the scan re-downloads"
        rm -rf "${QODANA_WORK_DIR:?}/cache/qodana-jbr"
    fi

    # The scan resolves the project's dependencies itself, into its OWN Maven repository at cache/.m2
    # (MAVEN_REPOSITORY=/data/cache/.m2 inside the container) and through JetBrains' cache-redirector
    # mirror rather than Maven Central. When that mirror answers 5xx for one artifact, Maven writes a
    # `.lastUpdated` marker recording the failure and then does NOT retry it - not on the next run, not
    # for the whole update interval - so a blip of a few seconds is inherited by every later scan from
    # the cache, and by CI from the cache it restores.
    #
    # The damage is out of all proportion to the one file. A single 502 on
    # org.hibernate.orm:hibernate-platform:pom - the BOM hibernate-core imports, so its descriptor
    # cannot be read without it - dropped the module from 813 resolved jars to 192, and with the
    # libraries went every third-party symbol: 36 JavadocReference "Cannot resolve symbol" on ordinary
    # imported types, 2,038 `unused` (nothing looks reachable once the JUnit and CDI annotations are
    # unresolved) and 475 sanity errors. NONE of it is real, and none of it looks unreal in the report -
    # the findings name our own files, and open as already-fixed in an IDE that resolves against a
    # complete ~/.m2. Only the run's own log says why, in `... were not resolved` lines nobody reads
    # unless they already suspect the classpath.
    #
    # So the markers go before every run: a failed resolution is re-attempted rather than inherited,
    # which is the behaviour `mvn -U` gives the Maven tier. This costs nothing when there are none (the
    # normal case) and re-downloads only the artifacts that actually failed when there are - the jars
    # that resolved are keyed by path and stay put. It deliberately does not touch anything else in
    # cache/.m2: the repository is the second-most expensive thing in the cache after the index.
    local stale_markers
    stale_markers="$(find "${QODANA_WORK_DIR}/cache/.m2" -name "*.lastUpdated" -print -delete 2>/dev/null | wc -l || true)"
    if [[ "${stale_markers}" -gt 0 ]]; then
        echo "   Cleared ${stale_markers} cached Maven resolution failure(s) so the scan re-attempts them"
    fi

    # Seed this organisation's OWN artifacts from the host repository, so the scan never has to ask the
    # mirror for one. The parent POM is the artifact the whole module model hangs from - without it there
    # is no effective POM, so no dependencies, so no classpath - and it is also the one most likely to be
    # missing upstream, because a `net.zodac` release reaches Maven Central hours before JetBrains'
    # cache-redirector mirrors it. Measured on 2026-08-21: parent-pom 1.1.0 was 200 on Central and 404 on
    # the redirector, and the scan that followed reported 3,984 findings, every one of them false. A jar
    # from any other groupId has been on Central long enough to be mirrored; this is the young one.
    #
    # `_remote.repositories` has to go with it. Maven records the repository id an artifact was cached
    # from, and the enhanced local repository manager treats a file whose recorded id is not among the
    # request's repositories as ABSENT - so a plain copy from ~/.m2 (id `central`) is ignored by a scan
    # resolving from `maven-central`, which re-fetches it and hits the same 404. Measured: with the file
    # copied the run failed exactly as before and rewrote the marker; without it, the run passed with 0
    # findings. Stripping it makes the artifact read as locally installed, which is what it now is.
    #
    # Nothing here fails the run: an absent host repository (a machine that has never built the project)
    # just means the scan resolves the way it always did, and qodana_resolution_guard reports it clearly
    # if that then 404s.
    local host_artifacts="${HOME}/.m2/repository/net/zodac"
    if [[ -d "${host_artifacts}" ]]; then
        mkdir -p "${QODANA_WORK_DIR}/cache/.m2/net"
        cp -R "${host_artifacts}" "${QODANA_WORK_DIR}/cache/.m2/net/" 2>/dev/null || true
        find "${QODANA_WORK_DIR}/cache/.m2/net/zodac" \( -name "_remote.repositories" -o -name "*.lastUpdated" \) -delete 2>/dev/null || true
    fi

    mkdir -p "${QODANA_IDEA_DIR}"
    cp -R "${QODANA_OVERRIDES_DIR}/." "${QODANA_IDEA_DIR}/"

    # Run as the invoking user so the report and index cache are not root-owned; --fail-threshold 0 turns
    # any finding at all into a non-zero exit, which is what makes this a gate rather than a report. No
    # --baseline is ever passed: the scan is judged fresh on every run, so a finding cannot be inherited
    # into an accepted set - it has to be fixed or switched off in the profile. The image resolves the
    # project's Maven dependencies itself - mount the host's ~/.m2 into the container's home if that
    # resolution ever becomes the slow part of a run.
    #
    # --config is what lets the configuration live outside the repo root: the CLI looks for `qodana.yaml`
    # beside the project only when it is not told otherwise. Unlike --profile-path it is honoured, and
    # qodana_config_guard checks the file is there first, because a path that resolves to nothing is the
    # same silent fall-back to the IDE Default profile.
    #
    # The two kinds of relative path inside that file do NOT resolve the same way, and `--config --help`
    # ("Relative paths in the configuration will be based on the project directory") is wrong about the
    # first: `imports:` is resolved against the CONFIG FILE's own directory, so the submodule profile is
    # reached through a `../` that was not needed while the file sat in the root, while `exclude:` and the
    # per-inspection `ignore:` globs really are project-relative and were left untouched. Only the import
    # can be got wrong silently in principle, and in practice it is not: the run fails outright with
    # "imports file not found" rather than quietly inspecting nothing.
    QODANA_CMD=(docker run --rm
        --label "${RUN_LABEL}" --name "${QODANA_CONTAINER}"
        -u "${uid}:${gid}"
        -v "${REPO_ROOT}":/data/project
        -v "${QODANA_IDEA_DIR}":/data/project/.idea
        -v "${QODANA_WORK_DIR}/results":/data/results
        -v "${QODANA_WORK_DIR}/cache":/data/cache
        "${image}"
        --config "${QODANA_CONFIG_FILE}"
        --fail-threshold 0)
}

# The half of the classpath question that idea.log cannot answer, and the reason it is asked FIRST.
#
# The guard below reads `... were not resolved`, which the IDE prints per LIBRARY it could not attach - a
# line that only exists once the Maven project itself imported. When the failure is the PARENT POM, nothing
# imports at all: the effective POM cannot be built, the module has no dependencies to fail to attach, and
# idea.log says nothing about any of it. Measured here on 2026-08-21: net.zodac:parent-pom:1.1.0 answered
# 404 from the mirror (published to Maven Central, not yet mirrored by JetBrains' cache-redirector, which
# still served 1.0.19 happily), and the scan reported 3,984 findings - 2,003 of them `unused` on ordinary
# @Test methods, because with no classpath there is no JUnit and nothing looks reachable. Every one was
# false, the run exited "successfully" as far as the scan was concerned, and the ONLY on-disk trace was
# the marker this reads.
#
# Maven writes one `<artifact>.lastUpdated` per failed resolution, and qodana_prepare deletes every marker
# before the container starts - so a marker present afterwards was written by THIS run and by nothing else.
# That makes it a signal no failure mode can dodge: it does not care whether the artifact was a parent, a
# BOM or a jar, or whether the project imported far enough to log anything.
#
# The marker's own body distinguishes the two cases the reader has to act on differently: an EMPTY `.error=`
# is a 404 (the mirror does not have it - a fresh release it has not picked up, or a version that never
# existed), while a populated one is a transport failure (5xx, timeout) where re-running is usually enough.
qodana_resolution_guard() {
    local repository="${QODANA_WORK_DIR}/cache/.m2"
    [[ -d "${repository}" ]] || return 0

    local markers=()
    mapfile -t markers < <(find "${repository}" -name "*.lastUpdated" -type f 2>/dev/null | sort || true)
    [[ "${#markers[@]}" -gt 0 ]] || return 0

    # Which marker it is decides whether this is fatal, and getting that wrong costs a green build. The
    # PARENT POM is structurally fatal: without it there is no effective POM, so no dependencies, so no
    # classpath, and nothing else reports it (see the note above). Anything else is not this check's to
    # judge - a LIBRARY that fails to attach is reported by the IDE itself and caught by the idea.log
    # guard below, and an artifact that is neither is usually a build-time one the analysis never reads.
    # Measured in CI on 2026-08-22: org.apache.maven.shared:maven-dependency-tree - a dependency of the
    # dependency-plugin, not of this project - failed to transfer while the scan itself completed happily
    # with a full classpath and ZERO findings, and an earlier version of this guard failed that build.
    local parent_marker=""
    local parent_path
    parent_path="$(qodana_parent_pom_path)"
    [[ -n "${parent_path}" ]] && parent_marker="${repository}/${parent_path}.lastUpdated"

    if [[ -z "${parent_marker}" || ! -f "${parent_marker}" ]]; then
        echo "   ⚠️  ${#markers[@]} artifact(s) did not resolve during the scan. The parent POM did, so the module"
        echo "      model and the classpath are intact and the findings above stand; these are reported only"
        echo "      because an unresolved artifact is worth knowing about:"
        local stray
        for stray in "${markers[@]:0:5}"; do
            stray="${stray#"${repository}/"}"
            echo "        ${stray%.lastUpdated}"
        done
        echo "      Markers are cleared before every run, so a transient failure clears itself on the next one."
        return 0
    fi

    echo "   The scan could not resolve ${#markers[@]} artifact(s), so it ran with NO usable classpath."
    echo "   Its findings are NOT trustworthy and must not be fixed or suppressed - with the dependencies"
    echo "   missing, ordinary annotated code stops looking reachable and is reported as 'unused'."
    echo "   Failed to resolve:"

    local marker artifact detail
    for marker in "${markers[@]:0:5}"; do
        artifact="${marker#"${repository}/"}"
        artifact="${artifact%.lastUpdated}"
        # An empty `.error=` is the resolver's way of recording "not found"; anything after it is a real error.
        if grep -q "\.error=$" "${marker}" 2>/dev/null; then
            detail="404 - the mirror does not have it"
        else
            detail="$(grep -m1 -o "\.error=.*" "${marker}" 2>/dev/null | cut -c8-80 || true)"
            detail="${detail:-transport failure}"
        fi
        echo "     ${artifact} (${detail})"
    done

    echo "   The scan resolves through JetBrains' cache-redirector, NOT Maven Central, and the two are not"
    echo "   always in step: a just-published release is 404 there for a while after Central has it."
    echo "   A 404 will NOT fix itself on a re-run - seed the artifact into .qodana/cache/.m2 from a"
    echo "   complete ~/.m2 (dropping its _remote.repositories, or the resolver re-fetches it anyway), or"
    echo "   wait for the mirror. A transport failure usually does: markers are cleared before every run."
    return 1
}

# Answers the question every other message here assumes: were the project's dependencies actually on the
# classpath the scan analysed? Returns 0 when they were, and when they were not, explains it and returns 1.
#
# It matters because the failure is SILENT and the findings it produces are indistinguishable from real
# ones. The scan resolves dependencies itself (see the marker sweep in qodana_prepare), and when one
# artifact does not resolve, the module quietly loses the libraries below it - measured here, 813 jars
# down to 192 from a single 502 on a BOM pom. Nothing fails; the analysis simply proceeds against a
# project where `Response`, `SecurityIdentity` and `QuarkusTest` are unknown words. What lands in the
# report is 36 "Cannot resolve symbol" Javadoc findings on ordinary imported types and 2,038 `unused`
# declarations (nothing is reachable once the JUnit and CDI annotations are meaningless) - every one of
# them naming OUR file and OUR line, and every one of them opening as already-fixed in an IDE that
# resolves against a complete ~/.m2. Chasing them is a wasted afternoon that ends in a fix for nothing.
#
# So the run's own log is the thing to read, and this reads it: the IDE prints one `... were not resolved`
# line per library it could not attach. idea.log is APPENDED to across runs, so only the last run counts -
# hence the offset to its final start-up banner rather than a grep over the whole file.
qodana_dependency_guard() {
    qodana_resolution_guard || return 1

    local log="${QODANA_WORK_DIR}/results/log/idea.log"
    [[ -f "${log}" ]] || return 0

    local run_start unresolved
    run_start="$(grep -n "AppStarter - JVM:" "${log}" 2>/dev/null | tail -1 | cut -d: -f1 || true)"
    [[ -n "${run_start}" ]] || run_start=1
    unresolved="$(tail -n "+${run_start}" "${log}" 2>/dev/null | grep -c "were not resolved" || true)"
    [[ "${unresolved}" -gt 0 ]] || return 0

    echo "   The scan ran against an INCOMPLETE classpath - ${unresolved} project libraries were not resolved."
    echo "   Its findings are NOT trustworthy and must not be fixed or suppressed: unresolved imports are"
    echo "   reported as 'Cannot resolve symbol' Javadoc findings, and code that uses them stops looking"
    echo "   reachable and is reported as 'unused'. The artifacts that failed to resolve:"
    tail -n "+${run_start}" "${log}" 2>/dev/null \
        | grep -oE "Failed to read artifact descriptor for [^[:space:]]+" \
        | sort -u | head -5 | sed 's/^/     /' || true
    echo "   Cached resolution failures are cleared before every run, so re-running is usually the whole fix"
    echo "   (the mirror is JetBrains' cache-redirector, not Maven Central, and answers 5xx of its own)."
    return 1
}

# Printed wherever a Qodana run fails, since the count alone is not actionable until the reader knows
# where to read the findings. Every finding counts - there is no baseline to absorb any of them - so the
# only two answers are to fix it or to switch the inspection off in the submodule's inspection profile.
qodana_failure_hint() {
    echo "   Full report in .qodana/results (open report/index.html to browse it)."
    echo "   No baseline exists by design: fix the finding, or disable its inspection in ${QODANA_PROFILE_FILE#"${REPO_ROOT}/"}."
}

step_java_qodana() {
    local result=0
    QODANA_CMD=()
    qodana_config_guard
    qodana_parent_guard
    qodana_prepare
    "${QODANA_CMD[@]}" || result=$?
    # Also after a pass, as a scan without a classpath can pass too
    qodana_dependency_guard
    if [[ "${result}" -ne 0 ]]; then
        qodana_failure_hint
        return 1
    fi
}
