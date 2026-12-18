# FastCash: análisis para unificar los backends

- **Fecha:** 2026-12-18
- **Fase:** 1 (solo lectura) y después Bloques A, B y C de la unificación (2026-12-18), solo en local. El resultado está en la [sección 10](#10-resultado-de-la-unificación-bloques-a-b-y-c). La [sección 11](#11-esquema-real-conexión-compartida-y-salud) recoge la segunda tanda: esquema real, una sola conexión y salud por cliente.
- **Base analizada:**
  - **Cliente 1:** `fastcash-backend`, commit `dec4191`, tag `v1-cliente1-antes-unificar`.
  - **Cliente 2:** `fastcash-backendC2`, commit `7045da7`, tag `v1-cliente2-antes-unificar`.

Este documento sale de leer el código de los dos repos y su historial de git. No se conectó a ninguna base de datos ni a Railway. Lo que no se puede saber leyendo el código está marcado como **[NO VERIFICADO]**.

---

## 0. Resumen

- Los dos repos son **el mismo proyecto Spring Boot copiado**. De 47 archivos versionados, 38 son idénticos. Las rutas, los DTO de entrada, las entidades, los repositorios y la seguridad son iguales línea por línea.
- Hay **26 endpoints** en cada repo, con la misma ruta y el mismo método. El documento `.docx` anterior dice 34, y es un error.
- Las diferencias reales son tres:
  1. **El esquema de PostgreSQL.** C1 usa `public` y C2 usa `cliente2`.
  2. **Las reglas de caja y pagos.** C2 no maneja saldo inicial ni final, y exige N° de operación en todos los pagos.
  3. **El despliegue.** Solo C1 tiene `Dockerfile` y `docker-compose.yml`.
- No hay migraciones (ni Flyway ni Liquibase). La estructura de la BD y las **9 funciones almacenadas** viven solo en la base de datos. Por eso la forma del JSON de 9 endpoints depende de esas funciones y **no se puede comparar sin un volcado del esquema**.
- El frontend solo puede cambiar la URL base. Por lo tanto, **el cliente tiene que deducirse de la URL** (un prefijo de ruta o un dominio distinto). No puede venir de un encabezado nuevo.

---

## 1. Stack, versiones y arranque

| Aspecto | C1 `fastcash-backend` | C2 `fastcash-backendC2` | ¿Igual? |
|---|---|---|---|
| Lenguaje / runtime | Java 21 (`system.properties`: `java.runtime.version=21`) | igual | sí |
| Framework | Spring Boot 3.4.2 (parent) | igual | sí |
| Build | Maven, con wrapper `mvnw` | igual | sí |
| Coordenadas Maven | `com.rojas:fastcash:0.0.1-SNAPSHOT`, name `fastcash` | mismas coordenadas, name `fastcashC2` | casi |
| Clase principal | `com.rojas.fastcash.FastcashApplication`, `@EnableScheduling`, `TimeZone=America/Lima` | igual (solo cambia un comentario) | sí |
| `spring.application.name` | `fastcash` | `fastcash-c2` | no |
| Despliegue | `Dockerfile` multi-stage (temurin 21 JDK → JRE, `java -jar app.jar`, puerto 8080) y `docker-compose.yml` (Postgres 15 + app) | sin Docker: Railway construye con su builder Java a partir de `system.properties` **[NO VERIFICADO]** | no |
| Puerto | `${PORT:8080}` | igual | sí |
| Tests | solo `contextLoads` (es el test por defecto, sin cobertura real) | igual | sí |

**Dependencias.** Son idénticas en los dos `pom.xml`: `starter-actuator`, `starter-web`, `starter-data-jpa`, `starter-validation`, `starter-security`, `postgresql` (runtime), `lombok`, `devtools` (runtime y opcional), `starter-test` y `jackson-databind`.

**Cómo arrancan:**
- **En local:** `./mvnw spring-boot:run` con las variables `DATABASE_URL`, `DATABASE_USER` y `DATABASE_PASSWORD`.
- **C1 en Docker:** `docker compose up`.
- **Al iniciar:** las dos apps ejecutan `sp_caja_cierreautomatico()` (`@EventListener(ApplicationReadyEvent)`) y lo repiten cada día a las 00:00, hora de Lima (`@Scheduled`).

**Historial reciente de C1.** El commit `ba05a0a` ("IA ESCANEO", 2026-10-09) añadía el parámetro `medioPago` al historial de ventas. El commit `dec4191` ("Antiguo", 2026-10-10) lo revirtió. Hoy, el único cambio de C1 respecto a mayo es Docker. Si algún frontend ya envía `?medioPago=`, hoy se ignora sin error.

---

## 2. Variables de configuración

| Propiedad / variable | C1 | C2 |
|---|---|---|
| `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` | obligatorias, sin valor por defecto | igual |
| `PORT` | opcional (8080 por defecto) | igual |
| `fastcash.security.enabled` | `true` (si es `false`, todo queda público) | igual |
| SSL de Hikari | `ssl=true`, `sslmode=require`, `NonValidatingFactory` | igual |
| `hikari.connection-init-sql` | `SET TIME ZONE 'America/Lima'` | `SET search_path TO cliente2; SET TIME ZONE 'America/Lima';` |
| `hibernate.default_schema` | (ninguno, usa `public`) | `cliente2` |
| `hibernate.jdbc.time_zone` | America/Lima | igual |
| Hikari | máximo 5 conexiones, mínimo 1, timeout 20 s, `leak-detection` 2 s | igual |
| Tomcat | 50 hilos, 500 conexiones, `accept-count` 50 | igual |
| JPA | `ddl-auto=none`, `open-in-view=false`, `PhysicalNamingStrategyStandardImpl` | igual |
| Jackson | `non_null` (omite los campos nulos), `fail-on-unknown-properties=false` | igual |
| Arranque | `lazy-initialization=true`, sin banner, `logging.level.root=WARN` | igual |
| `docker-compose.yml` (solo C1) | `SPRING_JPA_HIBERNATE_DDL_AUTO=update` y credenciales `postgres/postgres` | no existe |

En el repo no hay ningún `.env`. Los valores reales están solo en Railway **[NO VERIFICADO]**. En concreto, no se sabe si los dos servicios apuntan a la **misma** base de datos (con dos esquemas) o a dos bases distintas. La configuración local comentada de ambos usa la misma BD `DvPrueba` (C2 con `?currentSchema=cliente2`), lo que sugiere que comparten base.

---

## 3. Endpoints (26 en cada repo)

**Autenticación.** Todos los endpoints, salvo `/api/auth/login`, exigen `Authorization: Bearer token-temporal-hasta-implementar-jwt`. No hay roles: cualquier usuario autenticado puede llamar a `/api/admin/*`.

**Convenciones de la respuesta:**
- Los campos nulos se omiten.
- Las respuestas que vienen de `jdbcTemplate.queryForList/Map` usan como claves los nombres de columna que devuelve PostgreSQL, que suelen estar **en minúsculas** (por ejemplo `usuarioid`). Las respuestas de entidades JPA usan camelCase (por ejemplo `usuarioID`).

**Leyenda:**
- **IDÉNTICO:** mismo código en los dos repos.
- **IDÉNTICO\*:** mismo código Java, pero la forma del JSON la define una función de BD que puede diferir entre esquemas.
- **DISTINTO:** el código cambia entre repos.
- **SOLO EN UNO:** no aplica. No hay endpoints exclusivos de un repo.

| # | Método | Ruta | Auth | Request | Response (200 / error) | C1 vs C2 |
|---|---|---|---|---|---|---|
| 1 | POST | `/api/auth/login` | pública | `{username, password}` (`@Valid`; si vienen vacíos → 400) | 200 `{UsuarioID, NombreCompleto, Username, Rol, Mensaje:"Login Exitoso", Token}` / 401 `{error}` | IDÉNTICO (ver nota 1) |
| 2 | POST | `/api/admin/usuario` | token | `{adminId, nombreCompleto, username, password, rolId, turnoId}` (sin `@Valid`; `rolId` es 2 si falta) | 200 `{mensaje, status:"OK"}` / username duplicado → 500 (nota 2) | IDÉNTICO |
| 3 | GET | `/api/admin/usuarios` | token | — | 200 `[{usuarioid, nombrecompleto, username, rol, activo, turnoactual, turnoid}]` | IDÉNTICO |
| 4 | PUT | `/api/admin/usuario` | token | `{usuarioId, nombreCompleto, username, rolId, password, turnoId, activo}` | 200 `{mensaje, status}` / 500 | IDÉNTICO |
| 5 | POST | `/api/admin/turno` | token | `{adminID, usuarioID, turnoID}` | 200 `{mensaje:"Turno asignado", status}` / 500 | IDÉNTICO |
| 6 | DELETE | `/api/admin/usuario/{id}` | token | — | 200 con cuerpo vacío (borrado lógico: `Activo=false`) | IDÉNTICO |
| 7 | GET | `/api/caja/estado/{usuarioID}` | token | — | 200 `{estado:"CERRADO", mensaje}` o `{estado:"ABIERTO", sesion:{sesionID, usuario:{…, password(hash)}, turnoID, fechaInicio, saldoInicial, …}}` | IDÉNTICO (ver riesgo S3) |
| 8 | POST | `/api/caja/abrir` | token | `{usuarioID, saldoInicial}` | 200 `{mensaje}` / 400 `{error}` | **DISTINTO**: C1 llama a `sp_caja_abrir(uid, saldo)`; C2 ignora `saldoInicial` y llama a `cliente2.sp_caja_abrir(uid)` |
| 9 | POST | `/api/caja/cerrar` | token | `{usuarioID, saldoFinalReal}` | 200 = fila de `sp_caja_cerrar` / 400 `{error}` | **DISTINTO**: C1 envía `(uid, saldo)`; C2 envía solo `(uid)`. Las columnas de respuesta pueden diferir* |
| 10 | GET | `/api/maestros/roles` | token | — | `[{rolID, nombre, descripcion}]` | IDÉNTICO |
| 11 | GET | `/api/maestros/turnos` | token | — | `[{turnoID, nombre, horaInicio, horaFin, activo}]` | IDÉNTICO |
| 12 | GET | `/api/maestros/categorias` | token | — | `[{categoriaID, nombre, activo}]` (incluye las inactivas) | IDÉNTICO |
| 13 | GET | `/api/maestros/entidades` | token | — | `[{entidadID, nombre, tipo, activo}]` | IDÉNTICO |
| 14 | POST | `/api/maestros/categorias` | token | `{nombre, activo}` | la entidad creada | IDÉNTICO |
| 15 | PUT | `/api/maestros/categorias/{id}` | token | `{nombre, activo}` | la entidad / si no existe → 500 | IDÉNTICO |
| 16 | POST | `/api/maestros/entidades` | token | `{nombre, tipo, activo}` | la entidad creada | IDÉNTICO |
| 17 | PUT | `/api/maestros/entidades/{id}` | token | `{nombre, tipo, activo}` | la entidad / si no existe → 500 | IDÉNTICO |
| 18 | GET | `/api/reportes/ventas` | token | `?inicio&fin&usuarioID` (fechas `yyyy-MM-dd`; hoy si faltan) | filas de `sp_reporte_detalladoventas` | IDÉNTICO* (C2 con prefijo `cliente2.`) |
| 19 | GET | `/api/reportes/cajas` | token | `?inicio&fin&usuarioID` | filas de `sp_reporte_porcaja` | IDÉNTICO* |
| 20 | GET | `/api/reportes/graficos-hoy` | token | `?fecha&usuarioID` | `{categorias:[{label,value}], pagos:[{label,value}]}` | IDÉNTICO (SQL en Java; C2 con prefijo) |
| 21 | GET | `/api/reportes/cierre-actual/{usuarioID}` | token | — | fila de `sp_operacion_obtenercierreactual`; si falla, un mapa por defecto | **DISTINTO**: mapa por defecto de C1 = `{SaldoInicial, VentasEfectivo, TotalVendido, TurnoNombre}`; de C2 = `{VentasQR, VentasTransferencia, VentasTarjeta, TotalVendido, TurnoNombre}` |
| 22 | GET | `/api/reportes/cierre-caja` | token | `?usuarioID` (obligatorio → 400 si falta) | igual que el #21 | **DISTINTO** (igual que el #21) |
| 23 | GET | `/api/reportes/cierre-detalle/{usuarioID}` | token | — | `[{fechaemision, formapago, entidadbancaria, numerooperacion, titular, montopagado}]`; si hay error → `[]` | IDÉNTICO (C2 con prefijo) |
| 24 | POST | `/api/ventas/registrar` | token | `{usuarioID, tipoComprobanteID, clienteDoc, clienteNombre, comprobanteExterno, detalles:[{CategoriaID, Monto}], pagos:[{FormaPago, Monto, EntidadID, NumOperacion, NombreTitular}]}` | 200 = fila de `sp_ventas_registrar` / 400 `{Status:"ERROR", Mensaje}` | **DISTINTO**: C1 exige `NumOperacion` salvo en `EFECTIVO`; C2 lo exige en **todos** los pagos. Los dos exigen `NombreTitular` en `TRANSFERENCIA` |
| 25 | GET | `/api/ventas/historial/{usuarioID}` | token | `?filtro` (Integer) | filas de `sp_historialventas_filtrado(uid, filtro)` | IDÉNTICO* |
| 26 | POST | `/api/ventas/anular` | token | `{ventaID, usuarioID, motivo}` | 200 = fila de `sp_operacion_anularventa` / 400 `{error}` | IDÉNTICO* |
| (+) | GET | `/actuator/health` | token (porque cae en `anyRequest().authenticated()`) | — | lo genera Actuator | IDÉNTICO (revisar si Railway lo usa como healthcheck) |

**Notas:**

1. **Login.** En C2 se insertan `Token` y `Mensaje` en otro orden, pero la respuesta es un `HashMap`. El orden de las claves en el JSON depende del hash y no del orden de inserción, así que la salida es igual en los dos. El `.docx` anterior lo marcaba como diferente, y no lo es.
2. **Códigos de error no capturados.** No hay `@ControllerAdvice`. Las `RuntimeException` de Admin y Maestros salen por `/error`. Con Spring Security 6, esa respuesta puede llegar como 500 o como 401/403 sin cuerpo. Hay que **medirlo** en las pruebas de caracterización y conservar el comportamiento que se observe.
3. **Peticiones sin token.** Como no se configura ningún `AuthenticationEntryPoint`, Spring responde 403 (y no 401). Hay que conservarlo.
4. **CORS.** Los controladores tienen `@CrossOrigin("*")`, pero Spring Security aplica su propia lista. La lista es la misma en los dos repos: `ansufati2211.github.io`, `Jesus9Rojas.github.io` y `localhost`/`127.0.0.x` en los puertos 5500, 5501 y 5173.

---

## 4. Base de datos

### 4.1 Tablas y entidades

Las entidades JPA son idénticas en los dos repos. Cada cliente las tiene en su propio esquema.

| Tabla | Cómo se usa | Columnas usadas por el código |
|---|---|---|
| `Usuarios` | JPA (`Usuario`) | UsuarioID, RolID, NombreCompleto, Username, Pswd (bcrypt), Activo, FechaRegistro (solo lectura), UltimoAcceso |
| `Roles` | JPA | RolID, Nombre, Descripcion (RolID 1 = admin y RolID 2 = cajero, según el código) |
| `Turnos` | JPA | TurnoID, Nombre, HoraInicio, HoraFin, Activo |
| `SesionesCaja` | JPA + SQL | SesionID, UsuarioID, TurnoID, FechaInicio, FechaCierre, SaldoInicial, SaldoFinal, Estado (`ABIERTO`, …) |
| `CategoriasVenta` | JPA + SQL | CategoriaID, Nombre, Activo |
| `EntidadesFinancieras` | JPA + SQL | EntidadID, Nombre, Tipo, Activo |
| `TiposComprobante` | JPA (sin endpoint) | TipoID, CodigoSUNAT, Nombre, Serie, CorrelativoActual, … |
| `UsuarioTurnos` | SQL directo | UsuarioID, TurnoID, FechaAsignacion, AdminAsignaID, Activo |
| `Ventas` | SQL directo | VentaID, UsuarioID, FechaEmision, Estado (`PAGADO`/`COMPLETADO`) |
| `VentaDetalle` | SQL directo | VentaID, CategoriaID, Monto |
| `PagosRegistrados` | SQL directo | VentaID, FormaPago, MontoPagado, NumeroOperacion, LoteTarjeta, Ultimos4Digitos, NombreTitular, EntidadFinancieraID |

### 4.2 Funciones almacenadas

| Función | Firma que usa C1 (`public`) | Firma que usa C2 (`cliente2`) |
|---|---|---|
| `sp_caja_abrir` | `(int, numeric)` | **`(int)`** |
| `sp_caja_cerrar` | `(int, numeric)` | **`(int)`** |
| `sp_caja_cierreautomatico` | `()` | `()` |
| `sp_ventas_registrar` | `(int, int, text, text, jsonb, jsonb, text)` | igual, sin prefijo (la encuentra por `search_path`) |
| `sp_historialventas_filtrado` | `(int, int)` | igual, sin prefijo |
| `sp_operacion_anularventa` | `(int, int, text)` | igual, sin prefijo |
| `sp_reporte_detalladoventas` | `(date, date, int, NULL)` | igual, con prefijo `cliente2.` |
| `sp_reporte_porcaja` | `(date, date, int)` | igual, con prefijo |
| `sp_operacion_obtenercierreactual` | `(int)` | igual, con prefijo (devuelve otras columnas, como `VentasQR` y `VentasTransferencia`) **[NO VERIFICADO]** |

### 4.3 Migraciones

**No existen.** `ddl-auto=none` y no hay archivos `.sql`, ni Flyway, ni Liquibase. El esquema de producción solo está en la BD de Railway. Para comparar el cuerpo de las funciones y las columnas que devuelven hace falta un **volcado solo de estructura** (`pg_dump --schema-only`) de cada esquema. Ese volcado lo tiene que generar alguien con acceso autorizado. Desde aquí no me conecto a producción.

### 4.4 Cómo selecciona C2 su esquema (hay tres mecanismos a la vez)

1. `SET search_path TO cliente2` al abrir cada conexión.
2. `hibernate.default_schema=cliente2` para las entidades JPA.
3. Prefijo `cliente2.` escrito a mano en `CajaService` y `ReporteService`. `VentaService` y `AdminService` no lo llevan y ya dependen solo del `search_path`, lo que demuestra que con el `search_path` basta.

---

## 5. Diferencias de lógica de negocio por cliente

| Regla | Cliente 1 | Cliente 2 |
|---|---|---|
| Abrir caja | usa `saldoInicial` (0 si falta) | ignora `saldoInicial` |
| Cerrar caja | usa `saldoFinalReal` (0 si falta) | ignora `saldoFinalReal` |
| `NumOperacion` en pagos | obligatorio salvo `FormaPago == "EFECTIVO"` | obligatorio siempre (C2 no maneja efectivo) |
| `NombreTitular` | obligatorio en `TRANSFERENCIA` | igual |
| Cierre actual sin datos (por defecto) | `SaldoInicial, VentasEfectivo, TotalVendido, TurnoNombre` | `VentasQR, VentasTransferencia, VentasTarjeta, TotalVendido, TurnoNombre` |
| `ResumenCierreDTO` | sin `ventasTransferencia` | con `ventasTransferencia`. **No se usa en ningún sitio**: es código muerto |
| Lógica en la BD (cuerpos de las funciones) | **[NO VERIFICADO]** | **[NO VERIFICADO]** |

Todo lo demás es idéntico: Auth, Admin, Maestros, entidades, repositorios, filtro, seguridad y cierre automático.

---

## 6. Secretos y credenciales fijas

| # | Qué | Dónde | Gravedad |
|---|---|---|---|
| S1 | Token fijo `token-temporal-hasta-implementar-jwt` | `ApiTokenFilter.java` y `AuthService.java`, en **los dos repos** | **Alta**. Es el único control de acceso. Es público (va en el JS del frontend) y sirve para los dos clientes: cualquiera que lo conozca accede a todos los endpoints, incluidos los de admin |
| S2 | Contraseña local de Postgres `ans…` (valor omitido) | `application.properties` comentado, en los dos repos, y en `target/classes` | Media (es local, pero está en GitHub) |
| S3 | **Hash bcrypt de la contraseña** del usuario en la respuesta de `GET /api/caja/estado/{id}` (`sesion.usuario.password`) | La entidad `Usuario` no tiene `@JsonIgnore` | **Alta**. Es una fuga de datos sensibles. Corregirla cambia el JSON, así que hay que decidirlo (ver preguntas) |
| S4 | Contraseña `jes…` (valor omitido) | **Historial de git**: 14 commits en C1 (enero y febrero de 2026) y 2 en C2 (marzo de 2026). Ya no está en HEAD | Media/alta. Si se reutiliza en algún otro sitio, hay que **rotarla**. Seguirá en el historial público de GitHub aunque se borre del código |
| S5 | `postgres/postgres` | `docker-compose.yml` (C1) | Baja (solo para desarrollo) |
| S6 | `sa` + SQL Server en localhost | historial de C1 (versión antigua) | Baja |
| S7 | Contraseña en claro `r0j…` (valor omitido), probablemente la del administrador | `FastcashApplicationTests.java` (generador de hash), en **los dos repos** y en GitHub. Encontrada en el Bloque B; no se detectó en la Fase 1 | **Alta**. Ya se quitó del código de la rama unificada, pero sigue en el historial y en C2: hay que **cambiarla** si está en uso |

En el historial **no aparece ningún host de Railway**. Todas las URLs JDBC del historial apuntan a `localhost` o `db`. Las credenciales de producción se leen siempre de variables de entorno. Es una buena señal.

---

## 7. Riesgos

| # | Riesgo | Impacto | Mitigación |
|---|---|---|---|
| R1 | **Identificar al cliente sin cambiar el frontend.** Solo se puede cambiar la URL base | Si se elige mal el mecanismo, el frontend se rompe o se mezclan datos entre clientes | Deducir el cliente de la URL: un prefijo (`/c1/api/...`) o el dominio (`Host`). Hay que decidirlo (pregunta P1) |
| R2 | **Mezclar datos entre clientes.** El token es el mismo para todos | Un usuario de C1 podría leer C2 cambiando la URL base | Hoy el mismo token ya abre los dos backends, así que no es una regresión. Para resolverlo, el token debería llevar el cliente y el filtro debería rechazar la petición si no coincide con el cliente de la URL. Eso solo es posible si el frontend trata el token como un valor opaco (P4) |
| R3 | **Funciones almacenadas con firmas distintas** y lógica oculta en la BD | Llamar a la firma equivocada provoca un 400 o un 500 al abrir o cerrar caja | Usar reglas por cliente en `CajaService` y hacer pruebas de caracterización contra una copia local de cada esquema |
| R4 | **Sin volcado del esquema** no se pueden reproducir las funciones en local | No se puede probar sin producción | Pedir un `pg_dump --schema-only` (y opcionalmente datos anonimizados) de los dos esquemas (P3) |
| R5 | **Códigos de estado implícitos** (500 frente a 403 en `/error`, 403 sin token) | Un cambio de configuración de seguridad puede alterar los códigos | Pruebas de caracterización que comparen las respuestas de la app unificada con las de cada backend original corriendo en local |
| R6 | **Cierre automático** de cajas | Si no se ejecuta en cada esquema, quedan cajas abiertas; si se ejecuta en el esquema equivocado, se cierran cajas de otro cliente | Recorrer los clientes uno por uno, cada uno con su contexto, y aislar los errores por cliente |
| R7 | **Pool de conexiones.** Hoy hay 2 JVM × 5 conexiones | El límite de conexiones de Postgres en Railway | Usar dos pools pequeños (por ejemplo 3 + 3) en un solo JVM |
| R8 | **¿Una BD o dos?** **[NO VERIFICADO]** | Cambia la configuración del DataSource | Diseñar una configuración por cliente con su propia URL. Así funciona en los dos casos (P2) |
| R9 | **Transición en producción** | Durante el cambio pueden correr a la vez los backends viejos y el nuevo | El nuevo se despliega en paralelo, en otra URL. Los frontends se cambian uno a uno y los viejos se mantienen como respaldo. **Solo cuando tú lo autorices** |
| R10 | `docker-compose.yml` con `ddl-auto=update` | Si alguien lo apunta a una BD real, Hibernate podría alterar tablas | Cambiarlo a `none` y usar solo una BD local en Docker |
| R11 | Builder de Railway distinto: C1 ahora tiene `Dockerfile` y C2 no | El comportamiento del despliegue puede cambiar | Confirmar cómo construye hoy cada servicio **[NO VERIFICADO]** |
| R12 | Código muerto y commits revertidos (`ResumenCierreDTO`, `medioPago`) | Confusión | Documentarlo y no reactivarlo sin pedirlo |

---

## 8. Plan de unificación paso a paso

Todo el trabajo se hace en `fastcash-backend`, rama `unificacion-backend`, solo en local y con PostgreSQL en Docker. No hay push, no se usa Railway y no se toca producción.

**Fase 2: entorno local y red de seguridad (sin cambiar lógica)**
1. Crear `docker-compose.local.yml` con Postgres 15 y un `.env.local` (añadido a `.gitignore`) con valores solo locales.
2. Cargar en local el volcado de estructura de `public` y de `cliente2` (P3), con datos de prueba.
3. Escribir pruebas de caracterización (`@SpringBootTest` + MockMvc) que fijen, para cada uno de los 26 endpoints y cada cliente, el código de estado y las claves del JSON. Se ejecutan contra el código **actual** de C1 y de C2 (C2 se copia a una carpeta temporal y se lee sin modificarlo) y sus resultados son la referencia.

**Fase 3: multi-cliente en la infraestructura (sin cambiar lógica)**
4. Crear `TenantContext` (`ThreadLocal`) y `TenantResolver`, que deduce el cliente de la URL según la decisión P1.
   - Si se elige prefijo, un filtro lo quita, de modo que los controladores siguen viendo `/api/...`.
   - Si no hay cliente o es desconocido, la respuesta es un error claro. Nunca se usa un cliente "por defecto" en silencio.
5. Crear `TenantRoutingDataSource` (`AbstractRoutingDataSource`) con un pool Hikari por cliente. Cada pool tiene su `connection-init-sql`: el `search_path` y la zona horaria.
6. Quitar `hibernate.default_schema` y los prefijos `cliente2.`. El `search_path` del pool decide, que es lo que ya hacen hoy `VentaService` y `AdminService` en C2.
7. Mover a `application.properties` la configuración por cliente: `fastcash.tenants.c1.*` y `fastcash.tenants.c2.*` (URL, usuario, contraseña, esquema y flags), toda leída de variables de entorno.

**Fase 4: reglas por cliente**
8. Añadir flags por cliente: `cajaConSaldo` (C1 sí, C2 no) y `efectivoSinOperacion` (C1 sí, C2 no). Añadir el mapa por defecto del cierre actual por cliente.
9. `CajaService` llama a `sp_caja_abrir` y `sp_caja_cerrar` con 2 o 1 parámetros según el flag.
10. El cierre automático (`@Scheduled` y `ApplicationReadyEvent`) recorre los clientes, cada uno con su contexto y su propio `try/catch`.

**Fase 5: verificación**
11. Ejecutar las pruebas de caracterización contra la app unificada, para C1 y C2. Tienen que salir **idénticas** a la referencia de la Fase 2.
12. Probar manualmente con el frontend React en local (`localhost:5173`), cambiando solo la URL base.

**Fase 6: seguridad (cada punto se decide aparte, porque puede cambiar contratos)**
13. Atar el token al cliente (R2) si el frontend lo permite (P4).
14. Ocultar `password` en la respuesta de `/api/caja/estado` (S3) si confirmas que el frontend no lo usa.
15. Rotar las contraseñas S4 y S7 si se usan en algún sitio. Cambiar `ddl-auto` a `none` en el compose (R10).

**Fase 7: despliegue (solo cuando tú lo indiques)**
16. Un solo `Dockerfile` (el de C1) con el heap limitado. Desplegar en paralelo a los backends actuales, cambiar los frontends uno a uno y mantener los viejos como respaldo.

---

## 9. Preguntas abiertas

P1 ya está decidida: **prefijo de ruta** (`/c1/api/...` y `/c2/api/...`; sin prefijo = C1). Las demás siguen abiertas.

- **P1. ¿Cómo se distingue al cliente por URL?** **Decidido: (a), prefijo de ruta.**
  - (a) Un prefijo de ruta: `https://api.../c1` y `https://api.../c2`. Funciona con un solo dominio y es mi recomendación.
  - (b) Dos dominios que apuntan al mismo servicio.
  - (c) Mantener las URLs actuales de Railway.
- **P2. Respondida:** C1 y C2 comparten la misma base; C1 usa `public` y C2 usa `cliente2`. Pregunta original: en Railway, ¿los dos servicios usan la misma base de datos (con esquemas `public` y `cliente2`) o dos bases distintas? Se puede ver en el panel de Railway, sin que yo lo toque.
- **P3. Respondida:** hay un volcado real de estructura (`../esquema.sql`, PostgreSQL 17, fuera del repo). Pregunta original: ¿puedes darme un `pg_dump --schema-only` de cada esquema, generado por alguien autorizado? Opcionalmente, también datos anonimizados. Sin eso solo puedo simular las funciones almacenadas.
- **P4.** ¿El frontend trata el `Token` como un valor opaco (lo guarda y lo reenvía) o compara su texto en algún sitio? ¿Usa `sesion.usuario.password` de `/api/caja/estado`?
- **P5.** ¿Hay un solo frontend React desplegado dos veces (uno en `ansufati2211.github.io` y otro en `Jesus9Rojas.github.io`) o son dos frontends distintos? ¿Cuál corresponde a cada cliente?

---

## 10. Resultado de la unificación (Bloques A, B y C)

Todo el trabajo se hizo solo en local, en la rama `unificacion-backend` de `fastcash-backend`. No hubo push, no se usó Railway y no hubo ninguna conexión a producción. Las pruebas usan PostgreSQL 15 en Docker (`127.0.0.1:55432`, con SSL) y `.env.local`. `fastcash-backendC2` no se modificó: solo se leyó su tag con `git archive`.

### 10.1 Qué cambia para el frontend

Solo cambia la URL base:
- `https://<servidor>/c1` → cliente 1.
- `https://<servidor>/c2` → cliente 2.
- Las rutas **sin prefijo** siguen funcionando como C1.

Las rutas, los métodos, el JSON, el token y los códigos de estado son los mismos. Se comprobó paso a paso contra las respuestas grabadas de los backends originales.

### 10.2 Commits (no subidos)

| Commit | Bloque | Qué hace |
|---|---|---|
| `9e8f371` | — | Análisis de la Fase 1 (este documento) |
| `b797f06` | A | Pruebas de contrato, BD local SIMULADA y referencias grabadas de C1 y C2 originales |
| `3cfbb51` | A | Fuerza saltos de línea LF en los SQL que se montan en el contenedor |
| `704a6cd` | B | Una sola app: filtro de prefijo `/c1` `/c2` y un pool de conexiones por cliente con su `search_path` |
| `8986411` | B | Reglas por cliente como flags: caja con o sin saldo, N° de operación y mapa del cierre |
| `505ad28` | B | Token y CORS desde configuración; se quita la contraseña en claro de los tests; `.env.example` |
| `eb2367c` | B | `docker-compose.yml` sin credenciales fijas ni `ddl-auto=update` |
| `0be6198` | B | Pruebas unitarias del filtro, del enrutado y de la configuración; prueba de aislamiento |
| `3eb4d60` | C | Corrección tras la primera ronda: referencias reproducibles con las claves JSON ordenadas |
| (este) | Final | Actualización de este documento |

### 10.3 Archivos cambiados y por qué

| Archivo | Por qué |
|---|---|
| `cliente/PrefijoClienteFilter.java` (nuevo) | Lee `/c1` o `/c2`, fija el cliente de la petición y quita el prefijo antes de Spring Security y de los controladores. Sin prefijo, usa C1 |
| `cliente/ClienteRoutingDataSource.java` (nuevo) | Un único `DataSource` que entrega la conexión del cliente actual. Si no hay cliente fijado, **falla** en lugar de usar otro esquema |
| `cliente/ClientesConfig.java` (nuevo) | Crea un pool Hikari por cliente con su `search_path` y la zona horaria; registra el filtro el primero de la cadena |
| `cliente/ClientesProperties.java` (nuevo) | Configuración por cliente: URL, usuario, clave, esquema y reglas. Se valida al arrancar |
| `cliente/ClienteContexto.java`, `ClienteActual.java` (nuevos) | Cliente actual por hilo y acceso a sus reglas desde los servicios |
| `application.properties` | Se reemplazan la conexión única y el `search_path` fijo por `fastcash.clientes.c1/c2.*`, que se leen de variables de entorno. Se borran las credenciales locales comentadas |
| `service/CajaService.java` | `sp_caja_abrir`/`sp_caja_cerrar` con 2 o 1 parámetros según la regla `caja-con-saldo`. El cierre automático recorre cada cliente |
| `service/VentaService.java` | La regla `efectivo-sin-operacion` decide si EFECTIVO necesita N° de operación (C1 no, C2 sí) |
| `service/ReporteService.java` | Las claves del mapa por defecto del cierre actual salen de la configuración. Se eliminan los prefijos `cliente2.` (ahora decide el `search_path`) |
| `config/ApiTokenFilter.java`, `service/AuthService.java` | El token sale de `FASTCASH_API_TOKEN`, con el mismo valor de siempre. Si falta, la app no arranca |
| `config/SecurityConfig.java` | La lista CORS sale de configuración. Por defecto es la misma de siempre (`ansufati2211.github.io`, `Jesus9Rojas.github.io` y localhost) |
| `FastcashApplicationTests.java` | Se quita la contraseña en claro (S7). `contextLoads` arranca sin BD |
| `docker-compose.yml` | Sin `postgres/postgres` ni `ddl-auto=update`; usa la BD local con SSL y `.env.local` |
| `docker-compose.local.yml`, `.env.example`, `.gitignore`, `.gitattributes` | BD local de pruebas, plantilla de variables sin valores, `.env*` ignorados y LF en SQL y scripts |
| `tests/db/**` | Tablas, funciones y datos de prueba **SIMULADOS** para `public` y `cliente2` |
| `tests/contratos/**`, `src/test/.../contrato/**`, `src/test/.../cliente/**` | Pruebas de contrato (66 pasos que cubren los 26 endpoints), aislamiento, pruebas unitarias, referencias grabadas y el script `ejecutar-contratos.sh` |

Los controladores, los DTO, las entidades, los repositorios y el `Dockerfile` **no cambiaron**.

### 10.4 Comprobaciones del Bloque C

**Primera ronda.** Las comprobaciones 1 a 6 pasaron. La 7 dejó una diferencia: al regrabar `referencia-c2.json` cambiaba el **orden** de algunas claves JSON. El contenido era idéntico; la causa es que los originales usan `Map.of`, cuyo orden cambia en cada arranque. Se corrigió en las pruebas (`3eb4d60`) y se **repitió todo el bloque**.

**Segunda ronda (definitiva):**

| # | Comprobación | Resultado |
|---|---|---|
| 1 | Compilación y arranque | **Pasó.** `mvnw clean package`: BUILD SUCCESS, 22 pruebas (14 unitarias pasan, `contextLoads` pasa y 8 de caja negra se saltan sin app en marcha). El arranque tiene 0 líneas `ERROR`; los `WARN` son los mismos que en C1 original. El cierre automático cerró la caja olvidada en `public` y en `cliente2` |
| 2 | Contratos por `/c1` y `/c2` contra la app unificada | **Pasó.** 66/66 pasos iguales a `referencia-c1.json` y 66/66 iguales a `referencia-c2.json` |
| 3 | Rutas sin prefijo idénticas a C1 | **Pasó.** 66/66 pasos iguales a `referencia-c1.json` |
| 4 | Aislamiento entre clientes | **Pasó.** Por JDBC directo se comprobó que `/c1` solo toca `public` y `/c2` solo `cliente2`, por los tres caminos: JPA (categorías), JdbcTemplate (usuario + `UsuarioTurnos`) y funciones almacenadas (abrir caja, venta). También con 80 escrituras + 80 lecturas concurrentes alternando clientes (40/0 y 40/0). El login de un cliente no ve los usuarios del otro |
| 5 | Arranque limpio sobre BD local vacía | **Pasó** con una BD nueva que tiene la estructura SIMULADA y ningún dato: 0 `ERROR`, `401` en el login y `[]` en categorías para los dos clientes. Con una base **totalmente** vacía (sin tablas) la app arranca y sigue viva, pero cada petición falla, igual que los originales: no hay migraciones |
| 6 | Sin secretos nuevos en el código | **Pasó.** No hay token, contraseñas ni URLs con credenciales en `src/`, la configuración, el compose o los scripts. `.env.example` va sin valores. El token solo aparece en las respuestas congeladas del contrato y en este documento |
| 7 | `git status` limpio en C1 y C2 | **Pasó.** C1 está limpio en `unificacion-backend`. C2 está limpio en `main` (`7045da7`), sin ramas nuevas ni stash; solo tiene el tag local de la Fase 0 |

**Comprobaciones adicionales:**
- **Control negativo.** Con una sola regla de C2 cambiada por argumento, la comparación detecta 16 pasos distintos y falla. Esto demuestra que la prueba detecta diferencias de verdad.
- **Reproducibilidad.** Dos grabaciones seguidas de los originales salen idénticas byte a byte.

### 10.5 Qué sigue siendo SIMULADO

> **Superado:** las tablas y funciones SIMULADAS se reemplazaron por el esquema real. Ver la sección 11.

- **Estructura de las tablas** (`tests/db/initdb/comun/tablas_SIMULADO.sql`): deducida de las entidades y del SQL Java.
- **Las 9 funciones almacenadas** (`02_funciones_SIMULADO.sql` y `comun/funciones_comunes_SIMULADO.sql`): tienen la firma real, pero **la lógica y las columnas que devuelven son supuestas**.
  - Por eso, en los endpoints que devuelven la fila de una función (abrir y cerrar caja, registrar y anular venta, historial, cierre actual, reportes), las referencias reflejan las columnas de los stubs, no las de producción.
  - Lo que sí es real y está probado es qué firma se llama en cada cliente, en qué esquema y con qué parámetros.
- **Datos de prueba** (`tests/db/datos/datos_prueba.sql`): son ficticios.

**Cuando llegue el volcado real (P3):**
1. Reemplazar `tests/db/initdb/` por el volcado.
2. Recrear la BD (`ejecutar-contratos.sh bd-abajo` y `bd-arriba`).
3. Volver a grabar desde los originales (`grabar`).
4. Comparar (`comparar`).

### 10.6 Riesgos pendientes

| # | Riesgo | Estado |
|---|---|---|
| S7 / S4 | Hay contraseñas reales en el historial de GitHub; la S7 sigue además en el código de C2 | **Hay que cambiarlas** si están en uso. Quitarlas del código no las borra del historial |
| S1 / R2 | El mismo token fijo vale para los dos clientes: con el token de C1 se puede llamar a `/c2` | Igual que hoy; se congeló a propósito. Solución: un token ligado al cliente o JWT (P4) |
| S3 | `GET /api/caja/estado` devuelve el hash bcrypt de la contraseña | Igual que hoy; se congeló a propósito. Para corregirlo hay que cambiar el JSON (P4) |
| Nuevo | Si la BD da error, el login devuelve en el `401` el SQL interno (visto en la comprobación 5b) | Es un fallo previo, no corregido |
| R3 / R4 | Las funciones son SIMULADAS | Las columnas reales de 9 endpoints no están verificadas hasta tener el volcado (P3) |
| R8 | ¿Una BD o dos en Railway? | La configuración soporta los dos casos. Si no se definen `C2_*`, C2 usa `DATABASE_*` con el esquema `cliente2`, así que hay que confirmar P2 antes de desplegar |
| Nuevo | `FASTCASH_API_TOKEN` es obligatoria | Si falta en el servidor, la app no arranca. Es intencionado: falla visible en lugar de un token vacío |
| Nuevo | `/actuator/health` comprueba ahora las dos bases | Si cae la BD de un cliente, el health dice `DOWN` también para el otro. Revisar si Railway usa ese endpoint como healthcheck |
| Nuevo | C1 fija ahora `search_path TO public` (antes `"$user", public`) | Es equivalente salvo que en producción exista un esquema con el nombre del usuario de la BD. Verificar con el volcado |
| R7 | Conexiones | 2 pools × 5 = 10 en una JVM, el mismo total que hoy con dos JVM |
| Entorno | Maven en esta PC necesita `-Djavax.net.ssl.trustStoreType=Windows-ROOT` (hay inspección HTTPS) | El script lo pone solo en Windows. Un `docker build` en esta red podría fallar por lo mismo |

### 10.7 Pasos que faltan

1. **P3:** conseguir el `pg_dump --schema-only` de `public` y `cliente2`, reemplazar lo SIMULADO y repetir `grabar` y `comparar`.
2. **P2:** confirmar en el panel de Railway si C1 y C2 comparten base, para elegir entre `DATABASE_*` y `C1_*`/`C2_*`.
3. **P5:** probar el frontend React en local apuntando a `http://127.0.0.1:8090/c1` y `/c2`.
4. Cambiar las contraseñas S4 y S7 si siguen en uso.
5. **P4:** decidir las correcciones de seguridad (token por cliente, ocultar el hash). Cada una cambia el contrato y necesita aprobación.
6. **Despliegue en paralelo** (solo con autorización): un servicio nuevo con el `Dockerfile` actual y las variables de `.env.example`. Después, cambiar la URL base de cada frontend de uno en uno y mantener los backends viejos como respaldo.
7. Hacer push de la rama `unificacion-backend` cuando se autorice.

### 10.8 Cómo repetir las pruebas

```bash
cp .env.example .env.local          # rellenar con valores LOCALES
tests/contratos/ejecutar-contratos.sh bd-arriba   # PostgreSQL local en 127.0.0.1:55432
tests/contratos/ejecutar-contratos.sh grabar      # referencias desde C1 y C2 originales (tags)
tests/contratos/ejecutar-contratos.sh comparar    # app unificada: /c1, /c2, sin prefijo + aislamiento
./mvnw test                                       # pruebas unitarias
```

---

## 11. Esquema real, conexión compartida y salud

Segunda tanda, también solo en local: sin push, sin Railway y sin conexión a producción. `fastcash-backendC2` no se modificó.

Datos de partida, confirmados por el usuario:
- C1 y C2 comparten **la misma base** en Railway; C1 usa `public` y C2 usa `cliente2`.
- Hay un volcado real **solo de estructura** en `../esquema.sql` (PostgreSQL 17.12): 13 tablas y 2 vistas por esquema, 24 funciones en `public` y 21 en `cliente2`, 0 filas de datos.

### 11.1 Qué cambió

| Punto pedido | Qué se hizo |
|---|---|
| 1. PostgreSQL 17 | `docker-compose.local.yml` usa `postgres:17-alpine` (psql 17.12, la misma versión que el volcado). `docker-compose.yml` lo hereda |
| 2. Esquema real | `tests/db/initdb/01_esquema_real.sh` carga `../esquema.sql` **tal cual**. Solo omite el `CREATE`/`OWNER`/`COMMENT` del esquema `public` (ya existe) y los `OWNER TO postgres` (ese rol no existe en local). Aborta si el volcado trae datos (`COPY`/`INSERT`). El volcado se monta en solo lectura desde fuera del repo, nunca se copia; si falta, el compose falla en vez de crear una carpeta. `.gitignore` incluye `esquema.sql` y `*.dump`. Se borraron las tablas y las 9 funciones SIMULADAS |
| 2. Datos de prueba | Incluyen las tablas reales `ComprobantesEmitidos` y `SysConfig_Licencia`. Roles `ADMINISTRADOR` y `CAJERO`, porque las funciones reales reconocen al administrador por ese nombre. `SaldoInicial` 0 en C2, porque la columna es `NOT NULL` |
| 3. Una sola conexión | Los clientes con la misma URL, usuario y clave comparten **un solo pool** Hikari (`fastcash-c1-c2`). En cada entrega de conexión, `EsquemaDataSource` ejecuta `SET search_path TO <esquema del cliente>`. Si falla, la conexión se saca del pool y la petición falla: nunca se usa una conexión con el esquema del otro cliente. Si las URLs son distintas, cada cliente tiene su pool (opción de bases separadas). `FASTCASH_CONEXION_COMPARTIDA=false` fuerza un pool por cliente. Capacidad total: 5 × 2 = 10 conexiones, igual que hoy con dos apps |
| 4. Salud | `/actuator/health` es solo liveness y ya no consulta ninguna base; el cuerpo sigue siendo `{"status":"UP"}`. La ruta nueva `/actuator/clientes` revisa en paralelo, con límite de 5 s, la conexión de cada cliente, que use su esquema y que existan sus tablas y funciones. Devuelve 200 si todos están UP y 503 si alguno está DOWN, e indica cuál y por qué. No muestra mensajes de error con datos de conexión. Pide el token, como el resto de rutas salvo el login |

### 11.2 Commits (no subidos)

| Commit | Qué hace |
|---|---|
| `573223c` | BD local con PostgreSQL 17 y el esquema real; datos de prueba adaptados |
| `6aadc82` | Una sola conexión (pool compartido) cuando C1 y C2 están en la misma base |
| `416b69e` | `/actuator/health` solo liveness y `/actuator/clientes`; el script prueba los dos modos de conexión y la caída de C2 |
| `9dd320d` | Referencias regrabadas desde los originales sobre el esquema real; las fechas `DD/MM/YYYY HH24:MI` se normalizan |
| (este) | Este documento |

Archivos nuevos: `cliente/EsquemaDataSource.java`, `cliente/SaludClientesEndpoint.java`, `EsquemaDataSourceTest`, `ClientesConfigTest` y `tests/db/initdb/01_esquema_real.sh`. Archivos cambiados: `ClientesConfig`, `ClientesProperties`, `ClienteRoutingDataSource`, `application.properties`, `.env.example`, `ejecutar-contratos.sh`, `ClienteHttp` (prueba), `AislamientoClientesTest`, `datos_prueba.sql`, `docker-compose.local.yml` y `.gitignore`. Los controladores, servicios, DTO y entidades no cambiaron.

### 11.3 Comprobaciones del Bloque C (repetido completo)

Las referencias se volvieron a grabar desde **C1 y C2 originales** (tags) sobre el esquema real. Cada recorrido repetido salió 66/66 igual. Después, la app unificada se comparó contra esas referencias.

| # | Comprobación | Resultado |
|---|---|---|
| 1 | Compilación y arranque | **Pasó.** `mvnw clean package`: BUILD SUCCESS, 27 pruebas (19 pasan y 8 se saltan, porque son de caja negra y necesitan la app en marcha). El arranque sobre el esquema real tiene 0 líneas `ERROR` y el log informa `un solo pool compartido fastcash-c1-c2`. La función real `sp_caja_cierreautomatico` cerró la caja olvidada en `public` (`CERRADO_AUTO`, saldo 10.00) y en `cliente2` (`CERRADO_AUTO`, 0.00). El login funciona por `/c1` y `/c2` |
| 2 | Contrato `/c1` y `/c2` | **Pasó**, 66/66 en cada cliente, **en los dos modos**: pool compartido y pool por cliente |
| 3 | Sin prefijo = C1 | **Pasó**, 66/66 en los dos modos |
| 4 | Aislamiento | **Pasó**, 6/6 en los dos modos: JPA, JdbcTemplate, funciones almacenadas reales, lecturas, login cruzado y 80 + 80 peticiones concurrentes alternando clientes sobre **el mismo pool** (40/0 y 40/0) |
| 4b | Salud con C2 caído | **Pasó.** `/actuator/health` y `/c2/actuator/health` dan 200 UP. `/actuator/clientes` da 503 con `c1` UP y `c2` DOWN (`PSQLException`). `/c1/api/maestros/categorias` sigue respondiendo 200 |
| 5 | BD local vacía | **Pasó.** Con el esquema real y sin datos: 0 `ERROR`, login 401 (`Usuario no encontrado.`), categorías `[]` en los dos clientes y `/actuator/clientes` 200. Con una base sin ninguna tabla, la app sigue en pie y cada petición falla, igual que los originales; `/actuator/clientes` da 503 con el motivo (`faltan tablas o funciones`) |
| 6 | Sin secretos nuevos | **Pasó.** Token, clave local, contraseñas antiguas y URLs de Railway con credenciales: 0 archivos. Solo `.env.example` está versionado. `esquema.sql` no está en el repo ni en el historial y está ignorado; no hay texto del volcado en el repo |
| 7 | `git status` | **Pasó.** C1 limpio en `unificacion-backend`. C2 limpio en `main` (`7045da7`), con una sola rama y sin stash |
| — | Control negativo | C2 con la regla de C1 (efectivo sin N° de operación): 50/66, **FALLA**, como se esperaba |

### 11.4 Respuestas que cambiaron respecto a lo grabado antes

Cambian 25 pasos de 66 en C1 y 23 en C2. **Ninguno se debe a la app unificada**: los originales y la unificada dan lo mismo (66/66). Cambian porque antes las funciones eran SIMULADAS y ahora son las reales. Lo grabado ahora es **lo que producción responde hoy**.

**Por los datos de prueba (no es comportamiento):**
- **S09, S19, S27:** el rol `ADMIN` ahora se llama `ADMINISTRADOR`, porque es el nombre que buscan las funciones reales.
- **S36 (C2):** aparece `saldoInicial: 0.0`. Antes era NULL y el JSON lo omitía; ahora la columna es `NOT NULL` y `cliente2.sp_caja_abrir` abre siempre con 0.

**Por las funciones reales (así responde producción):**
- **S29, S30, cierre sin caja abierta:** la función real no da error; devuelve una fila `estado: CERRADO` con ceros. Por eso ambos clientes devuelven las columnas de la función en minúsculas, no el mapa por defecto. Ese mapa por cliente (`cierre-vacio-claves`) solo sale si la función falla.
- **S45, S46, S58, cierre con caja:** C1 y C2 tienen **la misma** función, con las columnas `estado`, `ventasqr`, `ventastransferencia`, `ventastarjeta`, `totalvendido` y `totalanulado`. C1 **no** devuelve `saldoinicial`, `ventasefectivo` ni `saldoesperadoencaja` (eran del stub).
- **S37, S40, S41, registrar venta:** devuelve `status`, `ventaid` y `comprobante` con 8 dígitos (`T001-00000001`). No hay `mensaje` ni `total`.
- **S42, venta sin detalles:** la función real no valida este caso. Falla por el `NOT NULL` de `importetotal` y el mensaje interno de PostgreSQL llega al frontend.
- **S43, S44, historial:** `cajero` es el username. Además llegan `familia` (categorías), `formapago`, `refoperacion` e `importetotal`, y se muestra el comprobante externo cuando existe.
- **S47, detalle del cierre:** la función real guarda el N° de la TARJETA en `LoteTarjeta`, y el SQL Java del detalle lo muestra como `Lote: LOTE-123`.
- **S48, S49 (C1), gráficos:** cambia el orden de las categorías. La consulta Java hace `GROUP BY` sin `ORDER BY`, así que el orden lo decide PostgreSQL.
- **S50, S51, reporte de ventas:** columnas reales con espacios (`Fecha Hora`, `Ticket Sistema`, `Metodo Pago`...), una fila por pago y la fecha como texto `DD/MM/YYYY HH24:MI`.
- **S53, S54, reporte por cajas:** `apertura` y `cierre` van como texto, junto con `totalvendido` y `totalanulado`.
- **S55, anular:** devuelve `status` y `mensaje`, sin `ventaid`.
- **S56, S57, anular otra vez o una venta inexistente: el código pasa de 400 a 200.** La función real no lanza error: devuelve `status: ERROR` y un mensaje, y la app responde **200** con ese cuerpo. El 400 de antes venía del stub. El frontend tiene que mirar `status`, no el código HTTP.
- **S59, cerrar caja:** C1 devuelve `saldoinicial`, `totalvendido`, `saldofinalreal` y `diferencia = real − (inicial + vendido)` (150 − 181 = −31), sin `sesionid`. C2 devuelve `status`, `mensaje` y `totalvendido`.

### 11.5 Qué sigue siendo simulado

- **Los datos de prueba** (usuarios, categorías, ventas): no hay datos reales, a propósito.
- **El certificado SSL local.**
- La estructura y las funciones **ya son las reales**. El volcado no incluye roles, permisos (GRANT) ni configuración de la base de Railway.

### 11.6 Riesgos pendientes

- **Contraseñas expuestas:** S4 y S7 siguen en el historial de GitHub (y S7 en el código de C2). Hay que cambiarlas.
- **Token compartido:** el token fijo sirve para los dos clientes, y `/api/caja/estado` devuelve el hash de la contraseña (P4). Sin cambios, a propósito.
- **Mensajes internos de PostgreSQL en las respuestas:** pasa en S42 y en el login cuando faltan tablas. Es comportamiento de producción hoy.
- **Errores de negocio con 200:** anular una venta ya anulada o inexistente responde 200 con `status: ERROR`. Es lo real; el frontend no debe depender del código HTTP para eso.
- **Orden sin `ORDER BY`** en los gráficos y en otras consultas por grupos: podría variar entre versiones o planes de PostgreSQL.
- **Funciones sobrecargadas en `public`:** `sp_caja_abrir` y `sp_caja_cerrar` tienen versiones de 1 y 2 parámetros, y `sp_ventas_registrar` tiene versiones `json` y `jsonb`. Hoy funciona porque C1 llama con 2 parámetros y con `::jsonb`, y C2 solo ve `cliente2`. Si alguien añade `public` al `search_path` de C2, `sp_caja_abrir(?)` podría volverse ambiguo.
- **Pool compartido:** un pico de un cliente puede ocupar conexiones del otro, hasta 10 en total. Si hiciera falta reservar capacidad, basta con `FASTCASH_CONEXION_COMPARTIDA=false`.
- **Monitoreo en Railway:** si Railway reinicia el servicio según el healthcheck, `/actuator/health` ya no reflejará caídas de la base. Para alertas hay que vigilar `/actuator/clientes`.
- **Sin migraciones:** la estructura de producción solo vive en la base y en este volcado.

### 11.7 Pasos que faltan

1. **P5:** probar el frontend React en local contra `http://127.0.0.1:8090/c1` y `/c2`.
2. **P4:** decidir las correcciones de seguridad (token por cliente, ocultar el hash, mensajes de error). Cada una cambia el contrato.
3. Cambiar las contraseñas S4 y S7.
4. Valorar convertir `esquema.sql` en una migración inicial (Flyway) dentro del repo, si se aprueba versionar la estructura.
5. **Despliegue en paralelo, solo con autorización:** un servicio nuevo con `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` y `FASTCASH_API_TOKEN`; vigilar `/actuator/clientes`; cambiar la URL base de cada frontend de uno en uno.
6. Hacer push de `unificacion-backend` cuando se autorice.
