# FastCash: despliegue en servidor propio

> **Cambio del 2026-12-19:** la base ya no está en el servidor sino en **Neon**, el HTTPS lo pone **Cloudflare Tunnel** (sin abrir puertos ni pedir certificado) y hay un respaldo en **Render**. Las partes de esta guía sobre `fastcash-db`, los puertos 80/443, el registro DNS A y Let's Encrypt **ya no aplican**: seguir [NEON_CLOUDFLARE.md](NEON_CLOUDFLARE.md) para eso.

Esta guía es para quien instala FastCash en un servidor nuevo sin conocer el proyecto. La lista corta para la noche de la instalación está en [CHECKLIST_NOCHE.md](CHECKLIST_NOCHE.md).

## 1. Qué se instala

FastCash es un punto de venta con dos clientes, **C1** y **C2**. Hoy cada uno tiene su propio backend en Railway. Los dos usan **la misma base** PostgreSQL de Railway: C1 trabaja en el esquema `public` y C2 en el esquema `cliente2`.

En el servidor nuevo todo corre en Docker, con un solo archivo `docker-compose.servidor.yml`:

| Contenedor | Qué es | Expuesto |
|---|---|---|
| `fastcash-caddy` | Proxy inverso HTTPS (Caddy). Pide y renueva solo el certificado | Puertos 80 y 443 |
| `fastcash-backend` | **Un solo backend** para C1 y C2 (Spring Boot, Java 21). JVM con unos 320 MB de heap | Solo por Caddy |
| `fastcash-db` | PostgreSQL 17 con los esquemas `public` (C1) y `cliente2` (C2) | No (solo la red interna `fastcash-red`) |
| `fastcash-ia` | Lector IA de vouchers (Python, FastAPI, Google Gemini). Opcional | Solo por Caddy |

Rutas públicas, todas por `https://<DOMINIO>`:

| Ruta | Va a | Ejemplo |
|---|---|---|
| `/c1/...` | backend, cliente 1 | `https://<DOMINIO>/c1/api/auth/login` |
| `/c2/...` | backend, cliente 2 | `https://<DOMINIO>/c2/api/auth/login` |
| `/ia/...` | lector IA, sin el prefijo `/ia` | `https://<DOMINIO>/ia/api/extraer-voucher` |
| Cualquier otra | 404 | `/api/...` sin prefijo no se publica |

Los frontends siguen en GitHub Pages. Para ellos solo cambia la URL base del backend. Las rutas, el JSON, el token y los códigos de estado no cambian: se comprobó con 66 pasos de contrato por cliente, contra las respuestas grabadas de los backends originales.

Los repositorios:

| Repo | Rama a instalar | Qué tiene |
|---|---|---|
| `fastcash-backend` | `unificacion-backend` | Backend unificado, `docker-compose.servidor.yml`, `deploy/Caddyfile`, `scripts/migrar-bd.*` y esta guía |
| `FastCash-ia` | `preparar-servidor` | Lector IA y su `Dockerfile` |
| `fastcashC1-react` | `preparar-servidor` | Frontend de C1. La rama sale del commit publicado hoy (`1594e9d`) y solo cambia la URL de la API. **Sin subir** (falta permiso de escritura) |
| `fastcashC2-react` | `preparar-servidor` | Frontend de C2 |
| `fastcash-backendC2` | — | Backend antiguo de C2. **No se usa ni se toca** |

> Desde el 2026-12-19 están subidas `unificacion-backend` y las `preparar-servidor` de `FastCash-ia` y `fastcashC2-react`. La de `fastcashC1-react` sigue en local: la cuenta de esta PC no tiene permiso de escritura en ese repo (403).

## 2. Requisitos

