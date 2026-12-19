# Progreso: preparación para servidor propio

Registro para retomar si la sesión se corta. Sin Railway ni BD de producción. Los bloques 1 a 3 se hicieron en local; las subidas del 2026-12-19 están en la última sección.
Ramas: `unificacion-backend` (backend), `preparar-servidor` (frontend e IA). `fastcash-backendC2` solo se lee.

## Bloque 1: backend listo para servidor

| Paso | Estado | Detalle |
|---|---|---|
| Puerto BD local 55432 → 54329 | Hecho | `.env.example`, `docker-compose.local.yml`, `ejecutar-contratos.sh` (y `.env.local`, no versionado) |
| JVM ~320m | Hecho | `JAVA_OPTS` en el `Dockerfile` (`-Xmx320m`, SerialGC). RSS medido: 314 MB al arrancar, 364 MB tras las pruebas, con `mem_limit` 512m |
| Imagen Docker | Hecho | `docker build` OK (168 MB). En esta PC hace falta `--secret id=ca_extra` por la inspección HTTPS de Norton |
| Compose local (app + postgres:17-alpine + `../esquema.sql`) | Hecho | Esquema cargado: `cliente2=13 tablas/21 funciones, public=13 tablas/24 funciones` |
| Contrato contra el contenedor | **Pasó** | `/c1` 66/66, `/c2` 66/66, sin prefijo 66/66, aislamiento 6/6 (`ejecutar-contratos.sh contenedor`) |
| Commit | `e355608` | |
| Compose de servidor + Caddy | Hecho (`fedfd8f`) | Probado en local con `DOMINIO=localhost`, HTTPS en `:8443`: `/c1` y `/c2` health 200, `/api` sin prefijo 404, HTTP → 308 a HTTPS, CORS rechaza otros orígenes (403) |
| `DATABASE_SSLMODE` | Hecho (`fedfd8f`) | Por defecto `require` (igual que hoy). Contrato repetido con la imagen final: 66/66 ×3 y aislamiento 6/6. `mvnw test`: 27 pruebas, 19 pasan y 8 se saltan |
| Scripts de migración | Hecho (`ff5f655`) | `.sh` (Git Bash y Linux con usuario sin root) y `.ps1` (PowerShell 5.1): BD local de pruebas → BD del compose de servidor. 26 tablas y 26 secuencias iguales; objetos 13/2/21/18 y 13/2/24/18. Se niega a restaurar sobre una BD con tablas y en Railway. Detecta escrituras en el origen tras el volcado. Tras migrar: login y categorías por `/c1` y `/c2` a través de Caddy y `/actuator/clientes` 200 |
| `docs/DESPLIEGUE.md` y `docs/CHECKLIST_NOCHE.md` | Hecho | Se revisan al terminar los Bloques 2 y 3 |

Entorno de prueba en marcha: `fastcash-db-local` (54329), stack de servidor `fastcash-db`/`fastcash-caddy` (8443) con `.env` de prueba en el scratchpad (no en el repo).

## Bloque 2: frontend (`fastcashC2-react`, rama `preparar-servidor`)

| Paso | Estado | Detalle |
|---|---|---|
| HistorialVentas: `status: "ERROR"` como error | Hecho (`4ef0b66`) | Helper `src/services/respuestas.js` |
| Ventas: mensaje `Mensaje`/`mensaje`/`error` | Hecho (`4ef0b66`) | Yape, Tarjeta y Transferencia. Un 200 con `status: ERROR` tampoco cuenta como venta |
| Cierre C1: pedir el saldo contado | Hecho (`2a93705`) | Con `VITE_CLIENTE=c1` y sin `saldoesperadoencaja`. C2 no cambia. Un cierre con `status: ERROR` no imprime ni cierra la sesión |
| `.env.c1.example`, `.env.c2.example` y builds por cliente | Hecho (`7ff8111`) | `build:c1`/`build:c2` → `dist-c1`/`dist-c2` con su base y su manifiesto. El build por defecto sale igual que en `main` (mismo `.env`, `dist/` y base; el manifiesto solo añade `id` = `start_url`) |
| Lint | OK | `eslint .`: 0 problemas (antes 0) |
| E2E C1 por Caddy HTTPS (`/c1`) | **14/14** | login, abrir caja, venta, venta repetida (muestra `FRAUDE DETECTADO` del backend), historial, anular (OK) y anular otra vez (error *Esta venta ya se encuentra anulada.*), cierre que pide el saldo (rechaza vacío, envía 150), historial tras el cierre (ANULADO, caja CERRADO), 0 errores JS, 18/18 llamadas a `/c1/api` |
| E2E C2 por Caddy HTTPS (`/c2`) | **13/13** | Lo mismo; el cierre no pide saldo y envía 0 como antes; 18/18 llamadas a `/c2/api` |
| Control negativo (código de `main`, C1) | 7/11, falla donde debe | Venta repetida con mensaje genérico, la 2.ª anulación como éxito y el cierre sin pedir saldo |

