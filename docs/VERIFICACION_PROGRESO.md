# Progreso: preparación para servidor propio

Registro para retomar si la sesión se corta. Todo en local: sin push, sin Railway y sin BD de producción.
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