- **Servidor Linux** (Ubuntu 22.04 o 24.04 recomendado) con al menos **2 GB de RAM** y 10 GB de disco libre. Límites de memoria de los contenedores: backend 512 MB, BD 384 MB, IA 256 MB y Caddy 128 MB.
- **Docker Engine 24 o superior** con el plugin `docker compose` v2: `docker compose version`.
- `git`, `curl` y `openssl`.
- **Un dominio** (por ejemplo `api.midominio.com`) con un registro DNS **A** que apunte a la IP pública del servidor. Comprobarlo con `dig +short <DOMINIO>`. Sin esto, Caddy no consigue el certificado.
- **Puertos 80 y 443 abiertos** hacia Internet: firewall del proveedor y `ufw`. El 80 lo usa Let's Encrypt para validar el dominio.
- **Salida** desde el servidor hasta la BD de Railway (host `*.proxy.rlwy.net`, el puerto que indique Railway), solo para la migración.
- Acceso al panel de Railway para leer **la URL pública de la BD** y **el token actual** del backend.

Instalar Docker en Ubuntu:

```bash
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER     # cerrar la sesión y volver a entrar
docker compose version
```

## 3. Variables de entorno

Viven en `.env.servidor`, junto a `docker-compose.servidor.yml`. La plantilla es `.env.servidor.example`. Este archivo **no se versiona** (`.gitignore`) y debe tener permisos `600`. Ningún valor real va en el repositorio ni en esta guía.

### 3.1 Servidor (`.env.servidor`)

| Variable | Obligatoria | Descripción |
|---|---|---|
| `DOMINIO` | Sí | Dominio público del servidor, sin `https://` ni `/`. Caddy pide el certificado para este nombre |
| `DB_NAME` | Sí | Nombre de la base del servidor nuevo (por ejemplo `fastcash`). No tiene que coincidir con el de Railway |
| `DB_USER` | Sí | Usuario de esa base. Es nuevo, no el de Railway |
| `DB_PASSWORD` | Sí | Clave de ese usuario. Larga y aleatoria: `openssl rand -base64 32 \| tr -d '/+='`. Si se cambia después de crear la BD, no tiene efecto (ver 10) |
| `FASTCASH_API_TOKEN` | Sí | Token que devuelve el login y que el backend exige en cada petición. **Debe ser exactamente el mismo valor que usa hoy el backend en Railway**. Si es otro, las sesiones abiertas en los frontends dejan de funcionar. Si falta, el backend no arranca |
| `FASTCASH_CORS_ORIGENES` | Sí | Orígenes de los frontends, separados por comas, sin `/` final. Por ejemplo `https://usuario1.github.io,https://usuario2.github.io`. El navegador bloquea cualquier otro origen. Lo usan el backend y el lector IA |
| `JAVA_OPTS` | No | Opciones de la JVM. Por defecto `-Xms96m -Xmx320m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -Xss512k -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError`. Medido en local: unos 315 MB al arrancar y unos 365 MB tras las pruebas, con un límite de 512 MB |
| `GOOGLE_API_KEY` | Con IA | Clave de Google Gemini (Google AI Studio) para el lector IA. Sin `--profile ia` puede quedar vacía: el compose arranca igual |
| `IA_API_KEY` | Con IA | Clave que el cliente del lector IA envía en el header `X-API-Key`. Nueva y aleatoria: `openssl rand -hex 32`. Sin `--profile ia` puede quedar vacía. Con el perfil y vacía, el lector no arranca y `up --wait` falla |
| `IA_REPO` | No | Carpeta del repo `FastCash-ia`. Por defecto `../FastCash-ia` |
| `HTTP_PUERTO`, `HTTPS_PUERTO` | No | Puertos del host para Caddy. Por defecto 80 y 443. Cambiarlos solo para pruebas |

### 3.2 Variables que el backend lee

El compose ya las rellena a partir de las de arriba. Se listan para entender el backend o para ejecutarlo fuera de este compose.