Script: `tests/frontend/flujo-e2e.js` (Edge con playwright-core, fuera de los repos).

## Bloque 3: lector IA (`FastCash-ia`, rama `preparar-servidor`, `c082b95`)

| Paso | Estado | Detalle |
|---|---|---|
| Clave en header | Hecho | `X-API-Key` comparada con `IA_API_KEY` en tiempo constante; sin clave o con una incorrecta, 401. `/salud` va sin clave |
| CORS por entorno | Hecho | `IA_CORS_ORIGENES` (vacío = ninguno). Por Caddy: origen permitido 200 con `Allow-Origin`; otro origen 400 sin `Allow-Origin` |
| Codificación en Windows | Hecho | **Reproducido** con el código original y la consola en cp1252: HTTP 500 `Internal Server Error` sin detalle (el `print("❌")` lanzaba `UnicodeEncodeError`). Con el código nuevo, en las mismas condiciones: 502 `Error al consultar Gemini: RuntimeError: cuota agotada (simulado)` |
| Formato fijo | Hecho | `{operacion, monto, banco, fecha, titular_pagador}` con `response_schema` y normalización. El prompt aclara que el titular es quien **paga** |
| Pruebas | **18/18** | `pytest` con Gemini simulado y una red de seguridad que falla si algo llama a Gemini; consola cp1252 y 3 semillas de hash |
| Dockerfile + `/ia` | Hecho | Imagen de 295 MB, `(healthy)`, unos 61 MB de RAM. Por Caddy en `https://localhost:8443/ia`: salud 200, sin clave 401, no imagen 400, 9 MB → 413 (app), 11 MB → 413 (Caddy), `/docs` 404. **No se llamó a Gemini**, ni con la clave falsa |
| Docs | Hecho | DESPLIEGUE §11 y checklist B.6 |

## Final

- `git status`: los 4 repos limpios. `fastcash-backendC2` sigue en `main` (`7045da7`), con una sola rama, sin stash y solo el tag de la Fase 0: **sin cambios**.
- Sin push. No se usó Railway ni la BD de producción. No se llamó a Gemini.
- El entorno de prueba se desmontó: contenedores y volúmenes de prueba borrados, y también los `.env.c1`/`.env.c2` y `dist-*` locales que apuntaban a localhost.

Pendiente de una persona (esta noche):
1. Push de `unificacion-backend` (fastcash-backend) y de `preparar-servidor` (fastcashC2-react y FastCash-ia).
2. Dominio y DNS hacia el servidor; puertos 80 y 443 abiertos.
3. Secretos en `.env.servidor`: el mismo `FASTCASH_API_TOKEN` de Railway, una `DB_PASSWORD` nueva, `GOOGLE_API_KEY` e `IA_API_KEY`, y la `DATABASE_PUBLIC_URL` de Railway para la migración.
4. Ruta de GitHub Pages de C1 (`VITE_BASE` de `.env.c1`) y nombre de su PWA.
5. Ventana sin ventas acordada con los dos clientes.

## Sesión 2026-12-19: subida de ramas y datos finales

### Paso 1: ¿el push dispara algún despliegue? (solo lectura)

Resultado: **no se encontró nada que se dispare** al subir `unificacion-backend` ni `preparar-servidor`.

