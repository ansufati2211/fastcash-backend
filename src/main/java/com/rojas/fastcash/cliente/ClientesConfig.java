package com.rojas.fastcash.cliente;

import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Conexiones de los clientes detras de un unico DataSource enrutado.
 * JPA y JdbcTemplate usan ese DataSource sin saber de clientes; el esquema
 * lo decide el search_path (ya no hay prefijos "cliente2." en el SQL).
 * <ul>
 *   <li>Clientes en la MISMA base (misma URL, usuario y clave; p. ej. Railway con
 *       public y cliente2): un solo pool compartido; cada conexion fija el
 *       search_path del cliente al entregarse ({@link EsquemaDataSource}).</li>
 *   <li>Clientes en bases DISTINTAS, o fastcash.conexion-compartida=false: un pool
 *       por cliente con el search_path fijado al abrir cada conexion.</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(ClientesProperties.class)
public class ClientesConfig {

    private static final Logger log = LoggerFactory.getLogger(ClientesConfig.class);
    private static final String ZONA_HORARIA = "SET TIME ZONE 'America/Lima'";

    @Bean
    @Primary
    @Lazy(false) // valida la configuracion al arrancar; las conexiones se abren al primer uso
    public DataSource dataSource(ClientesProperties propiedades, Environment entorno) {
        propiedades.validar();

        // Agrupa los clientes por base de datos (o uno por grupo si no se comparte).
        Map<String, List<String>> grupos = new LinkedHashMap<>();
        propiedades.getClientes().forEach((id, c) -> grupos
                .computeIfAbsent(propiedades.isConexionCompartida() ? claveDeBase(c) : id, k -> new ArrayList<>())
                .add(id));

        Map<Object, Object> destinos = new LinkedHashMap<>();
        List<HikariDataSource> pools = new ArrayList<>();
        for (List<String> ids : grupos.values()) {
            ClientesProperties.Cliente primero = propiedades.getClientes().get(ids.get(0));
            if (ids.size() == 1) {
                HikariDataSource pool = crearPool("fastcash-" + ids.get(0), primero, entorno,
                        "SET search_path TO " + primero.getEsquema() + "; " + ZONA_HORARIA);
                pools.add(pool);
                destinos.put(ids.get(0), pool);
                log.info("Cliente {}: pool propio {} (esquema {})", ids.get(0), pool.getPoolName(), primero.getEsquema());
            } else {
                HikariDataSource pool = crearPool("fastcash-" + String.join("-", ids), primero, entorno, ZONA_HORARIA);
                // Misma capacidad total que con un pool por cliente; solo cambia que se comparte.
                pool.setMaximumPoolSize(pool.getMaximumPoolSize() * ids.size());
                pools.add(pool);
                for (String id : ids) {
                    destinos.put(id, new EsquemaDataSource(pool, propiedades.getClientes().get(id).getEsquema(),
                            pool::evictConnection));
                }
                log.info("Clientes {}: misma base, un solo pool compartido {} (max {} conexiones); esquemas {}",
                        ids, pool.getPoolName(), pool.getMaximumPoolSize(),
                        ids.stream().map(id -> id + "=" + propiedades.getClientes().get(id).getEsquema()).toList());
            }
        }

        ClienteRoutingDataSource enrutado = new ClienteRoutingDataSource();
        enrutado.setTargetDataSources(destinos);
        enrutado.setLenientFallback(false);
        enrutado.setPools(pools);
        return enrutado;
    }

    /** Dos clientes comparten pool solo si se conectan exactamente igual (la clave no sale de aqui). */
    private static String claveDeBase(ClientesProperties.Cliente c) {
        return c.getUrl() + '\0' + c.getUsuario() + '\0' + c.getClave();
    }

    private static HikariDataSource crearPool(String nombre, ClientesProperties.Cliente cliente, Environment entorno,
                                              String sqlInicial) {
        // Constructor sin argumentos: el pool no se conecta hasta la primera peticion (como antes).
        HikariDataSource pool = new HikariDataSource();
        // Ajustes comunes de spring.datasource.hikari.* (tamano, timeouts, SSL...).
        Binder.get(entorno).bind("spring.datasource.hikari", Bindable.ofInstance(pool));
        pool.setPoolName(nombre);
        pool.setDriverClassName("org.postgresql.Driver");
        pool.setJdbcUrl(cliente.getUrl());
        pool.setUsername(cliente.getUsuario());
        pool.setPassword(cliente.getClave());
        // Los esquemas ya fueron validados como identificadores simples en ClientesProperties.validar().
        pool.setConnectionInitSql(sqlInicial);
        return pool;
    }

    @Bean
    public FilterRegistrationBean<PrefijoClienteFilter> filtroPrefijoCliente(ClientesProperties propiedades) {
        FilterRegistrationBean<PrefijoClienteFilter> registro = new FilterRegistrationBean<>(
                new PrefijoClienteFilter(new ArrayList<>(propiedades.getClientes().keySet()), propiedades.getClientePorDefecto()));
        registro.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registro.addUrlPatterns("/*");
        registro.setName("prefijoClienteFilter");
        return registro;
    }
}
