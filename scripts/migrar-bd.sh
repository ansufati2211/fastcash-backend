#!/usr/bin/env bash
# =====================================================================
#  Migracion de la BD de FastCash (Railway -> Neon).
#  Tambien sirve para el respaldo diario de Neon: solo 'volcar' con ORIGEN_URL = Neon.
#  Copia completa (estructura + datos) de los esquemas public (C1) y cliente2 (C2)
#  con pg_dump/pg_restore de postgres:17-alpine en Docker: no hace falta
#  instalar PostgreSQL en la maquina.
#
#  Uso:  scripts/migrar-bd.sh <comando>
#    volcar     pg_dump de ORIGEN_URL -> $CARPETA/fastcash-<fecha>.dump
#               y guarda los conteos por tabla del origen (.conteos-origen.txt)
#    restaurar  restaura el ultimo volcado (o $ARCHIVO) en DESTINO_URL.
#               Exige que el destino NO tenga tablas en esos esquemas.
#    verificar  cuenta filas por tabla, secuencias y objetos en el destino y
#               los compara con los del origen guardados al volcar; si
#               ORIGEN_URL esta definida, comprueba ademas que el origen no
#               cambio despues del volcado (ventas durante la ventana).
#    todo       volcar + restaurar + verificar
#
#  Variables (las URL NUNCA se escriben en el comando ni en archivos):
#    ORIGEN_URL   postgresql://USUARIO:CLAVE@HOST:PUERTO/BASE?sslmode=require
#    DESTINO_URL  postgresql://USUARIO:CLAVE@ep-xxxx.REGION.aws.neon.tech/neondb?sslmode=require
#                 (conexion DIRECTA de Neon, sin "-pooler")
#    RED_DOCKER   red Docker para llegar a las BD (con Neon no hace falta: dejar vacia)
#    ESQUEMAS     por defecto "public cliente2"
#    CARPETA      por defecto ./respaldos (los .dump llevan datos reales: no versionar)
#    ARCHIVO      volcado a restaurar (por defecto el mas reciente de CARPETA)
#    IMAGEN_PG    por defecto postgres:17-alpine (misma version mayor que produccion)
#
#  Seguridad: no restaura nunca en un host de Railway, ni sobre una BD con
#  tablas, ni con DESTINO_URL igual a ORIGEN_URL. No borra nada del origen.
# =====================================================================
set -euo pipefail

COMANDO="${1:-}"
ESQUEMAS="${ESQUEMAS:-public cliente2}"
CARPETA="${CARPETA:-./respaldos}"
IMAGEN_PG="${IMAGEN_PG:-postgres:17-alpine}"
RED_DOCKER="${RED_DOCKER:-}"
export ESQUEMAS

oculta() { printf '%s' "$1" | sed -E 's#(://)[^@/]*@#\1***@#'; }
falla() { echo "ERROR: $*" >&2; exit 1; }

mkdir -p "$CARPETA"
CARPETA_HOST="$(cd "$CARPETA" && pwd)"
# Git Bash en Windows: Docker necesita la ruta de Windows y sin conversion de rutas.
# En Linux el contenedor corre con el usuario actual: los archivos quedan a su nombre.
USUARIO_DOCKER="$(id -u):$(id -g)"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CARPETA_HOST="$(cd "$CARPETA" && pwd -W)"; export MSYS_NO_PATHCONV=1; USUARIO_DOCKER="" ;; esac

# pg <comando sh>: ejecuta dentro de postgres:17-alpine. Las URL pasan como variables
# de entorno (docker -e NOMBRE sin valor), asi no aparecen en la linea de comandos.
pg() {
  # umask 077: los volcados y conteos (datos reales) solo los puede leer su dueno.
  docker run --rm -i ${RED_DOCKER:+--network "$RED_DOCKER"} ${USUARIO_DOCKER:+--user "$USUARIO_DOCKER"} \
    -e ORIGEN_URL -e DESTINO_URL -e ESQUEMAS -e PGCONNECT_TIMEOUT=15 \
    -v "$CARPETA_HOST:/respaldos" "$IMAGEN_PG" sh -c "umask 077; $1"
}

requiere() { [ -n "${!1:-}" ] || falla "falta la variable $1"; }

comprobar_destino() {
  requiere DESTINO_URL
  case "$DESTINO_URL" in *railway*|*rlwy.net*) falla "DESTINO_URL apunta a Railway; la restauracion es solo para el servidor nuevo" ;; esac
  [ "${DESTINO_URL}" != "${ORIGEN_URL:-}" ] || falla "DESTINO_URL es igual a ORIGEN_URL"
  # pg_restore en una sola transaccion no es fiable a traves del pooler de Neon (PgBouncer).
  case "$DESTINO_URL" in *-pooler.*) falla "DESTINO_URL usa el pooler de Neon (-pooler); use la conexion directa" ;; esac
}

