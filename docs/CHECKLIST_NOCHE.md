# Checklist de la migración: noche del 2026-12-19 (desde las 22:30)

Pasar C1 y C2 de Railway al servidor propio en **`https://api.lab123.cc`**:

- C1 = `https://api.lab123.cc/c1/api` (esquema `public`)
- C2 = `https://api.lab123.cc/c2/api` (esquema `cliente2`)

La BD del servidor es la de Neon que usa el backend del stack `fastcash` de Portainer. Más detalle en [NEON_CLOUDFLARE.md](NEON_CLOUDFLARE.md) y [DESPLIEGUE.md](DESPLIEGUE.md).

**Reglas:**
- Seguir el orden **A → H** y marcar cada casilla. Si algo no da lo esperado, **parar**. Hasta la fase E los clientes siguen en Railway, así que parar antes de E no afecta a nadie.
- **Railway solo se lee** hasta la fase G: nada de cambiar variables, redesplegar ni borrar. En G se **detiene**, sin borrarlo.
- No tocar `main`. A `gh-pages` solo se publica con `npm run deploy` (fases E y H).
- No escribir secretos en archivos, chats ni comandos. Se teclean con `read -rs`, que no los muestra ni los guarda en el historial.

**Convenciones:**
- `$` = en el **servidor**, en `~/fastcash/fastcash-backend`, siempre en **la misma terminal** (las variables de P.3 se pierden si se cierra).
- `>` = en el **equipo de desarrollo**, en Git Bash, con Node, pnpm y permiso de escritura en `Jesus9Rojas/fastcashC1-react` y `Jesus9Rojas/fastcashC2-react`.

## Secretos que hacen falta (sin escribirlos aquí)

| Secreto | De dónde sale | Para qué |
|---|---|---|
| `FASTCASH_API_TOKEN` | Portainer → Stacks → `fastcash` → Environment variables | Llamar a `/actuator/*` en D (header `Authorization: Bearer`) |
| URL pública de la BD de Railway (`DATABASE_PUBLIC_URL`) | Railway → servicio Postgres → Variables | Respaldo (B) y origen de la migración (C). Se usa en **solo lectura** |
| `DB_PASSWORD`: clave de la BD del servidor (Neon) | Portainer: es `DATABASE_PASSWORD` del stack `fastcash`. Host, base y usuario salen de `DATABASE_URL` y `DATABASE_USER` | Armar `DESTINO_URL` para vaciar y migrar (C) y contar (D) |

Además, una sesión de GitHub con permiso de escritura en los dos repos de frontend, para que `npm run deploy` pueda subir `gh-pages`. No es un valor que haya que copiar.

## Estado de partida (para volver atrás)

| | Publicado hoy en `gh-pages` | Commit de código publicado | Rama para esta noche |
|---|---|---|---|
| C1 `Jesus9Rojas/fastcashC1-react` | `082ecb9` | **`1594e9d`** (llama a `https://fastcash-backend-production.up.railway.app/api`) | `preparar-servidor` = `bedfe3d` |
| C2 `Jesus9Rojas/fastcashC2-react` | `d46150a` | **`96dba95`** (llama a `https://fastcash-backendc2-production.up.railway.app/api`) | `preparar-servidor` = `b1e82bd` |

- Las dos ramas llevan un `.env.production` con la URL del servidor: `npm run deploy` compila ya contra `api.lab123.cc`. Comprobado el 2026-12-19: `dist` solo contiene `https://api.lab123.cc/c1/api` (C1) o `/c2/api` (C2), y ninguna URL de Railway, también sin `.env.local`.
- C2 `96dba95`: compilado de nuevo, da los 31 archivos publicados en `d46150a` (iguales salvo los finales de línea).
- La base sigue en `/fastcashC1-react/` y `/fastcashC2-react/`.

---

## Preparación (antes de las 22:30)

- [ ] **P.1 Repo del backend en el servidor.**
  ```bash
  mkdir -p ~/fastcash && cd ~/fastcash
  [ -d fastcash-backend ] || git clone -b unificacion-backend https://github.com/ansufati2211/fastcash-backend.git
  cd fastcash-backend && git switch unificacion-backend && git pull --ff-only && git log --oneline -1
  docker version --format '{{.Server.Version}}'
  ```
  **Esperado:** el último commit de `unificacion-backend` y una versión de Docker.
