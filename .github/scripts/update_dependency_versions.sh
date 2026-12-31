#!/bin/bash
# Moves every version that the project pins to the newest one.
# The project's own steps and settings are in code-quality-config-overrides. See code-quality-config/scripts/README.md, or --help.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
if [[ ! -x code-quality-config/scripts/update.sh ]]; then
    echo "❌ code-quality-config is empty: run \`git submodule update --init\`" >&2
    exit 1
fi
exec code-quality-config/scripts/update.sh "${@}"