# Conteos exactos por tabla, ultimo valor de cada secuencia y numero de objetos por esquema.
SQL_CONTEOS="
SELECT 'tabla    ' || n.nspname || '.' || c.relname || ' = ' ||
       (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I.%I', n.nspname, c.relname), false, true, '')))[1]::text
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind IN ('r', 'p') AND n.nspname = ANY (string_to_array(:'esquemas', ' '))
UNION ALL
SELECT 'secuencia ' || schemaname || '.' || sequencename || ' = ' || coalesce(last_value::text, 'sin usar')
FROM pg_sequences WHERE schemaname = ANY (string_to_array(:'esquemas', ' '))
UNION ALL
SELECT 'objetos  ' || n.nspname || ' = ' ||
       (SELECT count(*) FROM pg_class t WHERE t.relnamespace = n.oid AND t.relkind IN ('r', 'p')) || ' tablas, ' ||
       (SELECT count(*) FROM pg_class v WHERE v.relnamespace = n.oid AND v.relkind IN ('v', 'm')) || ' vistas, ' ||
       (SELECT count(*) FROM pg_proc p WHERE p.pronamespace = n.oid) || ' funciones, ' ||
       (SELECT count(*) FROM pg_index i JOIN pg_class ic ON ic.oid = i.indexrelid WHERE ic.relnamespace = n.oid) || ' indices'
FROM pg_namespace n WHERE n.nspname = ANY (string_to_array(:'esquemas', ' '))
ORDER BY 1;"

# contar <ORIGEN_URL|DESTINO_URL> <archivo en CARPETA>
contar() {
  printf '%s\n' "$SQL_CONTEOS" | pg "psql \"\$$1\" -X -q -tA -v ON_ERROR_STOP=1 -v esquemas=\"\$ESQUEMAS\" > \"/respaldos/$2\""
}

volcar() {
  requiere ORIGEN_URL
  local nombre="fastcash-$(date +%Y%m%d-%H%M%S).dump" filtro=""
  for e in $ESQUEMAS; do filtro="$filtro -n $e"; done
  echo "Volcando $(oculta "$ORIGEN_URL") (esquemas: $ESQUEMAS) -> $CARPETA/$nombre"
  pg "pg_dump \"\$ORIGEN_URL\" --format=custom --compress=6 $filtro --file=/respaldos/$nombre"
  contar ORIGEN_URL "$nombre.conteos-origen.txt"
  echo "  volcado: $(du -h "$CARPETA/$nombre" | cut -f1); conteos del origen en $CARPETA/$nombre.conteos-origen.txt"
  grep -c '^tabla' "$CARPETA/$nombre.conteos-origen.txt" | sed 's/^/  tablas contadas: /'
  echo "$nombre" > "$CARPETA/ULTIMO"
}

archivo_a_usar() {
  local a="${ARCHIVO:-}"
  [ -n "$a" ] || a="$(cat "$CARPETA/ULTIMO" 2>/dev/null || true)"
  [ -n "$a" ] || falla "no hay volcado: ejecute 'volcar' o defina ARCHIVO"
  a="$(basename "$a")"
  [ -s "$CARPETA/$a" ] || falla "no existe $CARPETA/$a"
  echo "$a"
}

restaurar() {
  comprobar_destino
  local a; a="$(archivo_a_usar)"
  local lista
  lista="$(printf '%s\n' "SELECT count(*) FROM pg_tables WHERE schemaname = ANY (string_to_array(:'esquemas', ' '));" \
    | pg "psql \"\$DESTINO_URL\" -X -q -tA -v ON_ERROR_STOP=1 -v esquemas=\"\$ESQUEMAS\"")"
  [ "$lista" = "0" ] || falla "el destino ya tiene $lista tablas en ($ESQUEMAS). Use una BD vacia (no se sobrescribe nada)."
  echo "Restaurando $CARPETA/$a en $(oculta "$DESTINO_URL")"
  # El esquema public ya existe en una BD nueva: se quita su CREATE/COMMENT de la lista.
  # Sin duenos ni permisos de Railway (los objetos quedan a nombre de DB_USER).
  # Todo en una transaccion: si algo falla, el destino queda como estaba.
  pg "pg_restore -l /respaldos/$a | grep -vE ' SCHEMA - public | COMMENT - SCHEMA public ' > /tmp/lista &&
      pg_restore --dbname=\"\$DESTINO_URL\" --use-list=/tmp/lista --no-owner --no-privileges \
                 --exit-on-error --single-transaction /respaldos/$a &&
      psql \"\$DESTINO_URL\" -X -q -c ANALYZE"
  echo "  restaurado y analizado"
}

verificar() {
  requiere DESTINO_URL
  local a; a="$(archivo_a_usar)"
  local ref="$CARPETA/$a.conteos-origen.txt"
  [ -s "$ref" ] || falla "faltan los conteos del origen: $ref"
  contar DESTINO_URL "$a.conteos-destino.txt"
  local dest="$CARPETA/$a.conteos-destino.txt" ok=0
  echo "Comparando conteos (origen al volcar vs destino):"
  if diff -u "$ref" "$dest" > "$CARPETA/$a.diferencias.txt"; then
    echo "  IGUALES: $(grep -c '^tabla' "$dest") tablas, $(grep -c '^secuencia' "$dest") secuencias"
    grep '^objetos' "$dest" | sed 's/^/  /'
  else
    ok=1; echo "  DIFERENTES (ver $CARPETA/$a.diferencias.txt):"; grep '^[-+][a-z]' "$CARPETA/$a.diferencias.txt" | head -40
  fi
  if [ -n "${ORIGEN_URL:-}" ]; then
    contar ORIGEN_URL "$a.conteos-origen-ahora.txt"
    if diff -q "$ref" "$CARPETA/$a.conteos-origen-ahora.txt" >/dev/null; then
      echo "  El origen no cambio desde el volcado (no hubo escrituras en la ventana)"
    else
      ok=1; echo "  ATENCION: el ORIGEN cambio despues del volcado (hubo ventas u otras escrituras):"
      diff "$ref" "$CARPETA/$a.conteos-origen-ahora.txt" | grep '^[<>]' | head -20
      echo "  Repetir volcar + restaurar (en una BD vacia) con las ventas detenidas."
    fi
  fi
  [ $ok -eq 0 ] && echo "VERIFICACION OK" || { echo "VERIFICACION CON DIFERENCIAS"; exit 1; }
}

case "$COMANDO" in
  volcar) volcar ;;
  restaurar) restaurar ;;
  verificar) verificar ;;
  todo) volcar; restaurar; verificar ;;
  *) sed -n '2,32p' "$0"; exit 2 ;;
esac
