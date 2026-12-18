#!/bin/sh
# =====================================================================
#  BD LOCAL DE PRUEBAS. NUNCA EJECUTAR CONTRA PRODUCCION.
#  Carga el esquema REAL de produccion (pg_dump --schema-only, PostgreSQL 17):
#  tablas, vistas y funciones de public (cliente 1) y cliente2 (cliente 2).
#  El volcado vive fuera del repo y se monta en /esquema/esquema.sql
#  (ver docker-compose.local.yml). No se copia ni se versiona.
#
#  Ajustes minimos para una BD local nueva (no cambian tablas ni funciones):
#   - el esquema public ya existe: se omiten su CREATE, OWNER y COMMENT
#   - el rol "postgres" de produccion no existe aqui: se omiten los OWNER TO
#     (los objetos quedan a nombre del usuario local)
# =====================================================================
set -eu

ESQUEMA=/esquema/esquema.sql
[ -s "$ESQUEMA" ] || { echo "ERROR: falta el volcado del esquema en $ESQUEMA (LOCAL_DB_ESQUEMA)"; exit 1; }

# Seguridad: solo se acepta un volcado de ESTRUCTURA. Si trae datos (COPY/INSERT), se aborta
# para no cargar datos reales de clientes en la BD de pruebas.
if grep -qE '^(COPY|INSERT INTO) ' "$ESQUEMA"; then
  echo "ERROR: $ESQUEMA contiene datos (COPY/INSERT). Use pg_dump --schema-only."; exit 1
fi

sed -e '/^CREATE SCHEMA public;$/d' \
    -e '/^ALTER SCHEMA public OWNER TO /d' \
    -e '/^COMMENT ON SCHEMA public IS /d' \
    -e '/ OWNER TO [A-Za-z_][A-Za-z0-9_]*;$/d' \
    "$ESQUEMA" \
  | psql -v ON_ERROR_STOP=1 -q --username "$POSTGRES_USER" --dbname "$POSTGRES_DB"

echo "Esquema real cargado: $(psql -tA --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -c "
  SELECT string_agg(n.nspname || '=' || t.tablas || ' tablas/' || f.funciones || ' funciones', ', ' ORDER BY n.nspname)
  FROM pg_namespace n
  CROSS JOIN LATERAL (SELECT count(*) tablas FROM pg_tables WHERE schemaname = n.nspname) t
  CROSS JOIN LATERAL (SELECT count(*) funciones FROM pg_proc WHERE pronamespace = n.oid) f
  WHERE n.nspname IN ('public', 'cliente2')")"
