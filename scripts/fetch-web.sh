#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
source "$ROOT/scripts/pinned-sources.sh"
if [[ $# != 0 && ( $# != 2 || ${2:-} != "$WEB_PIN" ) ]]; then
  echo "Usage: $0 [srclib-directory $WEB_PIN]" >&2; exit 2
fi
"$ROOT/scripts/sync-overlay.sh" "${1:-}"
cd "$ROOT/web/upstream"
[[ $(pnpm --version) == 11.8.0 ]] || { echo 'pnpm 11.8.0 required' >&2; exit 1; }
args=(install --frozen-lockfile --prefer-offline)
if [[ ${PNPM_OFFLINE:-0} == 1 ]]; then args+=(--offline); fi
pnpm "${args[@]}"