| Variable | Por defecto | Descripción |
|---|---|---|
| `DATABASE_URL` | — | JDBC de la base compartida: `jdbc:postgresql://HOST:PUERTO/BASE`. En el compose es `jdbc:postgresql://db:5432/${DB_NAME}` |
| `DATABASE_USER`, `DATABASE_PASSWORD` | — | Credenciales de esa base |
| `DATABASE_SSLMODE` | `require` | SSL hacia la BD. El compose usa `disable` porque la BD solo está en la red interna de Docker |
| `C1_DB_SCHEMA`, `C2_DB_SCHEMA` | `public`, `cliente2` | Esquema de cada cliente |
| `C1_DATABASE_URL`/`_USER`/`_PASSWORD`, `C2_...` | — | Solo si algún día cada cliente tiene su propia base. Sobrescriben `DATABASE_*` para ese cliente |
| `FASTCASH_CONEXION_COMPARTIDA` | `true` | Si C1 y C2 están en la misma base, comparten un pool de 10 conexiones. `false` = un pool de 5 por cliente |
| `FASTCASH_API_TOKEN`, `FASTCASH_CORS_ORIGENES` | — | Ver 3.1. Si no se define CORS, el backend usa su lista de siempre (los dos GitHub Pages y localhost) |
| `PORT` | `8080` | Puerto interno |

### 3.3 Variables que el lector IA lee

| Variable | Por defecto | Descripción |
|---|---|---|
| `GOOGLE_API_KEY` | — | Obligatoria. Sin ella no arranca |
| `IA_API_KEY` | — | Obligatoria. Clave del header `X-API-Key`. Sin ella no arranca |
| `IA_CORS_ORIGENES` | vacío | Orígenes permitidos, separados por comas. Vacío = ningún navegador puede llamarlo. El compose le pasa `FASTCASH_CORS_ORIGENES` |
| `IA_MODELO` | `gemini-3.5-flash` | Modelo de Gemini |
| `IA_MAX_MB` | `8` | Tamaño máximo de la imagen |

### 3.4 Variables de la migración (`scripts/migrar-bd.sh` o `.ps1`)

| Variable | Descripción |
|---|---|
| `ORIGEN_URL` | URL de la BD de Railway: `postgresql://USUARIO:CLAVE@HOST:PUERTO/BASE?sslmode=require`. Es la `DATABASE_PUBLIC_URL` del servicio PostgreSQL en el panel de Railway; añadirle `?sslmode=require` |
| `DESTINO_URL` | BD del servidor nuevo: `postgresql://${DB_USER}:${DB_PASSWORD}@db:5432/${DB_NAME}` |
| `RED_DOCKER` | Red Docker para llegar a `db`. En el servidor es `fastcash-red` |
| `ESQUEMAS` | Por defecto `public cliente2` |
| `CARPETA` | Dónde se guardan el volcado y los conteos. Por defecto `./respaldos`. **Tiene datos reales**: está ignorada por git y los archivos quedan con permisos `600` |
| `ARCHIVO` | Volcado a restaurar. Por defecto, el último |
| `IMAGEN_PG` | Por defecto `postgres:17-alpine`, la misma versión mayor que Railway (17.12) |

Las URL se pasan **siempre como variables de entorno**. Nunca aparecen en la línea de comandos, en los archivos ni en la salida: la clave se muestra como `***`.

## 4. Levantar con docker compose

En el servidor, con las dos carpetas una junto a la otra:

```bash
mkdir -p ~/fastcash && cd ~/fastcash
git clone -b unificacion-backend https://github.com/ansufati2211/fastcash-backend.git
git clone -b preparar-servidor  https://github.com/Jesus-Torres1111/FastCash-ia.git
cd fastcash-backend
cp .env.servidor.example .env.servidor && chmod 600 .env.servidor
nano .env.servidor        # rellenar (ver 3.1)
```

Arrancar sin el lector IA:

```bash
docker compose -f docker-compose.servidor.yml --env-file .env.servidor up -d --build --wait
```

Arrancar con el lector IA:

```bash
docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia up -d --build --wait
```

- La primera vez compila el backend dentro de Docker. Tarda de 3 a 6 minutos y necesita Internet (Maven Central).
- `--wait` espera a que el backend responda a su healthcheck.
- Estado: `docker compose -f docker-compose.servidor.yml ps`. Logs: `docker logs -f fastcash-backend`, y también `fastcash-caddy`, `fastcash-db` o `fastcash-ia`.
- Con la BD todavía vacía, el backend arranca y `/actuator/health` da 200. `/actuator/clientes` da **503** con `faltan tablas o funciones` hasta que se haga la migración del punto 6. Es lo esperado.
- Si la red del servidor inspecciona HTTPS (proxy corporativo o antivirus) y la compilación falla al descargar, ver el comentario `ca_extra` del `Dockerfile`. En un servidor normal no hace falta.

