package com.rojas.fastcash.cliente;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ClienteRoutingDataSourceTest {

    /** DataSource falso: al pedirle conexion responde con su nombre, para saber cual eligio el enrutador. */
    private static final class Marcado extends AbstractDataSource {
        private final String nombre;
        Marcado(String nombre) { this.nombre = nombre; }
        @Override public Connection getConnection() throws SQLException { throw new SQLException("pool-" + nombre); }
        @Override public Connection getConnection(String u, String p) throws SQLException { return getConnection(); }
    }

    private static ClienteRoutingDataSource enrutado() {
        ClienteRoutingDataSource r = new ClienteRoutingDataSource();
        r.setTargetDataSources(Map.of("c1", new Marcado("c1"), "c2", new Marcado("c2")));
        r.setLenientFallback(false);
        r.afterPropertiesSet();
        return r;
    }

    private static String poolUsado(ClienteRoutingDataSource r) {
        return assertThrows(SQLException.class, r::getConnection).getMessage();
    }

    @Test
    void eligeElPoolDelClienteFijado() {
        ClienteRoutingDataSource r = enrutado();
        ClienteContexto.ejecutarComo("c1", () -> assertEquals("pool-c1", poolUsado(r)));
        ClienteContexto.ejecutarComo("c2", () -> assertEquals("pool-c2", poolUsado(r)));
    }

    @Test
    void sinClienteFijadoFallaEnVezDeUsarOtroEsquema() {
        ClienteRoutingDataSource r = enrutado();
        IllegalStateException e = assertThrows(IllegalStateException.class, r::getConnection);
        assertEquals("No hay cliente fijado para esta operacion de base de datos", e.getMessage());
    }

    @Test
    void clienteDesconocidoFalla() {
        ClienteRoutingDataSource r = enrutado();
        ClienteContexto.ejecutarComo("c9", () -> assertThrows(IllegalStateException.class, r::getConnection));
    }

    @Test
    void ejecutarComoRestauraElClienteAnterior() {
        ClienteContexto.ejecutarComo("c1", () -> {
            ClienteContexto.ejecutarComo("c2", () -> assertEquals("c2", ClienteContexto.actual()));
            assertEquals("c1", ClienteContexto.actual());
        });
        assertNull(ClienteContexto.actual());
    }
}
