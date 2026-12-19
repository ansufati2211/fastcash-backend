# Checklist de la instalación (esta noche)

> **Cambio del 2026-12-19:** la base ya no está en el servidor sino en **Neon**, el HTTPS lo pone **Cloudflare Tunnel** (sin abrir puertos ni pedir certificado) y hay un respaldo en **Render**. Las partes de esta guía sobre `fastcash-db`, los puertos 80/443, el registro DNS A y Let's Encrypt **ya no aplican**: seguir [NEON_CLOUDFLARE.md](NEON_CLOUDFLARE.md) para eso.

Seguir en orden y marcar cada casilla. Si un paso no da el resultado esperado, **parar** y revisar [DESPLIEGUE.md](DESPLIEGUE.md) antes de seguir. Mientras no se cambien los frontends (fase E), los clientes siguen usando Railway, así que hasta ese momento parar no afecta a nadie.

Convenciones:
- `<DOMINIO>` es el dominio del servidor. Los comandos `$` se ejecutan en el servidor, en `~/fastcash/fastcash-backend`, salvo que se diga otra cosa.
- Railway **no se apaga ni se modifica** en ningún paso.

---

## Fase 0: antes de empezar (de día)

- [x] **0.1 Ramas subidas** (2026-12-19): `unificacion-backend` (fastcash-backend) y `preparar-servidor` (FastCash-ia y fastcashC2-react). Subirlas no disparó ningún despliegue (ver VERIFICACION_PROGRESO.md, pasos 1 y 2).
  `$ git ls-remote --heads https://github.com/ansufati2211/fastcash-backend.git unificacion-backend`
  **Esperado:** una línea con un hash y `refs/heads/unificacion-backend`.
- [ ] **0.1b Frontend de C1.** C1 tiene **su propio repo**, `Jesus9Rojas/fastcashC1-react`. Su rama `preparar-servidor` (`217c9d1`) sale de `1594e9d`, el commit publicado hoy, no de `main`. **No** se usa `fastcashC2-react` para C1.
  **Sin subir:** el push del 2026-12-19 dio `403 Permission ... denied to ansufati2211`. Tiene que hacerlo alguien con permiso de escritura en ese repo (`Jesus9Rojas` o un colaborador): `git push --no-tags -u origin refs/heads/preparar-servidor:refs/heads/preparar-servidor`. Si no, la fase D de C1 se hace desde la copia local.
  `$ git ls-remote --heads https://github.com/Jesus9Rojas/fastcashC1-react.git preparar-servidor`
- [ ] **0.2 Anotar las URL actuales de Railway** de cada frontend, para volver atrás. Son el `VITE_API_URL` del `.env` versionado de cada repo.
  **Esperado:** C1 = `https://fastcash-backend-production.up.railway.app/api` (`fastcashC1-react/.env`) y C2 = `https://fastcash-backendc2-production.up.railway.app/api` (`fastcashC2-react/.env`).
- [ ] **0.3 Conseguir los secretos** (no escribirlos en chats ni en el repo): el token actual del backend (`FASTCASH_API_TOKEN`), la `DATABASE_PUBLIC_URL` de la BD en Railway y, si se instala la IA, la `GOOGLE_API_KEY`.
  **Esperado:** los tres valores a mano, en un gestor de contraseñas.
- [ ] **0.4 DNS.** Crear el registro A de `<DOMINIO>` con la IP del servidor.
  `$ dig +short <DOMINIO>`
  **Esperado:** la IP pública del servidor.
- [ ] **0.5 Avisar a los clientes** de la ventana sin ventas (por ejemplo de 22:30 a 23:30, **nunca** cerca de las 00:00) y de que cierren caja antes.
  **Esperado:** confirmación de los dos clientes.

## Fase A: preparar el servidor

- [ ] **A.1 Docker.**
  `$ docker version --format '{{.Server.Version}}' && docker compose version --short`
  **Esperado:** Docker 24 o superior y Compose 2.x. Si falta: `curl -fsSL https://get.docker.com | sudo sh && sudo usermod -aG docker $USER`, cerrar la sesión y volver a entrar.
- [ ] **A.2 Firewall.**
  `$ sudo ufw allow 22/tcp && sudo ufw allow 80/tcp && sudo ufw allow 443/tcp && sudo ufw --force enable && sudo ufw status`
  **Esperado:** `22/tcp`, `80/tcp` y `443/tcp` en `ALLOW`. Abrirlos también en el panel del proveedor si tiene firewall propio.
- [ ] **A.3 Memoria y disco.**
  `$ free -m && df -h /`
  **Esperado:** `total` de 2000 MB o más y 10 GB libres.
