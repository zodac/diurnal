# shellcheck shell=bash
# shellcheck disable=SC2154  # JAVA_INSIGNIFICANT is set by 00-java-files.sh

add_step docker:grype "Known vulnerabilities in the production image" Dockerfile .dockerignore pom.xml
ignores_lines docker:grype "${JAVA_INSIGNIFICANT[@]}"
# Both build the image, so the second one finds every layer in Docker's cache
runs_after docker:grype java:smoke

DIURNAL_RUNTIME_IMAGE="zodac/diurnal:latest"

# Scans what ships: the distroless base, the jlink JRE, busybox's wget, and the application's jars. Node and ImageMagick are only in build
# stages, so a change of an npm package isn't a reason to scan.
step_docker_grype() {
    # GENERATE_PREVIEWS=false as in tests/docker-compose.smoke.yml, to share its layers. The previews are only pictures, which Grype doesn't read
    docker build -t "${DIURNAL_RUNTIME_IMAGE}" --build-arg GENERATE_PREVIEWS=false -f Dockerfile .
    scan_image "${DIURNAL_RUNTIME_IMAGE}"
}
