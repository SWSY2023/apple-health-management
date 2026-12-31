#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$project_dir"

if [[ -n ${ENV_FILE:-} && ! -f "$ENV_FILE" ]]; then
    printf '%s\n' "找不到 $ENV_FILE。请先创建开发环境配置，或通过 ENV_FILE 指定配置文件。" >&2
    exit 1
fi

# mvnw already selects the project JDK 26 and the bundled Maven when available.
# Prepare them automatically on a new checkout or an otherwise incomplete setup.
if ! ./mvnw --version >/dev/null 2>&1; then
    ./scripts/setup-dev.sh
fi

if [[ ${1:-} == --rebuild ]]; then
    shift
    ./mvnw clean verify
fi

if [[ $# -eq 0 ]]; then
    exec ./mvnw spring-boot:run
fi

app_arguments="$*"
exec ./mvnw spring-boot:run "-Dspring-boot.run.arguments=$app_arguments"
