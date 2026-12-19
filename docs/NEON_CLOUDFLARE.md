# FastCash: servidor propio con Cloudflare, base en Neon y respaldo en Render

> **Esta guía reemplaza** las partes de [DESPLIEGUE.md](DESPLIEGUE.md) y [CHECKLIST_NOCHE.md](CHECKLIST_NOCHE.md) que hablan de la base en el servidor (`fastcash-db`), de abrir los puertos 80/443, del registro DNS A y del certificado de Let's Encrypt. Lo demás de esas guías sigue valiendo: variables del backend, rutas `/c1` y `/c2`, migración con ventana sin ventas, cambio de URL en los frontends y lector IA.
>
> Rama: `unificacion-backend` (rama de pruebas). Nada de esto toca `main` ni Railway.

## 1. Cómo queda

```
Frontends (GitHub Pages)
      │  https://api.<dominio>/c1/api/...   y   /c2/api/...
      ▼
Cloudflare Worker  "fastcash-api"   (deploy/cloudflare-worker/)
      ├── normal ──────► https://origen.<dominio>  ──túnel──► tu servidor
      │                    cloudflared → Caddy :80 → backend :8080 ──┐
      │                                                               ├──► Neon (PostgreSQL)
      └── si tu servidor no responde ──► Render (plan gratuito) ──────┘     una sola base
```

- **Una sola base: Neon.** El servidor propio y el respaldo usan la misma. No hay que sincronizar datos ni juntarlos al volver: da igual qué servidor atendió cada venta.
- **HTTPS lo pone Cloudflare.** En tu servidor no se abre ningún puerto: `cloudflared` sale hacia Cloudflare y las peticiones vuelven por el túnel.
- **Respaldo en Render**, con la misma imagen Docker. Duerme mientras no se usa. Cuando tu servidor cae, el Worker lo despierta y le manda las peticiones.
- **Costo:** el dominio. Cloudflare (túnel y Worker), Neon y Render se usan en sus planes gratuitos. **Revisa los límites actuales** de cada plan antes de empezar: cambian con frecuencia.

## 2. Qué pasa cuando algo falla

| Situación | Qué ve el cajero |
|---|---|
| Tu servidor (o su internet) se cae | La primera petición tarda **~1 minuto** (Render despierta). Después funciona normal desde el respaldo |
| Tu servidor vuelve | El Worker vuelve a usarlo solo, en la siguiente petición. Render se duerme a los ~15 min |
| El backend se reinicia (actualización) | Igual que una caída corta: las peticiones van al respaldo mientras tanto |
| Neon se cae | No funciona ninguno de los dos (es la única base). Es un servicio gestionado; ver respaldos diarios en 9 |
| Cloudflare se cae | No funciona nada (el dominio pasa por Cloudflare) |

**Escrituras repetidas.** El Worker solo repite una venta, apertura, cierre o anulación en el respaldo si el servidor propio **no la recibió** (túnel caído, `530`), o si no había backend detrás (`502`/`503`). Si el servidor tardó demasiado (`504`), **no** la repite: podría estar procesándola. Además, la base ya rechaza una venta con el mismo N° de operación (`FRAUDE DETECTADO`), abrir una caja ya abierta y anular dos veces.

## 3. Neon (la base)

1. Crear cuenta y proyecto en neon.com:
   - **PostgreSQL 17**, la misma versión que Railway.
   - **Región: AWS US East 1 (N. Virginia).** Medido el 2026-12-19 desde la red del servidor (conexión TCP): São Paulo 88 ms, Virginia 95 ms, Ohio 112 ms, Oregon 162 ms.
     - Para el servidor propio, São Paulo y Virginia casi empatan.
     - El respaldo de Render está en Virginia (no hay región en Sudamérica). Con Neon en Virginia queda a 1–2 ms de la base; con São Paulo, a ~120 ms por consulta, justo durante una caída.
