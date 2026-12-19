package com.rojas.fastcash.cliente;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientesPropertiesTest {

    private static ClientesProperties config(String url, String esquema) {
        ClientesProperties p = new ClientesProperties();
        ClientesProperties.Cliente c = new ClientesProperties.Cliente();
        c.setUrl(url);
        c.setEsquema(esquema);
        p.getClientes().put("c1", c);
        return p;
    }

    @Test
    void configuracionValida() {
        assertDoesNotThrow(() -> config("jdbc:postgresql://127.0.0.1:1/x", "cliente2").validar());
    }

    @Test
    void faltaUrlDiceQueVariableDefinir() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> config("", "public").validar());
        assertTrue(e.getMessage().contains("C1_DATABASE_URL"));
    }

    @Test
    void esquemaConCaracteresPeligrososSeRechaza() {
        // el esquema va dentro de "SET search_path TO ..."; solo se aceptan identificadores simples
        assertThrows(IllegalStateException.class,
                () -> config("jdbc:postgresql://127.0.0.1:1/x", "public; DROP TABLE Usuarios").validar());
    }

    @Test
    void poolerDeNeonSeRechazaYLaConexionDirectaNo() {
        // con el pooler (modo transaccion) el search_path de un cliente puede llegar a otro
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> config(
                "jdbc:postgresql://ep-abc-123-pooler.sa-east-1.aws.neon.tech/neondb", "public").validar());
        assertTrue(e.getMessage().contains("-pooler"));
        assertDoesNotThrow(() -> config(
                "jdbc:postgresql://ep-abc-123.sa-east-1.aws.neon.tech/neondb", "public").validar());
    }

    @Test
    void clientePorDefectoDebeExistir() {
        ClientesProperties p = config("jdbc:postgresql://127.0.0.1:1/x", "public");
        p.setClientePorDefecto("c2");
        assertThrows(IllegalStateException.class, p::validar);
    }
}
