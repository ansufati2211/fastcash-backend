# Checklist de la instalación (esta noche)

Seguir en orden y marcar cada casilla. Si un paso no da el resultado esperado, **parar** y revisar [DESPLIEGUE.md](DESPLIEGUE.md) antes de seguir. Mientras no se cambien los frontends (fase E), los clientes siguen usando Railway, así que hasta ese momento parar no afecta a nadie.

Convenciones:
- `<DOMINIO>` es el dominio del servidor. Los comandos `$` se ejecutan en el servidor, en `~/fastcash/fastcash-backend`, salvo que se diga otra cosa.
- Railway **no se apaga ni se modifica** en ningún paso.

---

## Fase 0: antes de empezar (de día)

- [ ] **0.1 Ramas subidas.** Alguien con permiso hace push de `unificacion-backend` (fastcash-backend) y de `preparar-servidor` (FastCash-ia y fastcashC2-react).
  `$ git ls-remote --heads https://github.com/ansufati2211/fastcash-backend.git unificacion-backend`
  **Esperado:** una línea con un hash y `refs/heads/unificacion-backend`.
- [ ] **0.2 Anotar las URL actuales de Railway** de cada frontend, para volver atrás. En cada repo o despliegue del frontend, el valor de `VITE_API_URL` de su `.env`.
  **Esperado:** dos URL anotadas en lugar seguro: C1 = `https://....up.railway.app/api` y C2 = `https://fastcash-backendc2-production.up.railway.app/api`.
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
  Sin IA, quitar `--profile ia`. Tarda de 3 a 6 minutos la primera vez.
  **Esperado:** al final, `Container fastcash-backend Healthy` y `Container fastcash-caddy Healthy`, sin errores.
- [ ] **B.2 Estado.**
  `$ docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia ps`
  **Esperado:** `fastcash-db` y `fastcash-backend` en `(healthy)`; `fastcash-caddy` y `fastcash-ia` en `Up`.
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

- [ ] **D.1 Preparar los entornos.**
  `> cd fastcashC2-react; git checkout preparar-servidor; copy .env.c1.example .env.c1; copy .env.c2.example .env.c2`
  Editar `VITE_API_URL=https://<DOMINIO>/c1/api` en `.env.c1` y `https://<DOMINIO>/c2/api` en `.env.c2`, y `VITE_BASE` con la ruta de GitHub Pages de cada uno.
  **Esperado:** los dos archivos con el dominio real.
- [ ] **D.2 Compilar.**
  `> pnpm install; pnpm run build:c1; pnpm run build:c2`
  **Esperado:** `dist-c1/` y `dist-c2/`, cada uno con su `manifest.webmanifest`.
  `> findstr /s /m "<DOMINIO>/c1/api" dist-c1\assets\*.js` debe encontrar un archivo, y lo mismo con `c2` en `dist-c2`.

## Fase E: cambiar los clientes, de uno en uno

- [ ] **E.1 Publicar C1** (`dist-c1`) en su GitHub Pages, de la misma forma que hoy (`gh-pages -d dist-c1` desde el repo de C1).
  **Esperado:** al abrir la web de C1 y entrar, la pestaña Red de DevTools muestra llamadas a `https://<DOMINIO>/c1/api/...`.
- [ ] **E.2 Prueba real en C1:** entrar, abrir caja, venta pequeña, anularla (y comprobar que la segunda anulación muestra un **error**), revisar el historial.
  **Esperado:** todo responde. En el servidor, `docker logs --since 10m fastcash-backend | grep -c ERROR` da `0`.
- [ ] **E.3 Publicar C2** (`dist-c2`) y repetir la prueba de E.2 en C2.
  **Esperado:** lo mismo, con llamadas a `/c2/api/...`.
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

- [ ] **R.1** Volver a publicar en cada GitHub Pages el frontend con la URL de Railway anotada en 0.2 (recompilar con ese `VITE_API_URL`).
  **Esperado:** la pestaña Red muestra llamadas a `*.up.railway.app`.
- [ ] **R.2** Si ya hubo ventas en el servidor nuevo, **anotarlas** (historial de ventas de cada cliente) para pasarlas a Railway a mano. No están en Railway.
- [ ] **R.3** Dejar el servidor parado sin borrar datos.
  `$ docker compose -f docker-compose.servidor.yml --env-file .env.servidor --profile ia stop`
  **Esperado:** contenedores en `Exited`. El volumen `fastcash-pgdata` se conserva: `docker volume ls | grep fastcash`.