| Comprobación | Evidencia |
|---|---|
| Workflows de GitHub Actions | Ninguna rama (local ni remota) de los 3 repos versiona `.github/` (`git ls-tree -r`). Las carpetas `.github/java-upgrade` y `.github/modernize` del disco son del IDE y están ignoradas (`.github/java-upgrade/.gitignore:2`, `.github/modernize/.runtime/agent-hooks/.gitignore:1`). API: `fastcash-backend` 0 workflows y 0 ejecuciones |
| `vercel.json`, `railway.json/toml`, `nixpacks.toml`, `Procfile`, `netlify.toml`, `.husky` | No existen en ninguna rama de ningún repo |
| Railway (`fastcash-backend`) | Integración de GitHub: 26 deployments, todos de `railway-app[bot]` en el entorno `accomplished-enchantment / production`, y los 26 commits son ancestros de `origin/main` (el último, `dec4191`, es `main`). Railway despliega `main`; la rama nueva no existe en el remoto |
| GitHub Pages (`fastcashC2-react`) | `package.json:16-17`: `predeploy`/`deploy` (`gh-pages -d dist`) solo corren a mano. El único workflow es el dinámico `pages-build-deployment`; sus 7 ejecuciones son de la rama `gh-pages`, y el entorno `github-pages` solo admite la rama `gh-pages` (política de rama). Sin deployments de Vercel |
| `FastCash-ia` | Repo **privado**: la API anónima da 404, así que no se pudo ver si tiene integraciones de panel. En archivos: ninguna configuración de despliegue en ninguna rama; `main` no tiene ni `Dockerfile` |
| Hooks y config de git | Sin hooks activos (solo `.sample`), sin `core.hooksPath`, `push.followTags`, `mirror` ni `pushurl`, local ni global |
| Secretos en lo que se sube | Solo `.env*.example`. El token fijo que aparece en docs y referencias de contrato ya es público en `main` (`ApiTokenFilter.java:35`, `AuthService.java:53`) |

### Paso 2: push (hecho, con OK del responsable)

`git push --no-tags -u origin refs/heads/<rama>:refs/heads/<rama>`, sin `--force` ni tags. Las tres salieron como `[new branch]`, rc 0:

| Repo | Rama | Commit remoto |
|---|---|---|
| `fastcash-backend` | `unificacion-backend` | `7cb73c5` |
| `fastcashC2-react` | `preparar-servidor` | `7ff8111` |
| `FastCash-ia` | `preparar-servidor` | `c082b95` |

`main` no cambió en ninguno (`dec4191`, `96dba95`, `ce614ab`). Comprobado 45 s después: el último deployment de Railway sigue siendo `dec4191` (2026-10-10), el backend tiene 0 ejecuciones de Actions, Pages de C2 sigue con 7 (todas de `gh-pages`) y las ramas nuevas tienen 0 checks y 0 statuses. `FastCash-ia` es privado y no se pudo consultar por la API.

### Paso 3: datos de C1 (investigación, solo lectura)

| Dato | Valor | Evidencia |
|---|---|---|
| Repo del frontend de C1 | `Jesus9Rojas/fastcashC1-react` | `package.json:2` `homepage` y `.env:5` `VITE_API_URL=https://fastcash-backend-production.up.railway.app/api` |
| Publicación | GitHub Pages desde la rama `gh-pages` (`gh-pages -d dist`, `package.json:12-13`) | 7 deployments `github-pages` de `gh-pages`; política de rama del entorno = `gh-pages`. Último deploy: `082ecb9`, 2026-08-30 |
| `VITE_BASE` | `/fastcashC1-react/` | `vite.config.js:7`; publicado: `start_url` y `scope` = `/fastcashC1-react/` |
| Nombre PWA | `Rojas Super - Sistema POS` / `Rojas Super` | `https://jesus9rojas.github.io/fastcashC1-react/manifest.webmanifest` (el mismo nombre que C2) |
| URL de Railway de C1 (para la vuelta atrás) | `https://fastcash-backend-production.up.railway.app/api` | En el JS publicado hoy en el Pages de C1 |
| Descartados | `ansufati2211/fastcash-frontend` (JS sin React, Vercel; su origen no está en el CORS de C1) y `fastcash-frontendC2/C3` | `SecurityConfig.java:40-49` en `main` |

**Aviso:** `fastcashC1-react` **no tiene el mismo código** que `fastcashC2-react`: cambian `App.jsx`, `Header`, `Sidebar`, `Layout`, las páginas, los logos y `public/logo-*.png`. Publicar `dist-c1` (código de `fastcashC2-react`) en el Pages de C1 cambiaría el aspecto de C1. Además, `main` de C1 tiene un commit sin publicar (`99b3bcf`, 2026-10-09, estilos y “escaneo con IA”). Lo decide el responsable antes de la fase E.