Para usar un atajo:

```bash
alias fc='docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia'
fc ps; fc logs -f backend; fc restart backend
```

## 5. HTTPS con proxy inverso

Se usa **Caddy** (`deploy/Caddyfile`) porque obtiene y renueva solo el certificado de Let's Encrypt. Requisitos: el DNS del dominio apunta al servidor y los puertos 80 y 443 están abiertos. Tras el primer arranque, `docker logs fastcash-caddy` debe mostrar `certificate obtained successfully`.

Qué hace el Caddyfile:

- `/c1` y `/c1/*` → `backend:8080`, **sin quitar el prefijo**. El backend lee `/c1` o `/c2`, elige el cliente y quita el prefijo él mismo.
- `/c2` y `/c2/*` → `backend:8080`, igual.
- `/ia/*` → `ia:8000`, **quitando** `/ia` (`handle_path`). Las imágenes pueden pesar hasta 10 MB.
- Cualquier otra ruta → 404. Añade HSTS y `nosniff`, quita el header `Server` y comprime con gzip o zstd.
- HTTP (80) redirige a HTTPS (443).

**Si se prefiere Nginx** (solo si el servidor ya lo tiene): quitar el servicio `caddy` del compose, publicar el backend en `127.0.0.1:8080:8080` y la IA en `127.0.0.1:8000:8000`, obtener el certificado con `certbot --nginx -d <DOMINIO>` y usar:

```nginx
server {
    listen 443 ssl http2;
    server_name <DOMINIO>;
    # ssl_certificate y ssl_certificate_key los añade certbot
    client_max_body_size 10m;
    add_header Strict-Transport-Security "max-age=31536000" always;

    location /c1/ { proxy_pass http://127.0.0.1:8080; include proxy_params; }   # sin barra final: conserva /c1
    location /c2/ { proxy_pass http://127.0.0.1:8080; include proxy_params; }
    location /ia/ { proxy_pass http://127.0.0.1:8000/; include proxy_params; }  # barra final: quita /ia
    location /    { return 404; }
}
server { listen 80; server_name <DOMINIO>; return 301 https://$host$request_uri; }
```

## 6. Migración de la base de datos

Copia **completa** (estructura y datos) de los esquemas `public` y `cliente2` desde Railway a la BD del servidor. La hace `scripts/migrar-bd.sh`, o `scripts/migrar-bd.ps1` en Windows. No hace falta instalar PostgreSQL: usa `pg_dump` y `pg_restore` de la imagen `postgres:17-alpine`.

### 6.1 Ventana sin ventas

Lo que se venda en Railway **después** del volcado no pasa al servidor nuevo. Por eso:

1. Elegir una hora sin ventas y avisar a los dos clientes: **ningún cajero vende** desde el volcado hasta que los frontends apunten al servidor nuevo. Evitar de 23:50 a 00:10, porque a medianoche el backend cierra solo las cajas abiertas.
2. Pedir que se **cierren las cajas** antes de empezar, o anotar cuáles quedan abiertas.
3. Los servicios de Railway **siguen encendidos**: son el plan de vuelta atrás.

El script **detecta** si hubo escrituras: `verificar` vuelve a contar el origen y avisa si cambió desde el volcado.

### 6.2 Ejecutar

En el servidor, desde `fastcash-backend`, con el compose ya levantado (punto 4). Escribir las URL con `read -s` para que no queden en el historial:

```bash
set -a; . ./.env.servidor; set +a
read -rs -p "URL de Railway (DATABASE_PUBLIC_URL): " ORIGEN_URL; echo
export ORIGEN_URL="${ORIGEN_URL}?sslmode=require"   # si la URL ya trae "?", usar "&sslmode=require"
export DESTINO_URL="postgresql://${DB_USER}:${DB_PASSWORD}@db:5432/${DB_NAME}"
export RED_DOCKER=fastcash-red
scripts/migrar-bd.sh todo
```

