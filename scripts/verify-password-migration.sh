#!/usr/bin/env bash
set -euo pipefail

usage() {
  printf 'Usage: %s [-t mysql|mariadb|postgresql] [-h host] [-P port] [-d database] [-u user] [-f sql-file]\n' "$0" >&2
  printf 'Database password is read from OMRS_DB_PASSWORD, PGPASSWORD, or MYSQL_PWD.\n' >&2
}

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
db_type="${OMRS_DB:-mysql}"
db_host="${OMRS_DB_HOSTNAME:-localhost}"
db_port="${OMRS_DB_PORT:-}"
db_name="${OMRS_DB_NAME:-openmrs}"
db_user="${OMRS_DB_USERNAME:-openmrs}"
sql_file="${VERIFY_SQL_FILE:-$script_dir/verify-password-migration.sql}"

while getopts ':t:h:P:d:u:f:' option; do
  case "$option" in
    t) db_type="$OPTARG" ;;
    h) db_host="$OPTARG" ;;
    P) db_port="$OPTARG" ;;
    d) db_name="$OPTARG" ;;
    u) db_user="$OPTARG" ;;
    f) sql_file="$OPTARG" ;;
    :) printf 'Missing value for -%s\n' "$OPTARG" >&2; usage; exit 2 ;;
    *) usage; exit 2 ;;
  esac
done

if [[ ! -f "$sql_file" ]]; then
  printf 'SQL file not found: %s\n' "$sql_file" >&2
  exit 2
fi

case "$db_type" in
  postgresql|postgres)
    db_type=postgresql
    db_port="${db_port:-5432}"
    if ! command -v psql >/dev/null 2>&1; then
      printf 'psql is required for PostgreSQL verification\n' >&2
      exit 2
    fi
    PGPASSWORD="${OMRS_DB_PASSWORD:-${PGPASSWORD:-}}" psql \
      -v ON_ERROR_STOP=1 \
      -h "$db_host" \
      -p "$db_port" \
      -U "$db_user" \
      -d "$db_name" \
      -f "$sql_file"
    ;;
  mysql|mariadb)
    db_port="${db_port:-3306}"
    if ! command -v mysql >/dev/null 2>&1; then
      printf 'mysql is required for %s verification\n' "$db_type" >&2
      exit 2
    fi
    MYSQL_PWD="${OMRS_DB_PASSWORD:-${MYSQL_PWD:-}}" mysql \
      --host="$db_host" \
      --port="$db_port" \
      --user="$db_user" \
      --database="$db_name" \
      < "$sql_file"
    ;;
  *)
    printf 'Unsupported database type: %s\n' "$db_type" >&2
    usage
    exit 2
    ;;
esac