**Decisión del responsable:** C1 **no** usa `fastcashC2-react`. Se compila desde su propio repo.

### Paso 3: frontends (hecho, commits locales)

| Repo | Commit | Qué |
|---|---|---|
| `fastcashC1-react` (clonado en `./fastcashC1-react`) | `217c9d1` en `preparar-servidor`, **solo local** | Rama creada desde `1594e9d`, no desde `main`. Añade `.env.c1.example` (`VITE_API_URL=https://<dominio>/c1/api`), el script `build:c1` (`--mode c1 --outDir dist-c1`) y `.env.c1`/`dist-c1` en `.gitignore`. No toca estilos ni páginas |
| `fastcashC2-react` | `58d308d` en `preparar-servidor`, **local** (el remoto sigue en `7ff8111`) | Quita `.env.c1.example` y los scripts `build:c1`/`preview:c1`. Corrige los comentarios de `vite.config.js` y `CierreCaja.jsx`. Lint: 0 problemas |

Comprobaciones:
- **Commit publicado:** se compiló `1594e9d` sin cambios y salen los **33 archivos de `gh-pages` (`082ecb9`) idénticos byte a byte**. `gh-pages` solo tiene de más `.env` y `.gitignore`. La hora también cuadra: commit a las 22:28, deploy a las 22:32.
- **Build C1** (dominio de prueba `servidor.prueba`): una sola URL de API, `https://servidor.prueba/c1/api`, y ninguna de Railway. `index.html` y el manifiesto siguen en `/fastcashC1-react/`; el nombre PWA sigue siendo `Rojas Super - Sistema POS`, sin `id` nuevo. Tras normalizar los hashes de los nombres y la URL, los 33 archivos son iguales a los publicados.
- **Build C2:** una sola URL, `https://servidor.prueba/c2/api`, y base `/fastcashC2-react/`.
- **Arreglo del cierre de caja en C1: pendiente.** El parche `2a93705` de C2 no se aplica: se rechaza el fragmento 1, y el `CierreCaja.jsx` de C1 difiere en unas 1089 líneas. C1 sigue enviando `saldoEsperado` (0 si el backend no lo da) como saldo real (`CierreCaja.jsx:47,200`). Tampoco lleva el arreglo de anular (`HistorialVentas.jsx:120` no mira `status`).
- **pnpm 11** se para con `ERR_PNPM_IGNORED_BUILDS` (`core-js`). Se compiló con `node node_modules/vite/bin/vite.js build ...`, sin aprobar scripts. Anotado en el checklist (D.2).
- **Ya estaba antes:** `fastcashC2-react/index.html:5-6` apunta el favicon y el icono de Apple a `/fastcashC1-react/public/logo-*.png` (la ruta de C1). Viene así de `main` y no se tocó.
- Se borraron los `.env.c1`/`.env.c2`, los `dist*` de prueba y un `pnpm-workspace.yaml` que había generado pnpm.

### Paso 4: plantilla de secretos y checklist (hecho)

- `entrega-servidor/.env.servidor.plantilla`, **fuera de los repos**, junto a ellos: cada variable con qué es y de dónde sale, sin valores. `FASTCASH_API_TOKEN`: primero mirar las Variables del servicio de C1 en Railway; si no está (lo esperado, porque `main` no lee esa variable), es el texto fijo de `ApiTokenFilter.java:35` en `main`.
- `CHECKLIST_NOCHE.md`: 0.1 hecho, 0.1b (repo de C1), URL de Railway de C1 en 0.2, fases D y E por repo, `npx gh-pages -d dist-cN` en vez de `pnpm run deploy`, la nota de lo pendiente en C1, R.1 con `pnpm run deploy`, y el apartado final **Antes de apagar Railway** (AR.1-AR.6, plan de vuelta atrás y cambiar la clave de la BD de Railway).
- `DESPLIEGUE.md` §1 y §8: C1 con su propio repo.

### Recorrido local de C1 contra el stack del servidor (2026-12-19)

