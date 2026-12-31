#!/bin/bash
# Runs the project's lints and tests: every step whose files changed since the last release, or those named.
# The project's own steps and settings are in code-quality-config-overrides. See code-quality-config/scripts/README.md, or --help.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
if [[ ! -x code-quality-config/scripts/gate.sh ]]; then
    echo "❌ code-quality-config is empty: run \`git submodule update --init\`" >&2
    exit 1
fi
exec code-quality-config/scripts/gate.sh "${@}"
