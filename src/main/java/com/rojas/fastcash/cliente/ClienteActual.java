package com.rojas.fastcash.cliente;

import org.springframework.stereotype.Component;

import java.util.List;

/** Acceso de los servicios al cliente en curso y a sus reglas de negocio. */
@Component
public class ClienteActual {

    private final ClientesProperties propiedades;

    public ClienteActual(ClientesProperties propiedades) {
        this.propiedades = propiedades;
    }

    public String id() {
        String id = ClienteContexto.actual();
        if (id == null) {
            throw new IllegalStateException("No hay cliente fijado para esta operacion");
        }
        return id;
    }

    public ClientesProperties.Reglas reglas() {
        return propiedades.getClientes().get(id()).getReglas();
    }

    /** Todos los clientes configurados, en orden (para tareas que recorren a cada uno). */
    public List<String> todos() {
        return List.copyOf(propiedades.getClientes().keySet());
    }
}
