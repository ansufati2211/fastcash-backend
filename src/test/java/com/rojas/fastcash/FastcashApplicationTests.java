package com.rojas.fastcash;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

// Valores ficticios: el contexto arranca sin conectarse (los pools abren conexion en el primer uso).
@SpringBootTest(properties = {
        "fastcash.clientes.c1.url=jdbc:postgresql://127.0.0.1:1/sin-bd",
        "fastcash.clientes.c2.url=jdbc:postgresql://127.0.0.1:1/sin-bd",
        "fastcash.security.api-token=token-de-prueba",
        "spring.datasource.hikari.connection-timeout=250"
})
class FastcashApplicationTests {

    @Test
    void contextLoads() {
        // Verifica que el contexto de Spring (configuracion multi-cliente, seguridad, filtros) levanta.
    }

    // Generador de hash bcrypt para dar de alta usuarios. La contrasena ya no va escrita en el codigo:
    //   ./mvnw test -Dtest=FastcashApplicationTests#generarHash -Dfastcash.hash.password='...'
    @Test
    @EnabledIfSystemProperty(named = "fastcash.hash.password", matches = ".+")
    void generarHash() {
        String hash = new BCryptPasswordEncoder().encode(System.getProperty("fastcash.hash.password"));
        System.out.println("\n========================================");
        System.out.println("HASH GENERADO: " + hash);
        System.out.println("========================================\n");
    }
}