`todo` ejecuta tres pasos, que también se pueden lanzar uno a uno:

| Paso | Qué hace |
|---|---|
| `volcar` | `pg_dump --format=custom -n public -n cliente2` del origen a `respaldos/fastcash-<fecha>.dump`, y cuenta las filas exactas de cada tabla, el último valor de cada secuencia y el número de tablas, vistas, funciones e índices por esquema |
| `restaurar` | Comprueba que el destino **no tiene tablas** en esos esquemas: no sobrescribe nada. Restaura sin dueños ni permisos de Railway, en **una sola transacción** (si falla, el destino queda vacío) y ejecuta `ANALYZE` |
| `verificar` | Cuenta lo mismo en el destino y lo compara con el origen. Después vuelve a contar el origen para detectar ventas durante la ventana |

Salida esperada, con otros números:

```
Volcando postgresql://***@xxx.proxy.rlwy.net:PUERTO/railway?sslmode=require (esquemas: public cliente2) -> ./respaldos/fastcash-20261219-230501.dump
  volcado: 2.1M; conteos del origen en ./respaldos/fastcash-20261219-230501.dump.conteos-origen.txt
  tablas contadas: 26
Restaurando ./respaldos/fastcash-20261219-230501.dump en postgresql://***@db:5432/fastcash
  restaurado y analizado
Comparando conteos (origen al volcar vs destino):
  IGUALES: 26 tablas, 26 secuencias
  objetos  cliente2 = 13 tablas, 2 vistas, 21 funciones, 18 indices
  objetos  public = 13 tablas, 2 vistas, 24 funciones, 18 indices
  El origen no cambio desde el volcado (no hubo escrituras en la ventana)
VERIFICACION OK
```

Si sale `ATENCION: el ORIGEN cambio despues del volcado`, hubo ventas durante la ventana. Hay que vaciar el destino y repetir con las ventas detenidas:

```bash
docker compose -f docker-compose.servidor.yml --env-file .env.servidor stop backend
docker exec fastcash-db psql -U "$DB_USER" -d "$DB_NAME" -c "DROP SCHEMA cliente2 CASCADE; DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
scripts/migrar-bd.sh todo
docker compose -f docker-compose.servidor.yml --env-file .env.servidor start backend
```

Protecciones del script: no restaura en un host de Railway, ni sobre una BD con tablas, ni si `DESTINO_URL` es igual a `ORIGEN_URL`. **Nunca escribe en el origen.**

## 7. Verificación

```bash
set -a; . ./.env.servidor; set +a
H="Authorization: Bearer $FASTCASH_API_TOKEN"
curl -s -H "$H" https://$DOMINIO/c1/actuator/health      # {"status":"UP"}
curl -s -H "$H" https://$DOMINIO/c2/actuator/health      # {"status":"UP"}
curl -s -H "$H" https://$DOMINIO/c1/actuator/clientes    # 200 y los dos clientes UP
curl -s -H "$H" https://$DOMINIO/c1/api/maestros/categorias   # categorías reales de C1
curl -s -H "$H" https://$DOMINIO/c2/api/maestros/categorias   # categorías reales de C2
curl -s https://$DOMINIO/ia/salud                        # {"status":"UP"} (solo con el lector IA)
```

- `/actuator/health` es solo *liveness*: la app responde, pero no mira la BD.
- `/actuator/clientes` revisa la conexión, el esquema, las tablas y las funciones de **cada** cliente. Da 200 si los dos están bien y 503 si alguno falla, e indica cuál. Respuesta esperada: `{"status":"UP","clientes":{"c1":{"status":"UP","esquema":"public",...},"c2":{"status":"UP","esquema":"cliente2",...}}}`.
- Las rutas del backend piden el token, salvo el login.

Después, una prueba real desde cada frontend (punto 8): entrar, abrir caja, hacer una venta pequeña, anularla y revisar el historial.

## 8. Cambio de URL en cada frontend

Cada cliente tiene **su propio repo**, con su código y su estilo. Los dos están en la rama `preparar-servidor`:

