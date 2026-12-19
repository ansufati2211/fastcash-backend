#!/usr/bin/env bash
# =====================================================================
#  Pruebas de contrato FastCash - SOLO EN LOCAL (Docker + .env.local)
#
#  Uso:  tests/contratos/ejecutar-contratos.sh <comando>
#    bd-arriba  levanta PostgreSQL 17 local con el esquema REAL (../esquema.sql,
#               solo estructura, fuera del repo; ruta en LOCAL_DB_ESQUEMA)
#    bd-abajo   detiene y borra la BD local
#    grabar     compila C1 y C2 ORIGINALES desde sus tags y graba
#               tests/contratos/referencia-c1.json y referencia-c2.json
#               (y repite cada recorrido para comprobar que es determinista)
#    comparar   compila la app unificada, la compara con las referencias
#               por /c1, /c2 y sin prefijo, y ejecuta la prueba de aislamiento
#    contenedor igual que comparar, pero contra la app YA levantada en Docker
#               (docker compose --env-file .env.local up -d --wait), en
#               CONTENEDOR_URL (por defecto http://127.0.0.1:8080)
#
#  Nunca usa Railway ni BD de produccion: aborta si una URL no es local.
#  El repo de C2 solo se LEE (git archive del tag), nunca se modifica.
# =====================================================================
set -euo pipefail

RAIZ="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$RAIZ"

ENV_FILE="${ENV_FILE:-.env.local}"
[ -f "$ENV_FILE" ] || { echo "Falta $ENV_FILE: copia .env.example a .env.local con valores LOCALES."; exit 1; }
set -a; . "./$ENV_FILE"; set +a

: "${LOCAL_DB_PORT:=54329}"
BD_URL="jdbc:postgresql://127.0.0.1:${LOCAL_DB_PORT}/${LOCAL_DB_NAME}"
C2_REPO="${C2_REPO:-$RAIZ/../fastcash-backendC2}"
TAG_C1="v1-cliente1-antes-unificar"
TAG_C2="v1-cliente2-antes-unificar"
PUERTO_UNIFICADA=8090
BASE_HTTP="http://127.0.0.1:$PUERTO_UNIFICADA"
COMPOSE=(docker compose -f docker-compose.local.yml --env-file "$ENV_FILE")
JAR="fastcash-0.0.1-SNAPSHOT.jar"

# En Windows, Java no confia en la CA del antivirus/proxy que inspecciona HTTPS: usar el almacen de Windows.
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) export MAVEN_OPTS="${MAVEN_OPTS:--Djavax.net.ssl.trustStoreType=Windows-ROOT}" ;; esac

solo_local() {
  for u in "$@"; do
    case "$u" in
      "") ;;
      *://localhost:*|*://127.0.0.1:*) ;;
      *) echo "ABORTADO: esta URL no es local y podria ser produccion: $u"; exit 1 ;;
    esac
  done
}
solo_local "$BD_URL" "${DATABASE_URL:-}" "${C1_DATABASE_URL:-}" "${C2_DATABASE_URL:-}" "${CONTENEDOR_URL:-}"

generar_ssl() {
  [ -f tests/db/ssl/server.crt ] && [ -f tests/db/ssl/server.key ] && return 0
  mkdir -p tests/db/ssl
  # En Git Bash se usa el openssl de MSYS (/usr/bin): entiende rutas POSIX y no altera "-subj /CN=...".
  local bin=openssl conf=""
  [ -x /usr/bin/openssl ] && bin=/usr/bin/openssl
  for c in /usr/ssl/openssl.cnf /etc/ssl/openssl.cnf; do [ -f "$c" ] && conf="$c" && break; done
  echo "Generando certificado SSL autofirmado local en tests/db/ssl/"
  OPENSSL_CONF="$conf" "$bin" req -new -x509 -days 3650 -nodes -subj "/CN=localhost" \
    -out tests/db/ssl/server.crt -keyout tests/db/ssl/server.key >/dev/null 2>&1
}

ESQUEMA_REAL="${LOCAL_DB_ESQUEMA:-$RAIZ/../esquema.sql}"

