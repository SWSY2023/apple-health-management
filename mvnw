#!/usr/bin/env bash
# Project launcher: load the selected environment and select Java 26 without changing other projects.
set -euo pipefail
project_dir="$(cd "$(dirname "$0")" && pwd)"
cd "$project_dir"

# Parse KEY=VALUE lines without shell evaluation. Explicit environment variables win.
env_file="${ENV_FILE:-}"
if [[ -z "$env_file" ]]; then
    if [[ "${SPRING_PROFILES_ACTIVE:-}" == *prod* ]]; then
        env_file=".env.prod"
    elif [[ -f .env ]]; then
        env_file=".env"
    elif [[ -f .env.local ]]; then
        env_file=".env.local"
    elif [[ -f .env.dev ]]; then
        env_file=".env.dev"
    fi
fi
if [[ -n "$env_file" && -f "$env_file" ]]; then
    while IFS= read -r env_line || [[ -n "$env_line" ]]; do
        env_line="${env_line#"${env_line%%[![:space:]]*}"}"
        [[ -z "$env_line" || "$env_line" == \#* ]] && continue
        env_key="${env_line%%=*}"
        [[ "$env_line" == *=* && "$env_key" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]] || continue
        env_value="${env_line#*=}"
        env_value="${env_value#\"}"
        env_value="${env_value%\"}"
        env_value="${env_value#\'}"
        env_value="${env_value%\'}"
        if eval "[[ -z \${${env_key}+x} ]]"; then
            export "$env_key=$env_value"
        fi
    done < "$env_file"
fi
if [[ -x .tools/jdk-26/Contents/Home/bin/java ]]; then
  export JAVA_HOME="$project_dir/.tools/jdk-26/Contents/Home"
elif [[ -x .tools/jdk-26/bin/java ]]; then
  export JAVA_HOME="$project_dir/.tools/jdk-26"
elif [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]] \
    && [[ "$("$JAVA_HOME/bin/java" -XshowSettings:properties -version 2>&1 | awk '/java.specification.version =/ {print $3}')" == 26 ]]; then
  export JAVA_HOME
elif [[ "$(uname -s)" == Darwin ]]; then
  jdk_home="$(/usr/libexec/java_home -v 26 2>/dev/null || true)"
  if [[ -n "$jdk_home" ]]; then export JAVA_HOME="$jdk_home"; fi
fi
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
java_feature="$(java -XshowSettings:properties -version 2>&1 | awk '/java.specification.version =/ {print $3}')"
if [[ "$java_feature" != 26 ]]; then
  printf '%s\n' 'Java 26 is required. Run ./scripts/setup-dev.sh or set JAVA_HOME to a JDK 26 installation.' >&2
  exit 1
fi
if [[ -x .tools/apache-maven-3.9.9/bin/mvn ]]; then
  exec .tools/apache-maven-3.9.9/bin/mvn "$@"
fi
if command -v mvn >/dev/null 2>&1; then exec mvn "$@"; fi
printf '%s\n' 'Maven is required. Run ./scripts/setup-dev.sh.' >&2
exit 1