- [ ] **A.4 Clonar los repos.**
  `$ mkdir -p ~/fastcash && cd ~/fastcash && git clone -b unificacion-backend https://github.com/ansufati2211/fastcash-backend.git && git clone -b preparar-servidor https://github.com/Jesus-Torres1111/FastCash-ia.git && ls`
  **Esperado:** `FastCash-ia  fastcash-backend`.
- [ ] **A.5 Crear `.env.servidor`.**
  `$ cd ~/fastcash/fastcash-backend && cp .env.servidor.example .env.servidor && chmod 600 .env.servidor && nano .env.servidor`
  Rellenar `DOMINIO`, `DB_PASSWORD` (generarla con `openssl rand -base64 32 | tr -d '/+='`), `FASTCASH_API_TOKEN` (**el mismo que Railway**), `FASTCASH_CORS_ORIGENES` (`https://ansufati2211.github.io,https://Jesus9Rojas.github.io`) y, con IA, `GOOGLE_API_KEY` e `IA_API_KEY` (generarla con `openssl rand -hex 32`).
  **Esperado:** `$ grep -c '=$' .env.servidor` devuelve `0` si se rellenó todo, o solo cuenta las variables de IA si no se instala.

## Fase B: levantar los servicios (los clientes siguen en Railway)

- [ ] **B.1 Compilar y arrancar.**
  `$ docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia up -d --build --wait`
  **Sin IA:** quitar `--profile ia` y dejar `GOOGLE_API_KEY` e `IA_API_KEY` vacías o sin poner: el compose arranca sin ellas (comprobado el 2026-12-19). Con `--profile ia` y alguna de las dos vacía, `--wait` falla con `container fastcash-ia is unhealthy` y `docker logs fastcash-ia` dice `Falta la variable de entorno GOOGLE_API_KEY`: rellenarla o quitar el perfil. Tarda de 3 a 6 minutos la primera vez.
  Sin IA, B.6 se salta. En B.2 y R.3 se puede dejar `--profile ia`: ya no exige las claves y solo lista o para lo que está en marcha.
  **Esperado:** al final, `Container fastcash-backend Healthy` y `Container fastcash-caddy Healthy`, sin errores.
- [ ] **B.2 Estado.**
  `$ docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia ps`
  **Esperado:** `fastcash-db`, `fastcash-backend` y `fastcash-ia` en `(healthy)`; `fastcash-caddy` en `Up`.
- [ ] **B.3 Certificado HTTPS.**
  `$ docker logs fastcash-caddy 2>&1 | grep -i "certificate obtained"`
  **Esperado:** una línea con `certificate obtained successfully` y `<DOMINIO>`. Si no aparece, revisar el DNS (0.4) y el puerto 80 (A.2).
- [ ] **B.4 Liveness por HTTPS.**
  `$ set -a; . ./.env.servidor; set +a; H="Authorization: Bearer $FASTCASH_API_TOKEN"; curl -s -H "$H" https://$DOMINIO/c1/actuator/health; echo; curl -s -H "$H" https://$DOMINIO/c2/actuator/health; echo`
  **Esperado:** `{"status":"UP"}` dos veces.
- [ ] **B.5 BD todavía vacía (comprobación).**
  `$ curl -s -o /dev/null -w '%{http_code}\n' -H "$H" https://$DOMINIO/c1/actuator/clientes`
  **Esperado:** `503`. Es lo correcto antes de migrar.
- [ ] **B.6 IA (si se instaló).**
  `$ curl -s https://$DOMINIO/ia/salud; echo; curl -s -o /dev/null -w '%{http_code}\n' -X POST https://$DOMINIO/ia/api/extraer-voucher`
  **Esperado:** `{"status":"UP"}` y `401` (sin clave).
- [ ] **B.7 Memoria.**
  `$ docker stats --no-stream --format '{{.Name}} {{.MemUsage}}'`
  **Esperado:** `fastcash-backend` por debajo de 512 MiB (unos 300-370 MiB).

## Fase C: ventana sin ventas y migración

- [ ] **C.1 Confirmar con los clientes** que **no hay ventas** y las cajas están cerradas. Anotar la hora: ____:____
- [ ] **C.2 Variables de la migración** (en la misma terminal de B.4).
  `$ read -rs -p "URL de Railway: " ORIGEN_URL; echo; export ORIGEN_URL="${ORIGEN_URL}?sslmode=require"; export DESTINO_URL="postgresql://${DB_USER}:${DB_PASSWORD}@db:5432/${DB_NAME}"; export RED_DOCKER=fastcash-red`
  Si la URL de Railway ya contiene `?`, usar `&sslmode=require`.
  **Esperado:** no imprime nada.
