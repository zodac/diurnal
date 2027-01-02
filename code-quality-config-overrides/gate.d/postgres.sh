# shellcheck shell=bash
# shellcheck disable=SC2154,SC2310  # OVERRIDES is set by the shared scripts; a lookup that fails is handled where it is called

# shellcheck source=code-quality-config-overrides/flyway-postgres.sh
source "${OVERRIDES}/flyway-postgres.sh"

add_step postgres "No PostgreSQL that is newer than Flyway supports" Dockerfile '*docker-compose*.yml' pom.xml

# A failed lookup fails the step too: otherwise an unsupported version could pass unnoticed
step_postgres() {
    local flyway supported pin major failed=0
    flyway="$(flyway_version)" || {
        echo "❌ Could not find the version of Flyway that Quarkus brings"
        return 1
    }
    supported="$(flyway_postgres_major "${flyway}")" || {
        echo "❌ Could not find which PostgreSQL versions Flyway ${flyway} supports"
        return 1
    }
    while IFS= read -r pin; do
        major="${pin##*postgres:}"
        [[ "${major%%[!0-9]*}" -gt "${supported}" ]] || continue
        echo "❌ ${pin}: Flyway ${flyway} only supports PostgreSQL up to ${supported}"
        failed=1
    done < <(grep -noHP '^(FROM|\s*image:)\s+\Kpostgres:[0-9][^\s@]*' "${@}" | grep -v '/pom.xml:' || true)
    return "${failed}"
}
