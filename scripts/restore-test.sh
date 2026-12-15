#!/usr/bin/env sh
set -eu
: "${PGHOST:?Defina PGHOST}" "${PGDATABASE:?Defina PGDATABASE}" "${PGUSER:?Defina PGUSER}" "${PGPASSWORD:?Defina PGPASSWORD}"
[ "${ALLOW_RESTORE_TEST:-false}" = true ] || { echo 'Defina ALLOW_RESTORE_TEST=true para restaurar no banco isolado.' >&2; exit 2; }
case "$PGDATABASE" in *_restore_test) ;; *) echo 'Banco de destino deve terminar com _restore_test.' >&2; exit 2;; esac
[ "$#" -eq 1 ] || exit 2
pg_restore --exit-on-error --clean --if-exists --no-owner --no-acl --dbname="$PGDATABASE" "$1"
psql -v ON_ERROR_STOP=1 -c 'select count(*) as organizations from organizations;' -c 'select count(*) as check_results from check_results;'
printf 'Restauração de teste concluída.\n'