- [ ] **C.3 Migrar.**
  `$ scripts/migrar-bd.sh todo`
  **Esperado:** termina en `VERIFICACION OK`, con `IGUALES: 26 tablas, 26 secuencias`, `objetos cliente2 = 13 tablas, 2 vistas, 21 funciones...`, `objetos public = 13 tablas, 2 vistas, 24 funciones...` y `El origen no cambio desde el volcado`.
  Si dice `ATENCION: el ORIGEN cambio`, hubo ventas: seguir DESPLIEGUE.md §6.2 (vaciar y repetir).
- [ ] **C.4 Salud de los dos clientes.**
  `$ curl -s -H "$H" https://$DOMINIO/c1/actuator/clientes; echo`
  **Esperado:** HTTP 200 y `"c1":{"status":"UP","esquema":"public"` y `"c2":{"status":"UP","esquema":"cliente2"`.
- [ ] **C.5 Datos reales visibles.**
  `$ curl -s -H "$H" https://$DOMINIO/c1/api/maestros/categorias | head -c 300; echo; curl -s -H "$H" https://$DOMINIO/c2/api/maestros/categorias | head -c 300; echo`
  **Esperado:** las categorías reales de cada cliente, distintas entre C1 y C2.
- [ ] **C.6 Guardar el volcado fuera del servidor** (tiene datos reales).
  `$ ls -l respaldos/`
  **Esperado:** un `.dump` con permisos `-rw-------`. Copiarlo a un lugar seguro: `scp` a otro equipo cifrado.

## Fase D: frontends (en el equipo de desarrollo, no en el servidor)

Cada cliente se compila **desde su propio repo**: C1 desde `fastcashC1-react` y C2 desde `fastcashC2-react`, los dos en la rama `preparar-servidor`.

- [ ] **D.1 Preparar los entornos.**
  `> cd fastcashC1-react; git checkout preparar-servidor; copy .env.c1.example .env.c1`
  `> cd ..\fastcashC2-react; git checkout preparar-servidor; copy .env.c2.example .env.c2`
  Editar `VITE_API_URL=https://<DOMINIO>/c1/api` en `.env.c1` y `https://<DOMINIO>/c2/api` en `.env.c2`. La base no se toca: C1 la tiene fija en `/fastcashC1-react/` (`vite.config.js`) y C2 en `/fastcashC2-react/` (`.env.c2`).
  **Esperado:** los dos archivos con el dominio real.
- [ ] **D.2 Compilar.**
  `> cd fastcashC1-react; pnpm install; pnpm run build:c1` y `> cd ..\fastcashC2-react; pnpm install; pnpm run build:c2`
  Si pnpm se para con `ERR_PNPM_IGNORED_BUILDS` (`core-js`), compilar directamente: `node node_modules/vite/bin/vite.js build --mode c1 --outDir dist-c1` (en C2: `--mode c2`).
  **Esperado:** `fastcashC1-react\dist-c1\` y `fastcashC2-react\dist-c2\`, cada uno con su `manifest.webmanifest`.
  `> findstr /s /m "<DOMINIO>/c1/api" dist-c1\assets\*.js` debe encontrar un archivo, y lo mismo con `c2` en `dist-c2`. `findstr /s /m "railway.app" dist-c1\assets\*.js` no debe encontrar nada.

## Fase E: cambiar los clientes, de uno en uno

- [ ] **E.1 Publicar C1** desde `fastcashC1-react`: `> npx gh-pages -d dist-c1`. **No usar `pnpm run deploy`**: su `predeploy` recompila con el `.env` de Railway y publica `dist/`.
  **Esperado:** en `https://jesus9rojas.github.io/fastcashC1-react/`, al entrar, la pestaña Red de DevTools muestra llamadas a `https://<DOMINIO>/c1/api/...`.
- [ ] **E.2 Prueba real en C1:** entrar, abrir caja, venta pequeña (Venta Digital/QR o Transferencia, con N° de operación: C1 **no tiene venta en efectivo**), anularla, revisar el historial y cerrar caja. Este recorrido ya se probó en local contra el stack del servidor (VERIFICACION_PROGRESO.md, "Recorrido local de C1").
  **Esperado:** todo responde. En el servidor, `docker logs --since 10m fastcash-backend | grep -c ERROR` da `0`.
  **Pendiente en C1:** el frontend de C1 **no lleva** los arreglos de `fastcashC2-react` (no se aplicaban limpios: su código es distinto). El cierre de caja **no pide el saldo contado**: envía como saldo real el `saldoEsperado`, que vale 0 si el backend no lo informa (`fastcashC1-react/src/pages/CierreCaja.jsx:47` y `:200`). La segunda anulación se muestra como éxito, porque no mira `status` (`HistorialVentas.jsx:120`). Es igual que hoy con Railway, no un fallo nuevo del servidor.
- [ ] **E.3 Publicar C2** desde `fastcashC2-react`: `> npx gh-pages -d dist-c2` (tampoco `pnpm run deploy`) y repetir la prueba de E.2 en C2.
  **Esperado:** lo mismo, con llamadas a `/c2/api/...`, y la segunda anulación de C2 muestra un **error**.
