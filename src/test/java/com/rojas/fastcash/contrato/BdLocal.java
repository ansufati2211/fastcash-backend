package com.rojas.fastcash.contrato;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Acceso JDBC a la BD LOCAL de pruebas (Docker). Se niega a trabajar contra
 * cualquier host que no sea localhost / 127.0.0.1, para no tocar nunca produccion.
 */
final class BdLocal {

    private static final Path DATOS_PRUEBA = Path.of("tests", "db", "datos", "datos_prueba.sql");

    private final String url;
    private final Properties propiedades = new Properties();

    private BdLocal(String url, String usuario, String clave) {
        if (!(url.startsWith("jdbc:postgresql://localhost:") || url.startsWith("jdbc:postgresql://127.0.0.1:"))) {
            throw new IllegalStateException("ABORTADO: la BD de pruebas debe ser local (localhost/127.0.0.1). URL recibida: " + url);
        }
        this.url = url;
        propiedades.setProperty("user", usuario);
        propiedades.setProperty("password", clave);
        propiedades.setProperty("ssl", "true");
        propiedades.setProperty("sslmode", "require");
        propiedades.setProperty("sslfactory", "org.postgresql.ssl.NonValidatingFactory");
    }

    static BdLocal desdePropiedades() {
        return new BdLocal(
                requerida("contrato.bd.url"),
                requerida("contrato.bd.usuario"),
                requerida("contrato.bd.clave"));
    }

    private static String requerida(String nombre) {
        String valor = System.getProperty(nombre);
        if (valor == null || valor.isBlank()) {
            throw new IllegalStateException("Falta la propiedad de sistema -D" + nombre);
        }
        return valor;
    }

    /** Borra y vuelve a cargar los datos de prueba de public y cliente2 (IDs reiniciados). */
    void reiniciarDatos() {
        try (Connection c = conectar(); Statement s = c.createStatement()) {
            s.execute(Files.readString(DATOS_PRUEBA, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("No se pudieron reiniciar los datos de prueba: " + e.getMessage(), e);
        }
    }

    long contar(String sql, Object... parametros) {
        try (Connection c = conectar(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < parametros.length; i++) {
                ps.setObject(i + 1, parametros[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    List<String> textos(String sql, Object... parametros) {
        List<String> salida = new ArrayList<>();
        try (Connection c = conectar(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < parametros.length; i++) {
                ps.setObject(i + 1, parametros[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    salida.add(rs.getString(1));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
        return salida;
    }

    private Connection conectar() throws SQLException {
        return DriverManager.getConnection(url, propiedades);
    }
}
