package com.rojas.fastcash.cliente;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Como se reparten los pools segun la configuracion. No abre conexiones (los pools son perezosos). */
class ClientesConfigTest {

    private static final String BASE = "jdbc:postgresql://127.0.0.1:1/compartida";

    private static ClientesProperties.Cliente cliente(String url, String esquema) {
        ClientesProperties.Cliente c = new ClientesProperties.Cliente();
        c.setUrl(url);
        c.setUsuario("u");
        c.setClave("x");
        c.setEsquema(esquema);
        return c;
    }

    private static Map<Object, DataSource> destinos(boolean compartida, String urlC1, String urlC2) {
        ClientesProperties p = new ClientesProperties();
        p.setConexionCompartida(compartida);
        p.getClientes().put("c1", cliente(urlC1, "public"));
        p.getClientes().put("c2", cliente(urlC2, "cliente2"));
        MockEnvironment entorno = new MockEnvironment().withProperty("spring.datasource.hikari.maximum-pool-size", "5");
        ClienteRoutingDataSource r = (ClienteRoutingDataSource) new ClientesConfig().dataSource(p, entorno);
        r.afterPropertiesSet();
        Map<Object, DataSource> d = r.getResolvedDataSources();
        r.destroy();
        return d;
    }

    @Test
    void mismaBaseUsaUnSoloPoolCompartidoConElEsquemaDeCadaCliente() {
        Map<Object, DataSource> d = destinos(true, BASE, BASE);
        EsquemaDataSource c1 = assertInstanceOf(EsquemaDataSource.class, d.get("c1"));
        EsquemaDataSource c2 = assertInstanceOf(EsquemaDataSource.class, d.get("c2"));
        assertEquals("public", c1.getEsquema());
        assertEquals("cliente2", c2.getEsquema());
        HikariDataSource pool = assertInstanceOf(HikariDataSource.class, c1.getTargetDataSource());
        assertSame(pool, c2.getTargetDataSource());
        assertEquals("fastcash-c1-c2", pool.getPoolName());
        assertEquals(10, pool.getMaximumPoolSize()); // misma capacidad total que dos pools de 5
        assertEquals("SET TIME ZONE 'America/Lima'", pool.getConnectionInitSql());
    }

    @Test
    void basesDistintasUsanUnPoolPorCliente() {
        Map<Object, DataSource> d = destinos(true, BASE, "jdbc:postgresql://127.0.0.1:1/otra");
        HikariDataSource p1 = assertInstanceOf(HikariDataSource.class, d.get("c1"));
        HikariDataSource p2 = assertInstanceOf(HikariDataSource.class, d.get("c2"));
        assertNotSame(p1, p2);
        assertEquals("SET search_path TO public; SET TIME ZONE 'America/Lima'", p1.getConnectionInitSql());
        assertEquals("SET search_path TO cliente2; SET TIME ZONE 'America/Lima'", p2.getConnectionInitSql());
        assertEquals(5, p1.getMaximumPoolSize());
    }

    @Test
    void sinConexionCompartidaCadaClienteTieneSuPoolAunqueSeaLaMismaBase() {
        Map<Object, DataSource> d = destinos(false, BASE, BASE);
        HikariDataSource p1 = assertInstanceOf(HikariDataSource.class, d.get("c1"));
        HikariDataSource p2 = assertInstanceOf(HikariDataSource.class, d.get("c2"));
        assertNotSame(p1, p2);
        assertEquals("fastcash-c1", p1.getPoolName());
        assertEquals("fastcash-c2", p2.getPoolName());
    }
}
