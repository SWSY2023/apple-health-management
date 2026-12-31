#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
mode="${1:-check}"

if [[ $# -gt 1 || ( "$mode" != "check" && "$mode" != "init" ) ]]; then
  echo 'Usage: ./scripts/database.sh [check|init]' >&2
  exit 2
fi

cd "$project_dir"
exec ./mvnw -q -DskipTests compile exec:java \
  -Dexec.mainClass=com.healthmanagement.backend.setup.DatabaseInitializer \
  "-Dexec.args=$mode"
