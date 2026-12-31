# shellcheck shell=bash
# shellcheck disable=SC2034  # used by the modules that are loaded after this one
#
# What the steps that need the application have in common. A file of its own as modules are loaded in the order of their names.

JAVA_FILES=('src/*' 'frontend/*' pom.xml Dockerfile .dockerignore 'tests/ui/*' 'tests/helpers/*' 'tests/smoke/*' tests/global-setup.ts
    'tests/playwright*.config.ts' tests/playwright-docker.sh tests/run-e2e.sh tests/run-smoke.sh tests/docker-compose.smoke.yml
    'tests/package*.json' tests/tsconfig.json)
# With CHANGED_ONLY, comments and the project's own version (which every release moves) aren't a change. It is indented once, unlike the
# versions of anything else in pom.xml
JAVA_INSIGNIFICANT=('^[[:space:]]*(//|/\*\*?|\*|<!--|-->)' '^    <version>[^<]*</version>[[:space:]]*$')
