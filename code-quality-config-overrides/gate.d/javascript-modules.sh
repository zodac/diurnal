# shellcheck shell=bash

add_step javascript-modules "The syntax of the ES modules" '*.mjs'

step_javascript_modules() {
    local image
    image="$(project_image node)"
    # shellcheck disable=SC2016  # expanded in the container
    run_image "${image}" sh -c 'for file in "${@}"; do node --check "${file}" || exit 1; done' _ "${@}"
}