- [ ] **P.2 Backend arriba.** En Portainer → Containers, `fastcash-backend` aparece como `healthy`.
  ```bash
  read -rs -p "FASTCASH_API_TOKEN: " TOKEN; echo; H="Authorization: Bearer $TOKEN"
  curl -s -H "$H" https://api.lab123.cc/c1/actuator/health; echo
  curl -s -H "$H" https://api.lab123.cc/c2/actuator/health; echo
  ```
  **Esperado:** `{"status":"UP"}` dos veces.
- [ ] **P.3 Variables de la noche** (en esta misma terminal, que no se cierra hasta acabar D):
  ```bash
  read -rs -p "URL publica de Railway (DATABASE_PUBLIC_URL): " ORIGEN_URL; echo
  # Solo lectura forzada: con esta opcion, Postgres rechaza cualquier escritura de estas sesiones.
  # Si la URL ya trae "?", cambiar el primer "?" de abajo por "&".
  export ORIGEN_URL="${ORIGEN_URL}?sslmode=require&options=-c%20default_transaction_read_only%3Don"
  read -rs -p "URL de la BD del servidor (postgresql://USUARIO:DB_PASSWORD@ep-....neon.tech/neondb?sslmode=require, sin -pooler): " DESTINO_URL; echo
  export DESTINO_URL; unset RED_DOCKER
  pgd() { docker run --rm -i -e ORIGEN_URL -e DESTINO_URL postgres:17-alpine sh -c "$1"; }
  pgd 'psql "$ORIGEN_URL" -XtAc "SHOW default_transaction_read_only"'
  pgd 'psql "$DESTINO_URL" -XtAc "SELECT current_database()"'
  ```
  **Esperado:** `on` (Railway, en solo lectura) y `neondb` (o el nombre de la base del servidor).
  - Si el primero falla por la opción `options`, quitar `&options=...` de la URL: `pg_dump` y los conteos no escriben nunca. Anotarlo.
  - `pgd` ejecuta `psql` dentro de `postgres:17-alpine`. Las URL van entre comillas simples, así que se expanden **dentro** del contenedor y no aparecen en la línea de comandos.
- [ ] **P.4 Equipo de desarrollo listo.**
  ```bash
  node -v && pnpm -v && git ls-remote --heads https://github.com/Jesus9Rojas/fastcashC1-react.git preparar-servidor && git ls-remote --heads https://github.com/Jesus9Rojas/fastcashC2-react.git preparar-servidor
  ```
  **Esperado:** versiones de Node y pnpm, y las ramas en `bedfe3d...` (C1) y `b1e82bd...` (C2).

## A) Confirmar que no hay ventas (desde las 22:30)

- [ ] **A.1 Confirmación de los dos clientes:** han cerrado caja y no van a vender hasta que se les avise (E.5). Hora: ____:____
- [ ] **A.2 Comprobarlo en Railway** (solo lectura):
  ```bash
  pgd 'for e in public cliente2; do psql "$ORIGEN_URL" -XtA -F " | " -c "SELECT '"'"'$e'"'"', (SELECT max(fechaemision) FROM $e.ventas) AS ultima_venta, (SELECT count(*) FROM $e.sesionescaja WHERE estado = '"'"'ABIERTO'"'"') AS cajas_abiertas"; done'
  ```
  **Esperado:** en cada esquema, la última venta es anterior a la hora de A.1 y hay `0` cajas abiertas. Si queda una caja abierta, pedir que la cierren y repetir.

## B) Backup de Railway (solo lectura)

- [ ] **B.1 Volcado completo de la BD de Railway**, todos los esquemas, como copia de seguridad independiente de la migración:
  ```bash
  mkdir -p respaldos && chmod 700 respaldos
  export F="railway-completo-$(date +%Y%m%d-%H%M%S).dump"
  docker run --rm -e ORIGEN_URL -e F --user "$(id -u):$(id -g)" -v "$PWD/respaldos:/respaldos" postgres:17-alpine sh -c '
    set -e; umask 077
    echo "solo lectura: $(psql "$ORIGEN_URL" -XtAc "SHOW default_transaction_read_only")"
    pg_dump "$ORIGEN_URL" --format=custom --compress=6 --file="/respaldos/$F"
    echo "tablas con datos: $(pg_restore -l "/respaldos/$F" | grep -c "TABLE DATA")"'
  ls -l "respaldos/$F"
  ```
  **Esperado:** `solo lectura: on`, `tablas con datos:` 26 o más, y el `.dump` con permisos `-rw-------`.
