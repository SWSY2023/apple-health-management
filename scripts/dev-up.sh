#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$project_dir"

export ENV_FILE="${ENV_FILE:-.env.dev}"
[[ -f "$ENV_FILE" ]] || { printf '%s\n' "找不到 $ENV_FILE。" >&2; exit 1; }

command -v docker >/dev/null || { printf '%s\n' '请安装并启动 Docker，确保 docker compose 可用。' >&2; exit 1; }
command -v npm >/dev/null || { printf '%s\n' '请安装 README 中要求的 Node.js 和 npm。' >&2; exit 1; }
npm ci --prefix front-end

docker compose --env-file "$ENV_FILE" -f docker-compose.dev.yml up -d --wait mysql

# Assign each service its own process group so Maven and npm descendants stop with the script.
set -m
./start-local.sh "$@" &
backend_pid=$!
npm run dev --prefix front-end &
frontend_pid=$!

cleanup() {
    kill -- "-$backend_pid" "-$frontend_pid" 2>/dev/null || true
    wait "$backend_pid" "$frontend_pid" 2>/dev/null || true
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

printf '%s\n' '前端默认地址 http://127.0.0.1:5173，等待后端启动后登录。'
while kill -0 "$backend_pid" 2>/dev/null && kill -0 "$frontend_pid" 2>/dev/null; do
    sleep 1
done
if kill -0 "$backend_pid" 2>/dev/null; then
    wait "$frontend_pid"
else
    wait "$backend_pid"
fi
