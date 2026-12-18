package com.rojas.fastcash.cliente;

import com.zaxxer.hikari.HikariDataSource;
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
import java.util.Map;

/**
 * Un pool de conexiones por cliente, detras de un unico DataSource enrutado.
 * JPA y JdbcTemplate usan ese DataSource sin saber de clientes; el esquema
 * lo decide el search_path de cada pool (ya no hay prefijos "cliente2." en el SQL).
 * Sirve igual si los clientes comparten base (misma URL, distinto esquema)
 * o usan bases distintas (distinta URL).
 */
@Configuration
@EnableConfigurationProperties(ClientesProperties.class)
public class ClientesConfig {

    @Bean
    @Primary
    @Lazy(false) // valida la configuracion al arrancar; las conexiones se abren al primer uso
    public DataSource dataSource(ClientesProperties propiedades, Environment entorno) {
        propiedades.validar();
        Map<Object, Object> pools = new LinkedHashMap<>();
        propiedades.getClientes().forEach((id, cliente) -> pools.put(id, crearPool(id, cliente, entorno)));

        ClienteRoutingDataSource enrutado = new ClienteRoutingDataSource();
        enrutado.setTargetDataSources(pools);
        enrutado.setLenientFallback(false);
        return enrutado;
    }

    private static HikariDataSource crearPool(String id, ClientesProperties.Cliente cliente, Environment entorno) {
        // Constructor sin argumentos: el pool no se conecta hasta la primera peticion (como antes).
        HikariDataSource pool = new HikariDataSource();
        // Ajustes comunes de spring.datasource.hikari.* (tamano, timeouts, SSL...).
        Binder.get(entorno).bind("spring.datasource.hikari", Bindable.ofInstance(pool));
        pool.setPoolName("fastcash-" + id);
        pool.setDriverClassName("org.postgresql.Driver");
        pool.setJdbcUrl(cliente.getUrl());
        pool.setUsername(cliente.getUsuario());
        pool.setPassword(cliente.getClave());
        // El esquema ya fue validado como identificador simple en ClientesProperties.validar().
        pool.setConnectionInitSql("SET search_path TO " + cliente.getEsquema() + "; SET TIME ZONE 'America/Lima'");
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