2. En **Connect**, **desactivar "Connection pooling"**. La URL buena **no** lleva `-pooler`.
   - Por qué: cada conexión fija el esquema del cliente (`public` = C1, `cliente2` = C2). El pooler reparte las transacciones entre conexiones y ese ajuste se pierde o pasa al otro cliente. **El backend no arranca** si la URL tiene `-pooler`, y el script de migración tampoco restaura.
3. Anotar host, base, usuario y clave. Para el backend van separados:
   - `DATABASE_URL=jdbc:postgresql://ep-xxxx.REGION.aws.neon.tech/neondb`
   - `DATABASE_USER=...` y `DATABASE_PASSWORD=...`
4. Para la migración (formato `psql`):
   - `postgresql://USUARIO:CLAVE@ep-xxxx.REGION.aws.neon.tech/neondb?sslmode=require`

**SSL.** El servidor y Render usan `verify-full`: se comprueba el certificado de Neon y su nombre. Comprobado el 2026-12-19 contra un host real de Neon con el driver del proyecto (42.7.5): la conexión pasa TLS y llega a la autenticación. Si algún día falla por SSL, la salida temporal es `DATABASE_SSLMODE=require` y `DATABASE_SSLFACTORY=org.postgresql.ssl.NonValidatingFactory` (cifrado, pero sin comprobar el certificado).

**Horas de cómputo.** El plan gratuito de Neon da un número limitado de horas al mes y se suspende cuando no se usa. Por eso el backend usa `DATABASE_MIN_IDLE=0`: no deja conexiones abiertas sin uso (se cierran a los 30 s) y Neon puede suspenderse de noche. Al reanudarse, la primera consulta tarda un poco más (normalmente menos de un segundo).

## 4. Migrar los datos de Railway a Neon