**Montaje.** Todo en local; nada contra Railway ni producción.
- Stack: `docker-compose.servidor.yml` con `DOMINIO=localhost`, HTTPS en `:8443`, y un env de prueba en el scratchpad (token y clave generados al momento).
- Imagen: `fastcash-backend:servidor` recompilada desde HEAD. La anterior era previa a `fedfd8f`, que cambia `application.properties`.
- BD: `esquema.sql` real con el filtro de `tests/db/initdb/01_esquema_real.sh` (public 13 tablas/24 funciones, cliente2 13/21) y `tests/db/datos/datos_prueba.sql`.
- Frontend: `fastcashC1-react` `preparar-servidor` compilado con `VITE_API_URL=https://localhost:8443/c1/api` y servido con `vite preview` en `http://localhost:4173/fastcashC1-react/`.
- Navegador: Edge real con playwright-core (script fuera de los repos).

| Paso (cajero1) | Resultado |
|---|---|
| Login | OK, `POST /c1/api/auth/login` 200 |
| Abrir caja | OK, `Caja abierta exitosamente` |
| Venta en efectivo | **No existe en C1.** El menú solo tiene Venta Digital (QR), Venta Tarjeta y Transferencias, y las tres piden N° de operación |
| Venta Digital/QR con N° de operación | OK, `B001-00000001` |
| Venta por transferencia con N° de operación | OK, `B001-00000002` |
| Historial | OK, las dos ventas |
| Anular la venta QR | OK, `Venta anulada correctamente`; en el historial figura ANULADO |
| Cierre de caja | OK, `Caja cerrada correctamente`, y vuelve al login |
| Historial tras el cierre | QR ANULADO, transferencia PAGADO, caja CERRADO |
| Llamadas | Las 21 van a `/c1/api`; 0 errores JS |

**Resultado: 12/12 comprobaciones.** Lo pendiente conocido se confirmó:
- 2.ª anulación: el backend responde `status: ERROR`, y C1 la muestra como éxito.
- Cierre: C1 no pide el saldo contado y envía `saldoFinalReal: 0` (diferencia −30.00).

**Solo se escribe en `public`.** Foto de cada tabla y secuencia antes y después: filas, md5 del contenido y `n_tup_ins/upd/del` de `pg_stat_user_tables`.
- `cliente2`: las 13 tablas y las 13 secuencias, iguales.
- `public`: solo cambian `ventas`, `ventadetalle`, `pagosregistrados`, `sesionescaja` y `tiposcomprobante` (correlativo 0 → 2), con sus secuencias.
- El cierre automático de las cajas de ayer de los dos esquemas lo hace el backend al arrancar, antes de la primera foto.

Al terminar se desmontó todo: `down -v`, sin contenedores, volúmenes ni red `fastcash`, puertos 4173 y 8443 libres, y borrados el env de prueba y los `.env.c1`/`dist-c1` temporales.

### Compose sin claves de IA (2026-12-19)

**Problema** (lo encontró el recorrido): `docker compose` no arrancaba sin `GOOGLE_API_KEY`/`IA_API_KEY`, aunque no se usara `--profile ia`. Compose interpola también los servicios de un perfil inactivo, y las variables tenían `:?`.

**Arreglo:** `${GOOGLE_API_KEY:-}` y `${IA_API_KEY:-}`. Si faltan con el perfil, el lector IA ya se niega a arrancar por su cuenta (`main.py:49-57`).

Comprobado con un env **sin** esas dos líneas:
- `config --services` sin perfil: rc 0, `db backend caddy`. Con `--profile ia`: rc 0, también `ia`. Control: la versión anterior (HEAD) falla con `required variable GOOGLE_API_KEY is missing`.
- Las demás obligatorias siguen exigidas: sin `FASTCASH_API_TOKEN`, `config` falla con `Falta FASTCASH_API_TOKEN`.
- Arranque real sin perfil (`up -d --wait`): db, backend y caddy `Healthy`. `/c1` y `/c2/actuator/health` dan `UP`, `/actuator/clientes` da 503 (BD vacía, lo esperado) y `/ia/salud` da 502 (sin IA).
- Con `--profile ia` y sin claves: `up --wait` falla (rc 1, `container fastcash-ia is unhealthy`) y el log dice `Falta la variable de entorno GOOGLE_API_KEY`.

Checklist B.1 y DESPLIEGUE §3.1 actualizados.