- [ ] **B.2 Sacar una copia del servidor** (tiene datos reales): `scp` del `.dump` a otro equipo cifrado. No subirlo a ningún repo ni chat.

## C) Vaciar la BD del servidor y repetir la migración

- [ ] **C.1 Parar lo que escribe en la BD del servidor:**
  - Portainer → Containers → `fastcash-backend` → **Stop**.
  - Si el respaldo de Render (`fastcash-backend-respaldo`) existe, en Render → el servicio → **Suspend**: usa la misma BD.

  **Esperado:** `fastcash-backend` en `exited` y Render en `Suspended` (si existe).
- [ ] **C.2 Vaciar la BD del servidor.** Borra los esquemas `public` (C1) y `cliente2` (C2) **solo del destino**. Hay un control: si `DESTINO_URL` no es de Neon, no hace nada.
  ```bash
  case "$DESTINO_URL" in
    *railway*|*rlwy.net*) echo "PARAR: DESTINO_URL es Railway" ;;
    *neon.tech*) pgd 'psql "$DESTINO_URL" -X -v ON_ERROR_STOP=1 -c "DROP SCHEMA IF EXISTS cliente2 CASCADE; DROP SCHEMA IF EXISTS public CASCADE; CREATE SCHEMA public;"' ;;
    *) echo "PARAR: DESTINO_URL no es la BD de Neon del servidor" ;;
  esac
  pgd 'psql "$DESTINO_URL" -XtAc "SELECT count(*) FROM pg_tables WHERE schemaname IN ('"'"'public'"'"','"'"'cliente2'"'"')"'
  ```
  **Esperado:** `DROP SCHEMA`, `DROP SCHEMA`, `CREATE SCHEMA` y después `0`.
- [ ] **C.3 Migrar** (volcar Railway en solo lectura, restaurar en el servidor y verificar):
  ```bash
  scripts/migrar-bd.sh todo
  ```
  **Esperado:** termina en `VERIFICACION OK`, con `IGUALES: 26 tablas, 26 secuencias`, `objetos cliente2 = 13 tablas, 2 vistas, 21 funciones...`, `objetos public = 13 tablas, 2 vistas, 24 funciones...` y `El origen no cambio desde el volcado`.
  - Si dice `ATENCION: el ORIGEN cambio`, hubo ventas: volver a A, y después repetir C.2 y C.3.
  - Si se niega con `el destino ya tiene N tablas`, C.2 no se hizo bien: repetir C.2.
- [ ] **C.4 Volver a arrancar:** Portainer → `fastcash-backend` → **Start**, y esperar a `healthy` (1 a 2 minutos). Si se suspendió Render, **Resume**.

## D) Comprobar el servidor

- [ ] **D.1 Los dos clientes ven su BD:**
  ```bash
  for c in c1 c2; do printf '%s: ' "$c"; curl -s -o /dev/null -w '%{http_code}\n' -H "$H" https://api.lab123.cc/$c/actuator/clientes; done
  curl -s -H "$H" https://api.lab123.cc/c1/actuator/clientes; echo
  ```
  **Esperado:** `c1: 200` y `c2: 200`; en el cuerpo, `"c1":{"status":"UP","esquema":"public"` y `"c2":{"status":"UP","esquema":"cliente2"`.
- [ ] **D.2 Mismo número de ventas que Railway, esquema por esquema:**
  ```bash
  pgd 'for e in public cliente2; do r=$(psql "$ORIGEN_URL" -XtAc "SELECT count(*) FROM $e.ventas"); s=$(psql "$DESTINO_URL" -XtAc "SELECT count(*) FROM $e.ventas"); [ "$r" = "$s" ] && v=IGUAL || v=DISTINTO; echo "$e.ventas  Railway=$r  servidor=$s  $v"; done'
  ```
  **Esperado:** `public.ventas ... IGUAL` y `cliente2.ventas ... IGUAL`. Si sale `DISTINTO`, **parar**: no seguir con E.
- [ ] **D.3 Anotar los números** (después de F habrá una venta más, la de prueba, en cada esquema del servidor): C1 = ______  C2 = ______

## E) Publicar los frontends en `gh-pages` (equipo de desarrollo)