Igual que [DESPLIEGUE.md §6](DESPLIEGUE.md#6-migración-de-la-base-de-datos), con ventana sin ventas. Solo cambia el destino. No hace falta red Docker:

```bash
read -rs -p "URL de Railway (DATABASE_PUBLIC_URL): " ORIGEN_URL; echo
export ORIGEN_URL="${ORIGEN_URL}?sslmode=require"
read -rs -p "URL de Neon (directa, sin -pooler, con ?sslmode=require): " DESTINO_URL; echo
export DESTINO_URL
unset RED_DOCKER
scripts/migrar-bd.sh todo
```

**Esperado:** `VERIFICACION OK`, con `public` = 13 tablas/24 funciones y `cliente2` = 13 tablas/21 funciones.

- El script se niega a restaurar sobre una base con tablas, en Railway o por el pooler.
- La base de Neon recién creada está vacía, así que sirve tal cual.

## 5. Cloudflare: dominio y túnel

1. El dominio tiene que estar en Cloudflare (nameservers de Cloudflare en tu registrador).
2. **Zero Trust → Networks → Tunnels → Create a tunnel → Cloudflared.** Copiar el **token** (el texto largo que va después de `--token`).
3. En el túnel, **Public Hostname**:
   - Subdominio `origen`, servicio **HTTP**, URL `caddy:80` (con `docker-compose.servidor.yml`; con Portainer, ver sección 12).
   - Queda `https://origen.<dominio>`. Es la dirección del servidor propio que usa el Worker.
4. **SSL/TLS → Edge Certificates:** activar "Always Use HTTPS".
5. **No** activar "Under Attack" ni "Bot Fight Mode": bloquean las llamadas `fetch` de los frontends.

## 6. Levantar el servidor propio

```bash
git clone -b unificacion-backend https://github.com/ansufati2211/fastcash-backend.git
cd fastcash-backend
cp .env.servidor.example .env.servidor && chmod 600 .env.servidor
nano .env.servidor
docker compose -f docker-compose.servidor.yml --env-file .env.servidor up -d --build --wait
```

Qué va en `.env.servidor`:
- `TUNNEL_TOKEN`
- `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` (Neon)
- `FASTCASH_API_TOKEN`: el mismo de Railway
- `FASTCASH_CORS_ORIGENES`: en minúsculas, por ejemplo `https://jesus9rojas.github.io`

Contenedores: `fastcash-backend`, `fastcash-caddy`, `fastcash-cloudflared` y, con `--profile ia`, `fastcash-ia`. **Ya no hay `fastcash-db`.**

Comprobar (sustituir `<dominio>`):

```bash
set -a; . ./.env.servidor; set +a
H="Authorization: Bearer $FASTCASH_API_TOKEN"
docker logs fastcash-cloudflared 2>&1 | grep -i "registered tunnel connection"   # 1 a 4 lineas
curl -s -H "$H" https://origen.<dominio>/c1/actuator/health      # {"status":"UP"}
curl -s -H "$H" https://origen.<dominio>/c1/actuator/clientes    # 200, c1 y c2 UP (consulta Neon)
curl -s -o /dev/null -w '%{http_code}\n' https://origen.<dominio>/api/maestros/turnos   # 404: sin prefijo no se publica
```

## 7. Respaldo en Render

1. render.com → **New → Blueprint** → este repo, rama `unificacion-backend`. Lee `render.yaml`: servicio `fastcash-backend-respaldo`, Docker, plan gratuito.
2. Rellenar en el panel los valores marcados como secretos: `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`, `FASTCASH_API_TOKEN` y `FASTCASH_CORS_ORIGENES`. Son **los mismos** que en `.env.servidor`.
3. La primera compilación tarda unos minutos. Anotar la URL que da Render (`https://fastcash-backend-respaldo.onrender.com` o parecida).
4. Comprobar:
   - `curl -s -H "$H" https://<url-render>/c1/actuator/clientes` → 200 con c1 y c2 UP.
   - Si dormía, la primera vez tarda ~1 min.

**Memoria:** el plan gratuito tiene 512 MB. El backend mide unos 315–365 MB (JVM limitada en el `Dockerfile`).

**Cada `git push`** a `unificacion-backend` vuelve a desplegar el respaldo. Así queda con el mismo código que el servidor.

## 8. Worker de Cloudflare (el que decide)

En `deploy/cloudflare-worker/`. En cualquier PC con Node 20 o superior:

```bash
cd deploy/cloudflare-worker
node --test                       # 10 pruebas, sin Cloudflare
nano wrangler.toml                # cambiar api.tudominio.com, origen.tudominio.com y la URL de Render
npx wrangler login
npx wrangler secret put FASTCASH_API_TOKEN     # el mismo token (lo usa el cron para revisar la salud)
npx wrangler deploy
```

- `routes` con `custom_domain = true`: Cloudflare crea solo el DNS de `api.<dominio>` y lo apunta al Worker.
- El **cron** (`*/5 * * * *`) revisa `origen.<dominio>/c1/actuator/health`. Si no responde, despierta el respaldo. Así la espera de ~1 min suele pasar antes de que un cajero lo note.
- Cada respuesta lleva el header `X-FastCash-Servidor`: `primario`, `respaldo` o `ninguno`. En DevTools → Red se ve quién atendió.
- Sin `RESPALDO` en `wrangler.toml`, el Worker solo reenvía al servidor propio.

Comprobar:

```bash
curl -si -H "$H" https://api.<dominio>/c1/actuator/health | grep -i -E "^HTTP|x-fastcash-servidor"   # 200, primario
docker compose -f docker-compose.servidor.yml --env-file .env.servidor stop cloudflared   # simular caida
curl -si -H "$H" https://api.<dominio>/c1/api/maestros/turnos | grep -i -E "^HTTP|x-fastcash-servidor"  # 200, respaldo (~1 min la 1.a vez)
docker compose -f docker-compose.servidor.yml --env-file .env.servidor start cloudflared
curl -si -H "$H" https://api.<dominio>/c1/actuator/health | grep -i x-fastcash-servidor             # primario otra vez
```

## 9. Frontends

Igual que [DESPLIEGUE.md §8](DESPLIEGUE.md#8-cambio-de-url-en-cada-frontend). La URL apunta al **Worker**, no a `origen`:

| Cliente | `VITE_API_URL` |
|---|---|
| C1 | `https://api.<dominio>/c1/api` |
| C2 | `https://api.<dominio>/c2/api` |

No hace falta ningún otro cambio en los frontends. Si la primera petición tras una caída tarda ~1 min, es Render despertando.

## 10. Operación

- **Respaldo diario de Neon** (aparte de los respaldos propios de Neon). En el servidor, `crontab -e`:

  ```
  30 3 * * * cd ~/fastcash-backend && set -a && . ./.env.neon-respaldo && set +a && scripts/migrar-bd.sh volcar >> respaldos/cron.log 2>&1
  ```

  - `.env.neon-respaldo` (permisos `600`, ignorado por git) tiene solo `ORIGEN_URL=postgresql://...neon.tech/neondb?sslmode=require`.
  - Deja un `.dump` por día en `respaldos/`. Borrar los viejos y copiarlos fuera del servidor de vez en cuando.
- **Actualizar:**
  1. `git pull && docker compose -f docker-compose.servidor.yml --env-file .env.servidor up -d --build --wait backend`. Mientras reinicia, atiende el respaldo.
  2. `git push` a la rama; Render se actualiza solo.
- **Cierre automático a medianoche:** lo ejecuta cada backend que esté despierto. Si a las 00:00 están los dos, la segunda ejecución ya no encuentra cajas que cerrar. Es lo esperado si la función solo cierra cajas abiertas; no se ha probado con los dos a la vez.

## 11. Probar en local sin Cloudflare ni Neon

El compose del servidor necesita el túnel y Neon. Para probar el backend en tu PC sigue valiendo `docker-compose.yml`, que usa la BD local de pruebas (ver [ANALISIS_UNIFICACION.md §10.8](ANALISIS_UNIFICACION.md#108-cómo-repetir-las-pruebas)). El backend queda en `http://127.0.0.1:8080/c1/...`.

## 12. Portainer (en vez de `docker compose` por consola)

Usa `docker-compose.portainer.yml` (más simple). `docker-compose.servidor.yml` es la alternativa por consola: lleva Caddy y su propio túnel, y monta `deploy/Caddyfile` desde el disco, que Portainer no tiene.

**Contenedores: 1** (2 si no tienes ya un túnel de Cloudflare en el servidor).

| Contenedor | Qué hace | RAM (límite / real aprox.) |
|---|---|---|
| `fastcash-backend` | Backend de C1 y C2 (Java). Escucha en `127.0.0.1:8081` | 512 MB / ~350 MB |
| `fastcash-cloudflared` | **Opcional**: túnel nuevo. Solo con `COMPOSE_PROFILES=tunel` y `TUNNEL_TOKEN` | 128 MB / ~30 MB |

**Sin Caddy.** En `docker-compose.servidor.yml` Caddy solo filtraba rutas, y con un túnel no hace falta: el backend ya comprime las respuestas y pide el token en todas las rutas (salvo el login). Lo único que cambia: `/api/...` sin prefijo `/c1` o `/c2` también responde (como C1). Es el mismo comportamiento que tiene hoy el backend en Railway.

No hay base de datos (es Neon). El lector IA **no** va en este stack: necesita el repo `FastCash-ia` y hoy ningún frontend lo usa.

### Si ya tienes un túnel de Cloudflare en el servidor (sin `TUNNEL_TOKEN`)

No hace falta token ni túnel nuevo: se añade una ruta al túnel que ya funciona.

1. Cloudflare → **Zero Trust → Networks → Tunnels** → tu túnel existente → **Public Hostname → Add**.
2. Subdominio `origen` (dominio: el tuyo), servicio **HTTP**, URL `localhost:8081`. Guardar.
   - Esa URL funciona si `cloudflared` corre **directamente en el servidor** (servicio del sistema). Con el perfil `tunel` del stack, el destino es `backend:8080`.
   - Si `cloudflared` corre **en un contenedor**, `localhost` es el propio contenedor y no llega. Opciones: poner `IP_LOCAL=0.0.0.0` en el stack y usar `http://<IP del servidor>:8081` (cerrar ese puerto en el firewall para fuera), o conectar ese contenedor a la red `fastcash-red` y usar `backend:8080`.
3. Si el tráfico pasa por **Nginx** (Nginx → apps), apunta un `server_name origen.<dominio>` a `proxy_pass http://127.0.0.1:8081;` con `proxy_set_header Host $host;`.
4. Comprobar en el servidor: `curl -si http://127.0.0.1:8081/c1/actuator/health` → `401` sin token y `200` con `-H "Authorization: Bearer <token>"`. Y desde fuera: `https://origen.<dominio>/c1/actuator/health`.
5. Si `8081` ya lo usa otra app, define `PUERTO_LOCAL` con otro número (y úsalo en el paso 2).

**Pasos en Portainer:**
1. **Stacks → Add stack** → nombre `fastcash` → método **Repository**.
2. Repository URL: `https://github.com/ansufati2211/fastcash-backend`. Reference: `refs/heads/unificacion-backend`. Compose path: `docker-compose.portainer.yml`. (El repo es público: no hace falta autenticación.)
3. **Environment variables:**

   | Variable | Valor |
   |---|---|
   | `DATABASE_URL` | `jdbc:postgresql://ep-xxxx.us-east-1.aws.neon.tech/neondb` (sin `-pooler`) |
   | `DATABASE_USER` | usuario de Neon |
   | `DATABASE_PASSWORD` | clave de Neon |
   | `FASTCASH_API_TOKEN` | el token de la app (**no es una clave de Railway**; ver abajo) |
   | `FASTCASH_CORS_ORIGENES` | `https://jesus9rojas.github.io` (minúsculas) |
   | `PUERTO_LOCAL` | solo si `8081` está ocupado |
   | `COMPOSE_PROFILES` y `TUNNEL_TOKEN` | **solo** si no tienes túnel y quieres que el stack cree uno (`COMPOSE_PROFILES=tunel`) |

4. **Deploy the stack.** La primera vez compila el backend: tarda de 3 a 6 minutos.
5. Revisar en **Containers** que `fastcash-backend` salga `healthy`.

**Sobre `FASTCASH_API_TOKEN`.** No es una clave de Railway ni de ninguna API externa: es el "pase" que el propio backend entrega al iniciar sesión y que el frontend envía después en cada petición (`Authorization: Bearer ...`). Hoy, en `main`, es un texto fijo escrito en el código (`ApiTokenFilter.java`, línea 35), por eso Railway no tiene una variable con él. En la rama de unificación se movió a esta variable. Dos opciones:
- **El mismo texto de siempre:** las sesiones abiertas en los celulares siguen funcionando.
- **Uno nuevo y largo** (`openssl rand -hex 32`): es más seguro, porque el actual está en un repo público. Todos tendrán que volver a iniciar sesión. Solo sirve si el frontend usa el token que recibe en el login (no se pudo comprobar aquí porque su código no está en esta carpeta).

**Railway en este proyecto:** solo se usa **una vez**, para copiar los datos a Neon (`DATABASE_PUBLIC_URL` en el script de migración). Después ya no interviene en nada.

**Actualizar:** en el stack, **Pull and redeploy**. Mientras reinicia, atiende el respaldo de Render.

**Las claves quedan guardadas en Portainer** (visibles para quien administre el panel). No las pongas en el repo.
