#!/usr/bin/env sh
set -eu
: "${PGHOST:?Defina PGHOST}" "${PGDATABASE:?Defina PGDATABASE}" "${PGUSER:?Defina PGUSER}" "${PGPASSWORD:?Defina PGPASSWORD}"
[ "$#" -eq 1 ] || { echo 'Uso: backup.sh /caminho/novo-backup.dump' >&2; exit 2; }
[ ! -e "$1" ] || { echo 'Arquivo já existe; escolha outro nome.' >&2; exit 2; }
umask 077
pg_dump --format=custom --no-owner --no-acl --file="$1"
pg_restore --list "$1" > /dev/null
printf 'Backup criado e catálogo legível. Restauração ainda precisa ser ensaiada.\n'