| Cliente | Repo | Archivo (copiar desde el `.example`) | `VITE_API_URL` | Se publica en |
|---|---|---|---|---|
| C1 | `Jesus9Rojas/fastcashC1-react` | `.env.c1` | `https://<DOMINIO>/c1/api` | `https://jesus9rojas.github.io/fastcashC1-react/` |
| C2 | `Jesus9Rojas/fastcashC2-react` | `.env.c2` | `https://<DOMINIO>/c2/api` | `https://jesus9rojas.github.io/fastcashC2-react/` |

```bash
cd fastcashC1-react && cp .env.c1.example .env.c1   # rellenar VITE_API_URL
pnpm install && pnpm run build:c1                   # genera dist-c1/
npx gh-pages -d dist-c1                             # publicar (no "pnpm run deploy")
cd ../fastcashC2-react && cp .env.c2.example .env.c2
pnpm install && pnpm run build:c2                   # genera dist-c2/
npx gh-pages -d dist-c2
```

`pnpm run deploy` **no** sirve aquí: su `predeploy` recompila con el `.env` de Railway. Por eso mismo es el comando de la vuelta atrás. El frontend de C1 no lleva los arreglos de `fastcashC2-react` (estado `ERROR` al anular y saldo contado al cerrar), porque no se aplicaban limpios a su código: se comporta como hoy.

Cada `dist-*` se publica en el GitHub Pages de su cliente, igual que hoy. Hacerlo **de uno en uno**: primero un cliente, probarlo y después el otro. El `.env` de producción actual no se toca.

- Si un cajero tenía la sesión abierta, sigue funcionando, porque el token es el mismo. Si algo falla, cerrar sesión y volver a entrar.
- La app es una PWA. Si un móvil sigue llamando a Railway, cerrar y abrir la app, o recargar la página dos veces.

## 9. Vuelta atrás a Railway

Los servicios de Railway (los dos backends y la BD) **no se apagan ni se modifican** hasta confirmar que el servidor nuevo funciona varios días.

Para volver atrás:

1. Publicar de nuevo en cada GitHub Pages la versión anterior del frontend. Se puede recompilar con `VITE_API_URL` apuntando a la URL de Railway de ese cliente, que se anota antes de empezar (checklist, paso 0).
2. Comprobar en un navegador que la app llama a Railway: en DevTools, pestaña Red.
3. Dejar el servidor nuevo encendido o pararlo con `docker compose -f docker-compose.servidor.yml --env-file .env.servidor stop`. **No borrar** el volumen `fastcash-pgdata`.

> **Importante:** las ventas hechas en el servidor nuevo **no están** en Railway. Si se vuelve atrás después de haber vendido en el servidor nuevo, esas ventas hay que pasarlas a mano o con una migración inversa. Esa migración **no está automatizada**: el script se niega a escribir en Railway a propósito. Por eso conviene decidir pronto (en las primeras horas) si se vuelve atrás.

## 10. Operación

- **Respaldo diario** recomendado. Ejemplo de `crontab -e` en el servidor:
  `30 3 * * * cd ~/fastcash/fastcash-backend && docker exec fastcash-db pg_dump -U fastcash -Fc fastcash > respaldos/diario-$(date +\%u).dump`
  Guarda los últimos 7 días. Copiarlo también fuera del servidor.
- **Actualizar el backend:** `git pull` y `docker compose ... up -d --build --wait backend`.
- **Cambiar la clave de la BD:** `DB_PASSWORD` solo se aplica al crear el volumen. Para cambiarla: `docker exec -it fastcash-db psql -U <DB_USER> -d <DB_NAME> -c "ALTER USER <DB_USER> PASSWORD '<nueva>'"`, actualizar `.env.servidor` y `up -d backend`.
- **Memoria:** `docker stats`. Si el backend se reinicia por falta de memoria (`docker inspect fastcash-backend` muestra `OOMKilled`), subir `mem_limit` o bajar `-Xmx`.

## 11. Lector IA (`/ia`)

Servicio aparte (`FastCash-ia`, rama `preparar-servidor`). Lee la foto de un voucher (Yape, Plin, transferencia) con Google Gemini y devuelve sus datos. Se levanta con `--profile ia` y Caddy lo publica en `https://<DOMINIO>/ia/`.

