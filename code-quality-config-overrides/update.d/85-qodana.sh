# shellcheck shell=bash
# shellcheck disable=SC2310  # a lookup that fails is handled where it is called
#
# The linter in qodana.yaml. Not a normal image: its tag is published again for every build, so it is pinned by digest as well, and builds of
# a release candidate or early access version get a normal tag too. Only the image itself says so.
set -euo pipefail
shopt -s inherit_errexit

add_update qodana "Qodana" code-quality-config-overrides/qodana.yaml

# The version suffix of the IntelliJ build in an image ("RC", "EAP"), or nothing for a release
qodana_suffix() {
    local info
    docker pull --quiet "${1}" >/dev/null || return 1
    info="$(docker run --rm --entrypoint cat "${1}" /opt/idea/product-info.json)" || return 1
    jq -er 'if has("version") then (.versionSuffix // "") else error("no version") end' <<< "${info}"
}

update_qodana() {
    local config="${1}" image="jetbrains/qodana-jvm-community" current digest tags tag new suffix
    current="$(grep -oP "^linter: ${image}:\K[^@\s]+" "${config}")" || return 1
    digest="$(grep -oP "^linter: ${image}:[^@]+@\K\S+" "${config}")" || return 1
    tags="$(image_tags "${image}" | grep -xE '[0-9]{4}\.[0-9]+' | sort -rV)" || return 1
    while IFS= read -r tag; do
        # Never back to an older version
        ! is_newer "${current}" "${tag}" || break
        new="$(image_digest "${image}" "${tag}")" || return 1
        if [[ "${new}" == "${digest}" ]]; then
            report qodana "${current}" "${current}"
            return 0
        fi
        suffix="$(qodana_suffix "${image}@${new}")" || return 1
        if [[ -n "${suffix}" ]]; then
            note "qodana: ${tag} is a pre-release (${suffix})"
            docker rmi "${image}@${new}" >/dev/null 2>&1 || true
            continue
        fi
        sed -i "s|^linter: ${image}:.*|linter: ${image}:${tag}@${new}|" "${config}"
        report qodana "${current}@${digest:7:12}" "${tag}@${new:7:12}"
        return 0
    done <<< "${tags}"
    report qodana "${current}" "${current}"
}
