package com.rojas.fastcash.cliente;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Configuracion por cliente (prefijo fastcash.*). Ver application.properties.
 * La conexion de cada cliente sale de variables de entorno; las reglas de
 * negocio que difieren entre clientes son flags aqui, no codigo duplicado.
 */
@Data
@ConfigurationProperties(prefix = "fastcash")
public class ClientesProperties {

    private static final Pattern ID_VALIDO = Pattern.compile("[a-z][a-z0-9]{0,15}");
    private static final Pattern ESQUEMA_VALIDO = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,62}");

    /** Cliente para las rutas sin prefijo (compatibilidad con el frontend de C1). */
    private String clientePorDefecto = "c1";

    /**
     * true: los clientes que usan la misma base (misma URL, usuario y clave) comparten
     * UN solo pool de conexiones y cada conexion fija el search_path del cliente al
     * entregarse. Los que usan bases distintas siguen con su propio pool.
     * false: un pool por cliente siempre.
     */
    private boolean conexionCompartida = true;

    /** Clientes por id; el id es el prefijo de ruta (/c1, /c2). */
    private Map<String, Cliente> clientes = new LinkedHashMap<>();

    @Data
    public static class Cliente {
        /** URL JDBC (jdbc:postgresql://...). */
        private String url;
        private String usuario;
        private String clave;
        /** Esquema de PostgreSQL de este cliente (search_path de sus conexiones). */
        private String esquema;
        private Reglas reglas = new Reglas();
    }

    @Data
    public static class Reglas {
        /** true: abrir/cerrar caja con saldo -> sp_caja_abrir(usuario, saldo). false: sp_caja_abrir(usuario). */
        private boolean cajaConSaldo = true;
        /** true: el pago EFECTIVO no exige N° de operacion. false: todos los pagos lo exigen. */
        private boolean efectivoSinOperacion = true;
        /** Claves (con valor 0) del mapa por defecto de /api/reportes/cierre-actual cuando no hay datos. */
        private List<String> cierreVacioClaves = new ArrayList<>();
    }

    /** Falla al arrancar si falta algo, en vez de fallar en la primera peticion. */
    public void validar() {
        if (clientes.isEmpty()) {
            throw new IllegalStateException("No hay clientes configurados (fastcash.clientes.*)");
        }
        if (!clientes.containsKey(clientePorDefecto)) {
            throw new IllegalStateException("fastcash.cliente-por-defecto='" + clientePorDefecto + "' no es un cliente configurado");
        }
        clientes.forEach((id, c) -> {
            if (!ID_VALIDO.matcher(id).matches()) {
                throw new IllegalStateException("Id de cliente no valido: '" + id + "'");
            }
            String var = id.toUpperCase();
            if (c.getUrl() == null || c.getUrl().isBlank()) {
                throw new IllegalStateException("Falta la URL de BD del cliente " + id
                        + ": define " + var + "_DATABASE_URL (o DATABASE_URL)");
            }
            // El pooler de Neon (PgBouncer en modo transaccion) reparte cada transaccion en
            // cualquier conexion fisica: el "SET search_path" del cliente se pierde o pasa a
            // otro cliente, y C1 podria escribir en el esquema de C2. Solo conexion directa.
            if (c.getUrl().toLowerCase().contains("-pooler.")) {
                throw new IllegalStateException("La URL de BD del cliente " + id + " usa el pooler de Neon (-pooler). "
                        + "Usa la conexion directa (la URL sin '-pooler'): el esquema de cada cliente "
                        + "se fija por conexion y el pooler no lo conserva.");
            }
            if (c.getEsquema() == null || !ESQUEMA_VALIDO.matcher(c.getEsquema()).matches()) {
                throw new IllegalStateException("Esquema no valido para el cliente " + id + ": '" + c.getEsquema() + "'");
            }
        });
    }
}
