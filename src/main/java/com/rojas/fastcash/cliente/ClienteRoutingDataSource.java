package com.rojas.fastcash.cliente;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import java.util.ArrayList;
import java.util.List;

/**
 * DataSource que entrega la conexion del cliente fijado en {@link ClienteContexto}.
 * No tiene DataSource por defecto: si no hay cliente fijado lanza excepcion,
 * para que nunca se lea o escriba en el esquema de otro cliente por descuido.
 */
public class ClienteRoutingDataSource extends AbstractRoutingDataSource implements DisposableBean {

    /** Pools reales (propios o compartidos) que hay que cerrar al apagar la app. */
    private List<HikariDataSource> pools = new ArrayList<>();

    void setPools(List<HikariDataSource> pools) {
        this.pools = new ArrayList<>(pools);
    }

    @Override
    protected Object determineCurrentLookupKey() {
        String cliente = ClienteContexto.actual();
        if (cliente == null) {
            throw new IllegalStateException("No hay cliente fijado para esta operacion de base de datos");
        }
        return cliente;
    }

    @Override
    public void destroy() {
        pools.forEach(HikariDataSource::close);
        getResolvedDataSources().values().forEach(ds -> {
            if (ds instanceof HikariDataSource hikari) {
                hikari.close(); // idempotente
            }
        });
    }
}