Cada uno desde **su repo**, en la rama `preparar-servidor`. `npm run deploy` ejecuta `pnpm run build` (lee `.env.production`) y publica `dist/` en `gh-pages`. Antes, `echo "$VITE_API_URL"` debe salir vacío: una variable de entorno con ese nombre se impondría a `.env.production`.

- [ ] **E.1 C1: preparar y comprobar.**
  ```bash
  git clone -b preparar-servidor https://github.com/Jesus9Rojas/fastcashC1-react.git   # si ya lo tienes: cd fastcashC1-react && git fetch origin && git switch preparar-servidor && git pull --ff-only
  cd fastcashC1-react
  git log --oneline -1 && cat .env.production
  pnpm install
  pnpm run build && grep -rhoE "https://[a-z0-9.-]+\.(railway\.app|lab123\.cc)/[a-z0-9/]*" dist | sort -u
  ```
  **Esperado:** `bedfe3d build: .env.production apunta al servidor propio...`, `VITE_API_URL=https://api.lab123.cc/c1/api` y, del `grep`, **una sola línea**: `https://api.lab123.cc/c1/api`.
  Si `pnpm install` se para con `ERR_PNPM_IGNORED_BUILDS` (`core-js`), ejecutar `pnpm approve-builds`, o compilar con `node node_modules/vite/bin/vite.js build`.
- [ ] **E.2 C1: publicar.**
  ```bash
  npm run deploy
  ```
  **Esperado:** termina en `Published`. Comprobar la web publicada (GitHub Pages tarda de 1 a 10 minutos en actualizarse):
  ```bash
  U=https://jesus9rojas.github.io/fastcashC1-react; curl -s "$U/$(curl -s "$U/" | grep -o 'assets/index-[^"]*\.js' | head -1)" | grep -oE "https://[a-z0-9.-]+\.(railway\.app|lab123\.cc)/[a-z0-9/]*" | sort -u
  ```
  **Esperado:** `https://api.lab123.cc/c1/api`.
- [ ] **E.3 C2: preparar y comprobar.**
  ```bash
  cd ..
  git clone -b preparar-servidor https://github.com/Jesus9Rojas/fastcashC2-react.git   # si ya lo tienes: cd fastcashC2-react && git fetch origin && git switch preparar-servidor && git pull --ff-only
  cd fastcashC2-react
  git log --oneline -1 && cat .env.production
  pnpm install
  pnpm run build && grep -rhoE "https://[a-z0-9.-]+\.(railway\.app|lab123\.cc)/[a-z0-9/]*" dist | sort -u
  ```
  **Esperado:** `b1e82bd build: .env.production apunta al servidor propio...`, `VITE_API_URL=https://api.lab123.cc/c2/api` y solo `https://api.lab123.cc/c2/api`.
- [ ] **E.4 C2: publicar.**
  ```bash
  npm run deploy
  U=https://jesus9rojas.github.io/fastcashC2-react; curl -s "$U/$(curl -s "$U/" | grep -o 'assets/index-[^"]*\.js' | head -1)" | grep -oE "https://[a-z0-9.-]+\.(railway\.app|lab123\.cc)/[a-z0-9/]*" | sort -u
  ```
  **Esperado:** `Published` y, cuando Pages se actualice, `https://api.lab123.cc/c2/api`.
- [ ] **E.5** Es una PWA: en cada celular o PC de caja, cerrar la app o pestaña y volver a abrirla (o recargar dos veces) para que cargue la versión nueva.

## F) Login y venta de prueba en cada cliente, y anularla

Con DevTools → Red abierto: todas las llamadas deben ir a `https://api.lab123.cc/c1/api/...` (o `/c2/api/...`) y **ninguna** a `*.up.railway.app`.

- [ ] **F.1 C1** en `https://jesus9rojas.github.io/fastcashC1-react/`:
  1. Login.
  2. Abrir caja.
  3. Venta pequeña por **Venta Digital/QR** o **Transferencia**, con un N° de operación único, por ejemplo `PRUEBA-1912-C1`. C1 no tiene venta en efectivo. Un N° repetido da `FRAUDE DETECTADO`.
  4. Anularla y comprobar que figura como **ANULADO** en el historial.
  5. Cerrar caja.

  Nº de venta: ________
  **Conocido en C1, igual que hoy con Railway:** el cierre no pide el saldo contado, y una segunda anulación se muestra como éxito aunque el backend responda error.
