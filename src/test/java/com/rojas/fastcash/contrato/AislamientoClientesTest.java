package com.rojas.fastcash.contrato;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prueba de caja negra contra la app UNIFICADA arrancada: lo que entra por /c1 solo
 * lee y escribe en el esquema public, y lo que entra por /c2 solo en cliente2.
 * Se verifica en la BD local por JDBC directo, sin pasar por la app.
 * Solo corre con -Daislamiento.baseUrl=http://127.0.0.1:8090
 */
@EnabledIfSystemProperty(named = "aislamiento.baseUrl", matches = ".+")
class AislamientoClientesTest {

    private static final String BASE = System.getProperty("aislamiento.baseUrl", "");
    private final BdLocal bd = BdLocal.desdePropiedades();
    private final ClienteHttp c1 = new ClienteHttp(BASE + "/c1");
    private final ClienteHttp c2 = new ClienteHttp(BASE + "/c2");
    private final ClienteHttp sinPrefijo = new ClienteHttp(BASE);
    private String tokenC1;
    private String tokenC2;

    @BeforeEach
    void preparar() {
        bd.reiniciarDatos();
        tokenC1 = login(c1, "cajero1");
        tokenC2 = login(c2, "cajero2");
    }

    private static String login(ClienteHttp http, String usuario) {
        JsonNode r = http.enviar("POST", "/api/auth/login",
                "{\"username\":\"" + usuario + "\",\"password\":\"" + EscenarioContrato.CLAVE_PRUEBA + "\"}", null, Map.of());
        assertEquals(200, r.get("status").asInt(), "login " + usuario + ": " + r);
        return r.get("cuerpo").get("Token").asText();
    }

    private long en(String esquema, String sqlDesde, Object... p) {
        return bd.contar("SELECT COUNT(*) FROM " + esquema + "." + sqlDesde, p);
    }

    private static void informar(String texto) {
        System.out.println("[AISLAMIENTO] OK  " + texto);
    }

    @Test
    void loginSoloVeLosUsuariosDeSuCliente() {
        assertEquals(401, c1.enviar("POST", "/api/auth/login",
                "{\"username\":\"cajero2\",\"password\":\"" + EscenarioContrato.CLAVE_PRUEBA + "\"}", null, Map.of()).get("status").asInt());
        assertEquals(401, c2.enviar("POST", "/api/auth/login",
                "{\"username\":\"cajero1\",\"password\":\"" + EscenarioContrato.CLAVE_PRUEBA + "\"}", null, Map.of()).get("status").asInt());
        informar("login: cajero2 no existe por /c1 y cajero1 no existe por /c2 (401)");
    }

    @Test
    void escrituraJpaQuedaEnSuEsquema() {
        String n1 = "SOLO-C1-" + UUID.randomUUID();
        String n2 = "SOLO-C2-" + UUID.randomUUID();
        assertEquals(200, c1.enviar("POST", "/api/maestros/categorias", "{\"nombre\":\"" + n1 + "\"}", tokenC1, Map.of()).get("status").asInt());
        assertEquals(200, c2.enviar("POST", "/api/maestros/categorias", "{\"nombre\":\"" + n2 + "\"}", tokenC2, Map.of()).get("status").asInt());

        assertEquals(1, en("public", "CategoriasVenta WHERE Nombre = ?", n1));
        assertEquals(0, en("cliente2", "CategoriasVenta WHERE Nombre = ?", n1));
        assertEquals(1, en("cliente2", "CategoriasVenta WHERE Nombre = ?", n2));
        assertEquals(0, en("public", "CategoriasVenta WHERE Nombre = ?", n2));
        informar("JPA (POST /api/maestros/categorias): /c1 -> solo public, /c2 -> solo cliente2");
    }

    @Test
    void escrituraJdbcTemplateQuedaEnSuEsquema() {
        // crearUsuario usa JPA (Usuarios) y JdbcTemplate (UsuarioTurnos) en la misma transaccion
        String u = "aislado" + UUID.randomUUID().toString().substring(0, 8);
        String cuerpo = "{\"adminId\":1,\"nombreCompleto\":\"Aislado\",\"username\":\"" + u
                + "\",\"password\":\"x-123\",\"rolId\":2,\"turnoId\":1}";
        assertEquals(200, c2.enviar("POST", "/api/admin/usuario", cuerpo, tokenC2, Map.of()).get("status").asInt());

        assertEquals(1, en("cliente2", "Usuarios WHERE Username = ?", u));
        assertEquals(0, en("public", "Usuarios WHERE Username = ?", u));
        assertEquals(1, en("cliente2", "UsuarioTurnos ut JOIN cliente2.Usuarios x ON x.UsuarioID = ut.UsuarioID WHERE x.Username = ?", u));
        assertEquals(1, en("public", "UsuarioTurnos"), "public.UsuarioTurnos no debe cambiar");
        informar("JdbcTemplate (POST /api/admin/usuario + UsuarioTurnos): /c2 -> solo cliente2");
    }

