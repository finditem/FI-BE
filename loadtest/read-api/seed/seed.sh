#!/usr/bin/env bash
# 사용법: DB_PASSWORD=... VU_PASSWORD=... ./seed.sh <S|M|L>
set -euo pipefail

cd "$(dirname "$0")"

DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-13306}"
DB_USER="${DB_USER:-root}"
DB_NAME="${DB_NAME:-fmi_loadtest}"
MYSQL="${MYSQL:-mysql}"

if [[ "$DB_NAME" != "fmi_loadtest" ]]; then
  echo "중단: seed는 데이터를 모두 지웁니다. DB_NAME은 fmi_loadtest여야 합니다. (입력값: $DB_NAME)" >&2
  exit 1
fi

case "${1:-}" in
  S) places=300 posts=10000 ;;
  M) places=3000 posts=30000 ;;
  L) places=10000 posts=100000 ;;
  *) echo "사용법: $0 <S|M|L>" >&2; exit 1 ;;
esac

: "${DB_PASSWORD:?DB_PASSWORD를 지정해야 합니다}"
: "${VU_PASSWORD:?VU_PASSWORD를 지정해야 합니다}"

password_hash="$(printf '%s' "$VU_PASSWORD" | htpasswd -niBC 10 vu | cut -d: -f2)"

{
  printf "SET @places = %d, @posts = %d, @password_hash = '%s';\n" "$places" "$posts" "$password_hash"
  cat reset.sql users.sql places.sql posts.sql
} | MYSQL_PWD="$DB_PASSWORD" $MYSQL --default-character-set=utf8mb4 \
  -h "$DB_HOST" -P "$DB_PORT" -u "$DB_USER" "$DB_NAME"
