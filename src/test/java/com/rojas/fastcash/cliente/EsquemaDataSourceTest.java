package com.rojas.fastcash.cliente;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EsquemaDataSourceTest {

    /** Pool falso de una sola conexion fisica que registra el SQL ejecutado. */
    private static final class PoolFalso extends AbstractDataSource {
        final List<String> sql = new ArrayList<>();
        boolean fallar;
        final Connection conexion = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{Connection.class}, (p, m, a) -> switch (m.getName()) {
                    case "createStatement" -> Proxy.newProxyInstance(getClass().getClassLoader(),
                            new Class<?>[]{Statement.class}, (p2, m2, a2) -> {
                                if (m2.getName().equals("execute")) {
                                    if (fallar) throw new SQLException("conexion rota");
                                    sql.add((String) a2[0]);
                                    return false;
                                }
                                return null; // close()
                            });
                    case "toString" -> "conexion-fisica";
                    default -> null;
                });
        @Override public Connection getConnection() { return conexion; }
        @Override public Connection getConnection(String u, String c) { return conexion; }
    }

    @Test
    void cadaEntregaFijaElEsquemaDelClienteAunqueLaConexionSeaLaMisma() throws SQLException {
        PoolFalso pool = new PoolFalso();
        List<Connection> descartadas = new ArrayList<>();
        EsquemaDataSource c1 = new EsquemaDataSource(pool, "public", descartadas::add);
        EsquemaDataSource c2 = new EsquemaDataSource(pool, "cliente2", descartadas::add);

        assertSame(pool.conexion, c1.getConnection());
        assertSame(pool.conexion, c2.getConnection());
        assertSame(pool.conexion, c1.getConnection());

        assertEquals(List.of("SET search_path TO public", "SET search_path TO cliente2", "SET search_path TO public"), pool.sql);
        assertEquals(List.of(), descartadas);
    }

    @Test
    void siNoPuedeFijarElEsquemaDescartaLaConexionYFalla() {
        PoolFalso pool = new PoolFalso();
        pool.fallar = true;
        List<Connection> descartadas = new ArrayList<>();
        EsquemaDataSource c2 = new EsquemaDataSource(pool, "cliente2", descartadas::add);

        SQLException e = assertThrows(SQLException.class, c2::getConnection);
        assertEquals("conexion rota", e.getMessage());
        assertEquals(List.of(pool.conexion), descartadas); // no vuelve al pool con otro esquema
    }
}
