# shellcheck shell=bash
# shellcheck disable=SC2154,SC2310  # OVERRIDES and UPDATE_NOTES_FILE are set by the shared scripts; a failed lookup is handled where it is called
#
# Whether Flyway supports a new major version of PostgreSQL. The shared update (20-images.sh) moves the database within its major, and only
# reports a new one. This replaces that report with whether the version can be used, or is blocked. After 55-maven.sh, which can bring a new
# Flyway. gate.d/postgres.sh fails if a blocked version is used anyway.
#
# A supported version is still applied by hand: PostgreSQL doesn't start on the data of an older major, so a release that moves to it has to
# tell users to dump and restore theirs.
set -euo pipefail
shopt -s inherit_errexit

# shellcheck source=code-quality-config-overrides/flyway-postgres.sh
source "${OVERRIDES}/flyway-postgres.sh"

add_update postgres "Whether Flyway supports a new PostgreSQL" pom.xml

update_postgres() {
    local new flyway supported
    new="$(sed -nE 's/^postgres: new major version ([^ ]+).*/\1/p' "${UPDATE_NOTES_FILE}" | tail -n 1)"
    if [[ -z "${new}" ]]; then
        echo "  No new major version"
        return 0
    fi
    flyway="$(flyway_version)" || return 1
    supported="$(flyway_postgres_major "${flyway}")" || return 1
    sed -i '/^postgres: new major version /d' "${UPDATE_NOTES_FILE}"
    if [[ "${new%%.*}" -gt "${supported}" ]]; then
        note "postgres: ${new} is blocked until Flyway supports it (${flyway} supports up to ${supported})"
    else
        note "postgres: ${new} can be applied by hand, as Flyway ${flyway} supports up to ${supported}. Users must dump and restore their data"
    fi
}