- [ ] **E.4 Avisar a los clientes** de que pueden vender. Hora: ____:____

## Fase F: después

- [ ] **F.1 Vigilar** durante la primera hora con ventas reales.
  `$ docker logs -f fastcash-backend` y `$ curl -s -H "$H" https://$DOMINIO/c1/actuator/clientes`
  **Esperado:** sin `ERROR` y `/actuator/clientes` en 200.
- [ ] **F.2 Respaldo diario:** añadir el cron de DESPLIEGUE.md §10.
  `$ crontab -l | grep pg_dump`
  **Esperado:** la línea del respaldo.
- [ ] **F.3 Railway sigue encendido.** No apagar nada hasta que un responsable confirme, tras varios días, que el servidor nuevo funciona.

## Vuelta atrás (si algo falla)

- [ ] **R.1** Volver a publicar en cada GitHub Pages el frontend que apunta a Railway: en cada repo, `pnpm run deploy`, que compila con el `.env` versionado (URL de 0.2) y publica `dist/`. En C1, la rama `preparar-servidor` sale del commit publicado hoy, así que ese build es idéntico al de hoy (comprobado: los 33 archivos iguales byte a byte).
  **Esperado:** la pestaña Red muestra llamadas a `*.up.railway.app`.
- [ ] **R.2** Si ya hubo ventas en el servidor nuevo, **anotarlas** (historial de ventas de cada cliente) para pasarlas a Railway a mano. No están en Railway.
- [ ] **R.3** Dejar el servidor parado sin borrar datos.
  `$ docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia stop`
  **Esperado:** contenedores en `Exited`. El volumen `fastcash-pgdata` se conserva: `docker volume ls | grep fastcash`.

## Antes de apagar Railway

Railway sigue encendido hasta que un responsable lo decida, tras varios días con el servidor nuevo sin problemas (F.3). Antes de apagarlo:

- [ ] **AR.1 Liveness de los dos clientes.**
  `$ curl -s -H "$H" https://$DOMINIO/c1/actuator/health; echo; curl -s -H "$H" https://$DOMINIO/c2/actuator/health; echo`
  **Esperado:** `{"status":"UP"}` dos veces.
- [ ] **AR.2 BD de cada cliente.**
  `$ curl -s -o /dev/null -w '%{http_code}\n' -H "$H" https://$DOMINIO/c1/actuator/clientes`
  **Esperado:** `200`, y en el cuerpo `c1` y `c2` en `UP` (`public` y `cliente2`).
- [ ] **AR.3 Login en cada cliente** desde su web publicada (C1 en `/fastcashC1-react/`, C2 en `/fastcashC2-react/`), con la pestaña Red mostrando `https://<DOMINIO>/c1/api` o `/c2/api`, y **ninguna** llamada a `*.up.railway.app`.
- [ ] **AR.4 Venta de prueba anulada en cada cliente:** una venta pequeña y anularla en el momento. Anotar el número de venta en el registro de la instalación.
  **Esperado:** la venta aparece como ANULADO en el historial; `docker logs --since 10m fastcash-backend | grep -c ERROR` da `0`.
- [ ] **AR.5 Respaldo reciente fuera del servidor:** el `.dump` del día (F.2) copiado a otro equipo.
- [ ] **AR.6 Railway sin tráfico:** en el panel de Railway, los dos backends sin peticiones de los frontends en los últimos días.

### Plan de vuelta atrás

1. **Mientras Railway siga encendido:** hacer R.1 a R.3. Las ventas hechas en el servidor nuevo no están en Railway: anotarlas antes (R.2) para pasarlas a mano.
2. **Después de apagar Railway** ya no hay vuelta atrás a Railway. El plan es el servidor y sus respaldos: restaurar el último `.dump` (`docker exec -i fastcash-db pg_restore ...`, ver DESPLIEGUE.md §6 y §10) en el mismo servidor o en otro levantado con el mismo `docker-compose.servidor.yml`. Por eso hace falta AR.5.
3. **Apagar sin borrar:** pausar los servicios de Railway en vez de eliminarlos, y conservar la BD de Railway (o un volcado) unas semanas más.

### Después de migrar

- [ ] **Cambiar la contraseña de la BD de Railway** después de migrar. Su `DATABASE_PUBLIC_URL` se usó en el servidor durante la migración (C.2). Si Railway sigue encendido y se cambia la clave, actualizar también las variables de los backends de Railway, o dejarán de conectar.
- [ ] Guardar en el gestor de contraseñas los valores de `.env.servidor`. La plantilla con la descripción y el origen de cada variable está fuera de los repos, en `entrega-servidor/.env.servidor.plantilla`.