- [ ] **F.2 C2** en `https://jesus9rojas.github.io/fastcashC2-react/`: lo mismo, con el N° `PRUEBA-1912-C2`. En C2, una segunda anulación sí se muestra como **error**. Nº de venta: ________
- [ ] **F.3 Sin errores en el backend:** Portainer → `fastcash-backend` → Logs (últimos 15 minutos), sin líneas `ERROR`.
- [ ] **F.4 Avisar a los clientes** de que ya pueden vender (A.1). Hora: ____:____

## G) Recién entonces, detener Railway (sin borrarlo)

Solo si A a F están todos bien.

- [ ] **G.1** En Railway, en cada backend (el de C1, `fastcash-backend-production`, y el de C2, `fastcash-backendc2-production`): pestaña **Deployments** → en el despliegue activo, menú **⋮** → **Remove**. Así se detiene: el servicio, sus variables y su historial de despliegues se conservan.
  - **No** usar "Delete service" ni borrar el proyecto.
  - **No** tocar el servicio de Postgres de Railway: es la copia para volver atrás (H).
- [ ] **G.2** Comprobar que la app sigue funcionando: recargar C1 y C2, entrar y abrir el historial. Siguen respondiendo porque ya usan `api.lab123.cc`.

## H) Plan para volver atrás

Si falla algo desde E: volver a publicar en `gh-pages` el commit que estaba publicado y, si ya se hizo G, reactivar Railway.

- [ ] **H.1 Reactivar Railway** (solo si ya se hizo G): en cada backend, **Deployments** → el último despliegue → **⋮** → **Redeploy**, y esperar a que quede **Active**. Es el mismo código y las mismas variables de antes. La BD de Railway no se tocó.
- [ ] **H.2 C1 a Railway** (desde `fastcashC1-react`):
  ```bash
  git fetch origin && git switch --detach 1594e9d
  [ -f .env.local ] && mv .env.local .env.local.apartado    # .env.local (si existe) apunta al servidor y pisaria al .env de Railway
  ls .env.production                                         # debe decir "No such file": 1594e9d no lo tiene
  pnpm install
  pnpm run build && grep -rhoE "https://[a-z0-9.-]+\.(railway\.app|lab123\.cc)/[a-z0-9/]*" dist | sort -u
  ```
  **Esperado:** solo `https://fastcash-backend-production.up.railway.app/api`. Entonces:
  ```bash
  npm run deploy
  git switch preparar-servidor; [ -f .env.local.apartado ] && mv .env.local.apartado .env.local
  ```
- [ ] **H.3 C2 a Railway** (desde `fastcashC2-react`), lo mismo con `96dba95`:
  ```bash
  git fetch origin && git switch --detach 96dba95
  [ -f .env.local ] && mv .env.local .env.local.apartado
  ls .env.production                                         # "No such file"
  pnpm install
  pnpm run build && grep -rhoE "https://[a-z0-9.-]+\.(railway\.app|lab123\.cc)/[a-z0-9/]*" dist | sort -u
  ```
  **Esperado:** solo `https://fastcash-backendc2-production.up.railway.app/api`. Entonces `npm run deploy`, `git switch preparar-servidor` y devolver `.env.local` a su nombre.
- [ ] **H.4 Comprobar la web publicada** con el `curl` de E.2/E.4. Debe mostrar la URL de Railway. Recargar las cajas (E.5).
- [ ] **H.5 Ventas hechas en el servidor:** las que se hicieron en el servidor después de F **no están en Railway**. Anotarlas desde el historial de cada cliente para pasarlas a mano. La de prueba ya está anulada y no hace falta pasarla.
- [ ] **H.6** El servidor puede quedar encendido: ya nadie lo usa. Para pararlo, Portainer → `fastcash-backend` → **Stop**. No borrar la BD de Neon.

## Después

- [ ] Guardar los `.dump` de B y C fuera del servidor y borrarlos de `respaldos/` cuando estén copiados.
- [ ] Unos días después, si todo va bien y un responsable lo confirma: cambiar la clave de la BD de Railway (su URL pública se usó esta noche) y decidir si se borra Railway. Hasta entonces, se deja detenido.
- [ ] Respaldo diario de la BD del servidor: [NEON_CLOUDFLARE.md §10](NEON_CLOUDFLARE.md#10-operación).
