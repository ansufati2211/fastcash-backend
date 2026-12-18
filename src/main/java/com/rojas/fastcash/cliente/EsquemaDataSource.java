package com.rojas.fastcash.cliente;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.function.Consumer;

/**
 * Vista de un pool COMPARTIDO por varios clientes (misma base, distinto esquema).
 * Cada vez que entrega una conexion fija el search_path del cliente, porque la
 * misma conexion fisica pudo usarla antes otro cliente. Si no lo consigue, la
 * conexion se descarta (no vuelve al pool) y se propaga el error: nunca se
 * entrega una conexion con el esquema de otro cliente.
 */
final class EsquemaDataSource extends DelegatingDataSource {

    private final String esquema;
    private final String fijarEsquema;
    private final Consumer<Connection> descartar;

    /**
     * @param pool      pool compartido
     * @param esquema   esquema del cliente, ya validado como identificador simple
     * @param descartar saca del pool una conexion que no pudo prepararse
     */
    EsquemaDataSource(DataSource pool, String esquema, Consumer<Connection> descartar) {
        super(pool);
        this.esquema = esquema;
        this.fijarEsquema = "SET search_path TO " + esquema;
        this.descartar = descartar;
    }

    String getEsquema() {
        return esquema;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return conEsquema(super.getConnection());
    }

    @Override
    public Connection getConnection(String usuario, String clave) throws SQLException {
        return conEsquema(super.getConnection(usuario, clave));
    }

    private Connection conEsquema(Connection conexion) throws SQLException {
        try (Statement st = conexion.createStatement()) {
            st.execute(fijarEsquema);
            return conexion;
        } catch (SQLException | RuntimeException e) {
            try {
                descartar.accept(conexion);
            } catch (RuntimeException e2) {
                e.addSuppressed(e2);
            }
            throw e;
        }
    }
}
