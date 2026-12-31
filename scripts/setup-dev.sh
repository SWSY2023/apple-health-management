#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd "$(dirname "$0")/.." && pwd)"
cd "$project_dir"
mkdir -p .tools
install_tmp="$(mktemp -d "$project_dir/.tools/install.XXXXXX")"
trap 'rm -rf "$install_tmp"' EXIT
os_name="$(uname -s)"
architecture="$(uname -m)"
case "$os_name" in Darwin) jdk_os=macos ;; Linux) jdk_os=linux ;; *) printf '%s\n' 'Supported platforms: macOS and Linux.' >&2; exit 1 ;; esac
case "$architecture" in arm64|aarch64) jdk_arch=aarch64 ;; x86_64) jdk_arch=x64 ;; *) printf '%s\n' 'Unsupported CPU architecture.' >&2; exit 1 ;; esac

fetch() { curl --fail --location --silent --show-error --connect-timeout 20 --retry 2 "$1" -o "$2"; }
digest() {
  if command -v shasum >/dev/null 2>&1; then shasum -a "$1" "$2" | awk '{print $1}';
  else "sha${1}sum" "$2" | awk '{print $1}'; fi
}
if [[ ! -d .tools/jdk-26 ]]; then
  jdk_url="https://download.oracle.com/java/26/archive/jdk-26.0.2.1_${jdk_os}-${jdk_arch}_bin.tar.gz"
  printf '%s\n' 'Downloading Java 26.0.2.1 from Oracle (checksum verified before extraction)...'
  fetch "$jdk_url" "$install_tmp/jdk.tar.gz"
  fetch "$jdk_url.sha256" "$install_tmp/jdk.sha256"
  expected="$(awk '{print $1}' "$install_tmp/jdk.sha256")"
  [[ "$expected" =~ ^[a-fA-F0-9]{64}$ && "$(digest 256 "$install_tmp/jdk.tar.gz")" == "$expected" ]] || { printf '%s\n' 'JDK checksum mismatch.' >&2; exit 1; }
  mkdir "$install_tmp/jdk"
  tar -xzf "$install_tmp/jdk.tar.gz" -C "$install_tmp/jdk" --strip-components=1
  if [[ "$os_name" == Darwin ]]; then jdk_binary="$install_tmp/jdk/Contents/Home/bin/java"; else jdk_binary="$install_tmp/jdk/bin/java"; fi
  [[ "$("$jdk_binary" -XshowSettings:properties -version 2>&1 | awk '/java.specification.version =/ {print $3}')" == 26 ]] || { printf '%s\n' 'Downloaded JDK is not Java 26.' >&2; exit 1; }
  mv "$install_tmp/jdk" .tools/jdk-26
fi
if ! command -v mvn >/dev/null 2>&1 && [[ ! -x .tools/apache-maven-3.9.9/bin/mvn ]]; then
  maven_url='https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.tar.gz'
  printf '%s\n' 'Downloading Maven 3.9.9 from Apache...'
  fetch "$maven_url" "$install_tmp/maven.tar.gz"
  fetch "$maven_url.sha512" "$install_tmp/maven.sha512"
  expected="$(awk '{print $1}' "$install_tmp/maven.sha512")"
  [[ "$expected" =~ ^[a-fA-F0-9]{128}$ && "$(digest 512 "$install_tmp/maven.tar.gz")" == "$expected" ]] || { printf '%s\n' 'Maven checksum mismatch.' >&2; exit 1; }
  tar -xzf "$install_tmp/maven.tar.gz" -C "$install_tmp"
  mv "$install_tmp/apache-maven-3.9.9" .tools/
fi
./mvnw --version
printf '%s\n' 'Environment ready. Initialize the configured database: ./scripts/database.sh init'