bd_arriba() {
  [ -s "$ESQUEMA_REAL" ] || { echo "Falta el volcado del esquema real: $ESQUEMA_REAL (pg_dump --schema-only). No se versiona."; exit 1; }
  generar_ssl
  "${COMPOSE[@]}" up -d --wait
  "${COMPOSE[@]}" logs db-local 2>/dev/null | grep -E "Esquema real cargado|ERROR" || true
  echo "BD local lista en 127.0.0.1:${LOCAL_DB_PORT} (PostgreSQL 17, esquema real de public y cliente2)"
}

bd_abajo() { "${COMPOSE[@]}" down -v; }

PID_APP=""
detener_app() {
  if [ -n "$PID_APP" ]; then
    kill "$PID_APP" 2>/dev/null || true
    wait "$PID_APP" 2>/dev/null || true
    PID_APP=""
  fi
}
trap detener_app EXIT

# iniciar_app <jar> <puerto> <log> [VAR=valor ...]
iniciar_app() {
  local jar="$1" puerto="$2" log="$3"; shift 3
  env "$@" PORT="$puerto" java -jar "$jar" >"$log" 2>&1 &
  PID_APP=$!
  for i in $(seq 1 120); do
    local code
    code=$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:${puerto}/api/auth/login" || true)
    if [ "$code" != "000" ]; then echo "  $jar escuchando en :$puerto (HTTP $code tras ${i}s)"; return 0; fi
    if ! kill -0 "$PID_APP" 2>/dev/null; then echo "La app termino al arrancar. Log:"; tail -60 "$log"; exit 1; fi
    sleep 1
  done
  echo "Timeout esperando la app. Log:"; tail -60 "$log"; exit 1
}

# probar <ClaseDeTest> [-Dpropiedad=valor ...]
probar() {
  local clase="$1"; shift
  ./mvnw -q test -Dtest="$clase" -Dsurefire.failIfNoSpecifiedTests=false \
    -Dcontrato.bd.url="$BD_URL" -Dcontrato.bd.usuario="$LOCAL_DB_USER" -Dcontrato.bd.clave="$LOCAL_DB_PASSWORD" "$@"
}

construir_originales() {
  local w="$RAIZ/target/originales"
  rm -rf "$w"; mkdir -p "$w/c1" "$w/c2"
  git -C "$RAIZ" archive "$TAG_C1" | tar -x -C "$w/c1"
  git -C "$C2_REPO" archive "$TAG_C2" | tar -x -C "$w/c2"   # lectura del tag; C2 no se modifica
  echo "Compilando C1 original ($TAG_C1) y C2 original ($TAG_C2)..."
  (cd "$w/c1" && ./mvnw -q -DskipTests package)
  (cd "$w/c2" && ./mvnw -q -DskipTests package)
}

grabar() {
  construir_originales
  local puerto
  for c in c1 c2; do
    if [ "$c" = c1 ]; then puerto=8091; else puerto=8092; fi
    echo "== $c ORIGINAL"
    iniciar_app "target/originales/$c/target/$JAR" "$puerto" "target/originales/$c.log" \
      DATABASE_URL="$BD_URL" DATABASE_USER="$LOCAL_DB_USER" DATABASE_PASSWORD="$LOCAL_DB_PASSWORD"
    probar ContratoHttpTest -Dcontrato.modo=grabar -Dcontrato.objetivos="$c-original=$c@http://127.0.0.1:$puerto"
    probar ContratoHttpTest -Dcontrato.modo=comparar -Dcontrato.objetivos="$c-original-repeticion=$c@http://127.0.0.1:$puerto"
    detener_app
  done
}

# http <ruta> -> imprime "CODIGO CUERPO" de un GET con el token
http() {
  local cuerpo
  cuerpo=$(curl -s -m 40 -w ' %{http_code}' -H "Authorization: Bearer ${FASTCASH_API_TOKEN}" "$BASE_HTTP$1")
  echo "${cuerpo##* } ${cuerpo% *}"
}

