# shellcheck shell=bash
# shellcheck disable=SC2310  # a lookup that fails is handled where it is called
#
# The newest PostgreSQL that Flyway supports, for update.d/56-postgres.sh and gate.d/postgres.sh. The database may not be newer: Flyway still
# starts, but only warns that it has never been verified with that version, in the log of every deployment.
#
# Flyway has no list of it to download. It is only in the code that gives the warning, so it is read from there. Its version is the one that
# Quarkus brings, as the POM doesn't set it.
set -euo pipefail
shopt -s inherit_errexit

central_get() { curl -fsSL --retry 2 --connect-timeout 10 --max-time 60 "https://repo1.maven.org/maven2/${1}"; }

# The version of Flyway: this POM's parent sets that of Quarkus, whose BOM sets Flyway's
flyway_version() {
    local parent quarkus version
    quarkus="$(grep -oP '<quarkus\.version>\K[^<]+' pom.xml || true)"
    if [[ -z "${quarkus}" ]]; then
        parent="$(perl -0ne 'print $1 if m{<parent>.*?<artifactId>parent-pom</artifactId>\s*<version>([^<]+)<}s' pom.xml)"
        [[ -n "${parent}" ]] || return 1
        quarkus="$(central_get "net/zodac/parent-pom/${parent}/parent-pom-${parent}.pom" | grep -oP '<quarkus\.version>\K[^<]+')" || return 1
    fi
    version="$(central_get "io/quarkus/platform/quarkus-bom/${quarkus}/quarkus-bom-${quarkus}.pom" \
        | perl -0ne 'print $1 if m{<artifactId>flyway-database-postgresql</artifactId>\s*<version>([^<]+)<}')" || return 1
    [[ -n "${version}" ]] || return 1
    echo "${version}"
}

# The newest major version of PostgreSQL that a version of Flyway is verified with
flyway_postgres_major() {
    local image code major
    image="$(project_image eclipse-temurin)"
    # shellcheck disable=SC2016  # expanded in the container
    code="$(central_get "org/flywaydb/flyway-database-postgresql/${1}/flyway-database-postgresql-${1}.jar" \
        | docker run --rm -i --quiet --entrypoint sh "${image}" -c \
            'cat > /tmp/flyway.jar && javap -c -cp /tmp/flyway.jar org.flywaydb.database.postgresql.PostgreSQLDatabase')" || return 1
    major="$(grep -B 1 'recommendFlywayUpgradeIfNecessaryForMajorVersion' <<< "${code}" | grep -oP '// String \K[0-9]+')" || return 1
    [[ "${major}" =~ ^[0-9]+$ ]] || return 1
    echo "${major}"
}
