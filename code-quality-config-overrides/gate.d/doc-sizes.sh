# shellcheck shell=bash
# shellcheck disable=SC2154  # REPO_ROOT is set by gate.sh

add_step doc-sizes "The sizes that the documents for Claude state" '.claude/*.md'

step_doc_sizes() {
    local doc stated actual drifted=()

    for doc in "${REPO_ROOT}"/.claude/*.md; do
        stated="$(sed -n 's/.*This file is ~\([0-9]\+\) KB\..*/\1/p' "${doc}" | head -1 || true)"
        [[ -z "${stated}" ]] && continue

        actual="$(( ( $(wc -c < "${doc}") + 512 ) / 1024 ))"
        if [[ "${stated}" != "${actual}" ]]; then
            drifted+=("$(basename "${doc}"): header says ~${stated} KB, file is ${actual} KB")
        fi
    done

    if [[ "${#drifted[@]}" -gt 0 ]]; then
        printf '%s\n' "${drifted[@]}"
        echo "❌ Stale doc size headers: update the '~N KB' figure in each file above"
        return 1
    fi
}