    @Test
    void funcionesAlmacenadasSeEjecutanEnSuEsquema() {
        // /c1: sp_caja_abrir(usuario, saldo) de public. /c2: sp_caja_abrir(usuario) de cliente2.
        assertEquals(200, c1.enviar("POST", "/api/caja/abrir", "{\"usuarioID\":2,\"saldoInicial\":77}", tokenC1, Map.of()).get("status").asInt());
        assertEquals(1, en("public", "SesionesCaja WHERE UsuarioID = 2 AND Estado = 'ABIERTO' AND SaldoInicial = 77"));
        assertEquals(0, en("cliente2", "SesionesCaja WHERE UsuarioID = 2 AND Estado = 'ABIERTO'"));

        assertEquals(200, c2.enviar("POST", "/api/caja/abrir", "{\"usuarioID\":2,\"saldoInicial\":55}", tokenC2, Map.of()).get("status").asInt());
        // C2 no envia el saldo: cliente2.sp_caja_abrir(usuario) abre siempre con 0 (no con 55)
        assertEquals(1, en("cliente2", "SesionesCaja WHERE UsuarioID = 2 AND Estado = 'ABIERTO' AND SaldoInicial = 0"));
        assertEquals(1, en("public", "SesionesCaja WHERE UsuarioID = 2 AND Estado = 'ABIERTO'"));

        // venta en efectivo por /c2 se rechaza (regla C2) y no escribe nada en ningun esquema
        String venta = "{\"usuarioID\":2,\"tipoComprobanteID\":1,\"detalles\":[{\"CategoriaID\":1,\"Monto\":9}],"
                + "\"pagos\":[{\"FormaPago\":\"EFECTIVO\",\"Monto\":9}]}";
        assertEquals(400, c2.enviar("POST", "/api/ventas/registrar", venta, tokenC2, Map.of()).get("status").asInt());
        assertEquals(200, c1.enviar("POST", "/api/ventas/registrar", venta, tokenC1, Map.of()).get("status").asInt());
        assertEquals(1, en("public", "Ventas"));
        assertEquals(0, en("cliente2", "Ventas"));
        informar("funciones almacenadas (abrir caja, registrar venta): cada prefijo solo toca su esquema");
    }

    @Test
    void lecturasSoloDevuelvenDatosDeSuCliente() {
        String lista1 = c1.enviar("GET", "/api/maestros/categorias", null, tokenC1, Map.of()).get("cuerpo").toString();
        String lista2 = c2.enviar("GET", "/api/maestros/categorias", null, tokenC2, Map.of()).get("cuerpo").toString();
        String listaSin = sinPrefijo.enviar("GET", "/api/maestros/categorias", null, tokenC1, Map.of()).get("cuerpo").toString();
        assertTrue(lista1.contains("Recargas C1") && !lista1.contains(" C2"), lista1);
        assertTrue(lista2.contains("Giros C2") && !lista2.contains(" C1"), lista2);
        assertEquals(lista1, listaSin, "sin prefijo debe leer lo mismo que /c1");
        informar("lecturas: /c1 y sin prefijo -> datos C1; /c2 -> datos C2");
    }

    @Test
    void peticionesConcurrentesNoSeMezclan() throws Exception {
        String lote = UUID.randomUUID().toString().substring(0, 8);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<Integer>> futuros = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            boolean esC1 = i % 2 == 0;
            String nombre = (esC1 ? "PAR-C1-" : "PAR-C2-") + lote + "-" + i;
            futuros.add(pool.submit(() -> (esC1 ? c1 : c2).enviar("POST", "/api/maestros/categorias",
                    "{\"nombre\":\"" + nombre + "\"}", esC1 ? tokenC1 : tokenC2, Map.of()).get("status").asInt()));
            // lecturas intercaladas: cada lista debe contener solo datos de su cliente
            futuros.add(pool.submit(() -> {
                String lista = (esC1 ? c1 : c2).enviar("GET", "/api/maestros/categorias", null,
                        esC1 ? tokenC1 : tokenC2, Map.of()).get("cuerpo").toString();
                boolean limpia = esC1 ? !lista.contains("C2") : !lista.contains("C1");
                return limpia ? 200 : -1;
            }));
        }
        for (Future<Integer> f : futuros) {
            assertEquals(200, f.get());
        }
        pool.shutdown();

        assertEquals(40, en("public", "CategoriasVenta WHERE Nombre LIKE ?", "PAR-C1-" + lote + "%"));
        assertEquals(0, en("public", "CategoriasVenta WHERE Nombre LIKE ?", "PAR-C2-" + lote + "%"));
        assertEquals(40, en("cliente2", "CategoriasVenta WHERE Nombre LIKE ?", "PAR-C2-" + lote + "%"));
        assertEquals(0, en("cliente2", "CategoriasVenta WHERE Nombre LIKE ?", "PAR-C1-" + lote + "%"));
        informar("concurrencia: 80 escrituras + 80 lecturas alternando /c1 y /c2 sin mezclas (40/0 y 40/0)");
    }
}
