package com.rojas.fastcash.cliente;

import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * GET /actuator/clientes: revisa la conexion y el esquema de CADA cliente.
 * 200 si todos estan UP; 503 si alguno esta DOWN (indica cual y por que).
 *
 * /actuator/health queda solo como liveness (no consulta la BD), para que la
 * caida de un cliente no marque DOWN al otro. Esta ruta es la que sirve para
 * monitorear las bases. Como el resto de rutas (salvo el login), pide el token.
 */
@Component
@Endpoint(id = "clientes")
public class SaludClientesEndpoint {

    /** Tiempo maximo de toda la revision; los clientes se revisan en paralelo. */
    static final long LIMITE_MS = 5_000;

    /** Tablas y funciones que la app usa en cada esquema. */
    private static final String CONSULTA = """
            SELECT current_schema(),
                   (SELECT count(*) FROM pg_tables
                     WHERE schemaname = current_schema()
                       AND tablename IN ('usuarios', 'ventas', 'sesionescaja', 'pagosregistrados')),
                   (SELECT count(DISTINCT p.proname) FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                     WHERE n.nspname = current_schema()
                       AND p.proname IN ('sp_caja_abrir', 'sp_caja_cerrar', 'sp_ventas_registrar'))
            """;

    private final DataSource dataSource;
    private final ClientesProperties propiedades;

    public SaludClientesEndpoint(DataSource dataSource, ClientesProperties propiedades) {
        this.dataSource = dataSource;
        this.propiedades = propiedades;
    }

    @ReadOperation
    public WebEndpointResponse<Map<String, Object>> salud() {
        long fin = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LIMITE_MS);
        Map<String, CompletableFuture<Map<String, Object>>> tareas = new LinkedHashMap<>();
        propiedades.getClientes().forEach((id, c) -> tareas.put(id, CompletableFuture.supplyAsync(
                () -> revisar(id, c.getEsquema()), r -> Thread.ofVirtual().name("salud-" + id).start(r))));

        Map<String, Object> clientes = new LinkedHashMap<>();
        boolean todosUp = true;
        for (Map.Entry<String, CompletableFuture<Map<String, Object>>> t : tareas.entrySet()) {
            Map<String, Object> r;
            try {
                r = t.getValue().get(Math.max(0, fin - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                r = abajo(propiedades.getClientes().get(t.getKey()).getEsquema(), "sin respuesta en " + LIMITE_MS + " ms");
            } catch (Exception e) {
                r = abajo(propiedades.getClientes().get(t.getKey()).getEsquema(), e.getClass().getSimpleName());
            }
            todosUp &= "UP".equals(r.get("status"));
            clientes.put(t.getKey(), r);
        }
        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("status", todosUp ? "UP" : "DOWN");
        cuerpo.put("clientes", clientes);
        return new WebEndpointResponse<>(cuerpo, todosUp ? WebEndpointResponse.STATUS_OK
                : WebEndpointResponse.STATUS_SERVICE_UNAVAILABLE);
    }

    private Map<String, Object> revisar(String id, String esquema) {
        long inicio = System.nanoTime();
        ClienteContexto.fijar(id);
        try (Connection cn = dataSource.getConnection(); Statement st = cn.createStatement()) {
            st.setQueryTimeout((int) (LIMITE_MS / 1000));
            try (ResultSet rs = st.executeQuery(CONSULTA)) {
                rs.next();
                String actual = rs.getString(1);
                int tablas = rs.getInt(2);
                int funciones = rs.getInt(3);
                String motivo = null;
                if (!esquema.equalsIgnoreCase(actual)) {
                    motivo = "la conexion usa el esquema '" + actual + "'";
                } else if (tablas < 4 || funciones < 3) {
                    motivo = "faltan tablas o funciones en el esquema (" + tablas + "/4 tablas, " + funciones + "/3 funciones)";
                }
                Map<String, Object> r = motivo == null ? arriba(esquema) : abajo(esquema, motivo);
                r.put("ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio));
                return r;
            }
        } catch (Exception e) {
            // Solo el tipo de error: el mensaje puede traer host o usuario de la BD.
            return abajo(esquema, e.getClass().getSimpleName());
        } finally {
            ClienteContexto.limpiar();
        }
    }

    private static Map<String, Object> arriba(String esquema) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("status", "UP");
        r.put("esquema", esquema);
        return r;
    }

    private static Map<String, Object> abajo(String esquema, String motivo) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("status", "DOWN");
        r.put("esquema", esquema);
        r.put("motivo", motivo);
        return r;
    }
}