# esperar <descripcion> <ruta> <codigo> <texto-que-debe-aparecer>...
esperar() {
  local desc="$1" ruta="$2" codigo="$3"; shift 3
  local r; r=$(http "$ruta")
  echo "  GET $ruta -> $r"
  [ "${r%% *}" = "$codigo" ] || { echo "[SALUD] FALLA $desc: se esperaba HTTP $codigo"; exit 1; }
  for t in "$@"; do
    case "$r" in *"$t"*) ;; *) echo "[SALUD] FALLA $desc: falta '$t'"; exit 1 ;; esac
  done
  echo "[SALUD] OK  $desc"
}

comparar() {
  echo "Compilando la app unificada..."
  ./mvnw -q -DskipTests package
  local b="http://127.0.0.1:$PUERTO_UNIFICADA" modo compartida
  # Las dos formas de conectar: un pool compartido (misma base, como Railway) y un pool por cliente.
  for modo in compartida separada; do
    if [ "$modo" = compartida ]; then compartida=true; else compartida=false; fi
    echo "== APP UNIFICADA (conexion $modo)"
    iniciar_app "target/$JAR" "$PUERTO_UNIFICADA" "target/unificada-$modo.log" FASTCASH_CONEXION_COMPARTIDA="$compartida"
    grep -E "pool (propio|compartido)" "target/unificada-$modo.log" | sed 's/^.*ClientesConfig *: /  /'
    probar ContratoHttpTest -Dcontrato.modo=comparar \
      -Dcontrato.objetivos="unificada-$modo-c1=c1@$b/c1;unificada-$modo-c2=c2@$b/c2;unificada-$modo-sin-prefijo=c1@$b"
    probar AislamientoClientesTest -Daislamiento.baseUrl="$b"
    esperar "liveness" /actuator/health 200 '"status":"UP"'
    esperar "salud de ambos esquemas" /actuator/clientes 200 '"c1":{"status":"UP","esquema":"public"' '"c2":{"status":"UP","esquema":"cliente2"'
    detener_app
  done

  echo "== APP UNIFICADA con la BD de C2 CAIDA (C2_DATABASE_URL a un puerto cerrado)"
  iniciar_app "target/$JAR" "$PUERTO_UNIFICADA" "target/unificada-c2-caido.log" C2_DATABASE_URL="jdbc:postgresql://127.0.0.1:1/caida"
  esperar "liveness sigue UP con C2 caido" /actuator/health 200 '"status":"UP"'
  esperar "liveness por /c2 sigue UP" /c2/actuator/health 200 '"status":"UP"'
  esperar "salud por cliente: C1 UP y C2 DOWN" /actuator/clientes 503 '"status":"DOWN"' '"c1":{"status":"UP"' '"c2":{"status":"DOWN"'
  esperar "C1 sigue atendiendo" /c1/api/maestros/categorias 200 'Recargas C1'
  detener_app
  echo "Logs de la app unificada: target/unificada-*.log"
}

contenedor() {
  BASE_HTTP="${CONTENEDOR_URL:-http://127.0.0.1:8080}"
  local b="$BASE_HTTP"
  echo "== APP UNIFICADA EN CONTENEDOR ($b)"
  docker inspect -f '  imagen {{.Config.Image}}, estado {{.State.Health.Status}}, memoria limite {{.HostConfig.Memory}} bytes' fastcash-backend 2>/dev/null || true
  esperar "liveness" /actuator/health 200 '"status":"UP"'
  esperar "salud de ambos esquemas" /actuator/clientes 200 '"c1":{"status":"UP","esquema":"public"' '"c2":{"status":"UP","esquema":"cliente2"'
  probar ContratoHttpTest -Dcontrato.modo=comparar \
    -Dcontrato.objetivos="contenedor-c1=c1@$b/c1;contenedor-c2=c2@$b/c2;contenedor-sin-prefijo=c1@$b"
  probar AislamientoClientesTest -Daislamiento.baseUrl="$b"
  echo "== Contenedor: todas las pruebas pasaron"
}

case "${1:-}" in
  bd-arriba) bd_arriba ;;
  bd-abajo)  bd_abajo ;;
  grabar)    grabar ;;
  comparar)  comparar ;;
  contenedor) contenedor ;;
  *) echo "Uso: $0 {bd-arriba|bd-abajo|grabar|comparar|contenedor}"; exit 2 ;;
esac