### Pendiente a mano (al cierre del 2026-12-19)

1. Subir `fastcashC1-react` `preparar-servidor` (`217c9d1`). Lo tiene que hacer alguien con permiso de escritura en `Jesus9Rojas/fastcashC1-react`: desde esta PC da 403 (ver "Push del 2026-12-19, segunda tanda"). El commit nuevo de `fastcashC2-react` sí se subió.
2. Decidir si se lleva a C1 el arreglo del cierre (saldo contado) y el de anular. Hay que hacerlo a mano sobre su `CierreCaja.jsx` y su `HistorialVentas.jsx`.
3. Dominio y DNS; puertos 80 y 443.
4. Rellenar `.env.servidor` siguiendo `entrega-servidor/.env.servidor.plantilla`.
5. Ventana sin ventas con los dos clientes.
6. Después de migrar: cambiar la clave de la BD de Railway (final de CHECKLIST_NOCHE.md).

### Push del 2026-12-19, segunda tanda

Con OK del responsable: `git push --no-tags -u origin refs/heads/<rama>:refs/heads/<rama>`, sin `--force`.

| Repo | Rama | Resultado |
|---|---|---|
| `fastcash-backend` | `unificacion-backend` | `6d42dfd..1a190c6`, rc 0; después se sube esta corrección |
| `fastcashC2-react` | `preparar-servidor` | `7ff8111..58d308d`, rc 0 |
| `fastcashC1-react` | `preparar-servidor` | **Rechazado**, rc 128: `403 Permission to Jesus9Rojas/fastcashC1-react.git denied to ansufati2211`. La rama queda en local (`217c9d1`) |

Antes del push de C1 se revisó: sin archivos de CI ni despliegue en la rama; el único workflow es el dinámico de Pages, con 7 ejecuciones, todas de `gh-pages`; el entorno `github-pages` solo admite `gh-pages`, y no hay otros deployments.

## Sesión 2026-12-19 (tarde): Cloudflare Tunnel, Neon y respaldo en Render

Decisión del responsable: una sola base en **Neon** para el servidor propio y el respaldo; HTTPS con **Cloudflare**; todo en la rama de pruebas `unificacion-backend`. Guía: `docs/NEON_CLOUDFLARE.md`.

| Cambio | Detalle |
|---|---|
| `docker-compose.servidor.yml` | Sin `db` (la base es Neon) ni `ports`. Nuevo servicio `cloudflared` (`TUNNEL_TOKEN`). Backend con `DATABASE_URL/USER/PASSWORD` de Neon, `verify-full` y `DATABASE_MIN_IDLE=0` |
| `deploy/Caddyfile` | Solo HTTP en `:80`, `auto_https off`, `admin off`. Mismas rutas `/c1`, `/c2`, `/ia` y 404 para el resto |
| `ClientesProperties.validar()` | La app no arranca si la URL de BD usa el pooler de Neon (`-pooler`): con PgBouncer en modo transacción el `search_path` de un cliente podría llegar al otro. Prueba nueva |
| `application.properties` | `minimum-idle` = `DATABASE_MIN_IDLE` (por defecto 1, como antes) y `sslfactory` = `DATABASE_SSLFACTORY` (por defecto `NonValidatingFactory`, como antes) |
| `scripts/migrar-bd.sh` / `.ps1` | Destino Neon; se niegan a restaurar por el pooler |
| `render.yaml` | Respaldo `fastcash-backend-respaldo`, Docker, plan gratuito, misma base |
| `deploy/cloudflare-worker/` | Worker: servidor propio primero y respaldo si no responde (`530/521-523/502/503`; `504/520/524` solo lecturas); cron cada 5 min que despierta el respaldo |

Comprobaciones:
- `mvnw test`: BUILD SUCCESS, 28 pruebas (20 pasan, 8 se saltan porque necesitan Docker y BD).
- Worker: `node --test`, 10/10 con fetch simulado.
- YAML y TOML válidos.
- TLS `verify-full` + `DefaultJavaSSLFactory` (pgjdbc 42.7.5) contra un host real de Neon con un endpoint inventado: pasa TLS y falla en la autenticación, como se esperaba.

**No probado aquí:** esta PC no tiene Docker, ni hay cuentas de Cloudflare, Neon o Render. Falta el recorrido real de la guía, secciones 6 a 8.