- **Autenticación:** todas las rutas salvo `/salud` exigen el header `X-API-Key: <IA_API_KEY>`. Sin él, o con un valor incorrecto, responde 401.
- **CORS:** solo los orígenes de `IA_CORS_ORIGENES`, la misma lista que el backend.
- **Petición:** `POST https://<DOMINIO>/ia/api/extraer-voucher`, `multipart/form-data` con el campo `file` (imagen de hasta `IA_MAX_MB`).
- **Respuesta 200** (formato fijo):

  ```json
  {"operacion": "12345678", "monto": 15.5, "banco": "YAPE", "fecha": "2026-12-19 14:35", "titular_pagador": "Juan Perez"}
  ```

  `titular_pagador` es **quien paga** (quien envía el dinero), no quien lo recibe. Un dato que no aparece llega como `""`; `monto` llega como `null`.
- **Errores:** `{"detail": "..."}` con el motivo: 400 (no es una imagen), 401 (clave), 413 (imagen grande), 502 (Gemini falló, con el detalle del error) y 500 (error interno, con su tipo y mensaje).
- **Salud:** `GET https://<DOMINIO>/ia/salud` → `{"status":"UP"}`. No llama a Gemini.
- **Pruebas** sin llamar a Gemini (cliente simulado): en `FastCash-ia`, `pip install -r requirements.txt -r requirements-dev.txt && python -m pytest -q` (18 pruebas).
- **Memoria** medida: unos 60 MB.

Hoy **ningún frontend llama todavía al lector IA**: `fastcashC2-react` no lo usa. Cuando un frontend lo use, sería así:

```js
const datos = new FormData();
datos.append('file', archivo);
const r = await fetch(`${import.meta.env.VITE_IA_URL}/api/extraer-voucher`, {
  method: 'POST', headers: { 'X-API-Key': import.meta.env.VITE_IA_KEY }, body: datos,
});
```

> **Aviso:** una clave dentro de un frontend público se puede leer desde el navegador. `IA_API_KEY` evita el uso anónimo y casual, y CORS bloquea otras webs, pero no protege de alguien que copie la clave. Si hace falta más, que sea el backend quien llame a la IA (cambio pendiente de decidir).

## 12. Riesgos pendientes

| Riesgo | Qué hacer |
|---|---|
| **Ventas durante la ventana** de migración | Coordinar con los clientes. El script lo detecta (`verificar`) |
| **Vuelta atrás tras vender en el servidor nuevo** | Las ventas nuevas no están en Railway. Decidir pronto; la migración inversa es manual |
| **Contraseñas antiguas en el historial de GitHub** (S4, S7) | Cambiarlas si siguen en uso. Quitarlas del código no las borra del historial |
| **Token único para los dos clientes**; `/api/caja/estado` devuelve el hash de la contraseña | Igual que hoy, a propósito. Corregirlo cambia el contrato |
| **Mensajes internos de PostgreSQL** en algunas respuestas de error | Igual que hoy |
| **Errores de negocio con HTTP 200** (por ejemplo, anular dos veces da `status: ERROR`) | El frontend de la rama `preparar-servidor` ya mira `status` |
| **Cierre de caja C1:** la función real no devuelve `saldoesperadoencaja` | El frontend nuevo pide al cajero el saldo contado en vez de enviar 0 |
| **Clave del lector IA visible** en el frontend | Ver 11 |
| **Sin migraciones versionadas:** la estructura solo vive en la BD y en el volcado | Valorar Flyway con `esquema.sql` como línea base |
| **Un solo servidor:** si cae, caen los dos clientes y la BD | Respaldo diario fuera del servidor (10) y Railway como respaldo mientras dure la transición |
| **Pool compartido** de 10 conexiones | Un pico de un cliente puede ocupar conexiones del otro. Si pasa, `FASTCASH_CONEXION_COMPARTIDA=false` |
| **Certificado:** si el DNS no apunta o el puerto 80 está cerrado, no hay HTTPS | Revisar `docker logs fastcash-caddy` |
