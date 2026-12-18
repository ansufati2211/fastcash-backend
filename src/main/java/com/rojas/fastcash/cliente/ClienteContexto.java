package com.rojas.fastcash.cliente;

/**
 * Cliente (c1, c2, ...) de la operacion en curso, por hilo.
 * Lo fija {@link PrefijoClienteFilter} en cada peticion HTTP y lo usa
 * {@link ClienteRoutingDataSource} para elegir la conexion/esquema.
 * Fuera de una peticion (tareas programadas, arranque) hay que fijarlo
 * explicitamente con {@link #ejecutarComo(String, Runnable)}.
 */
public final class ClienteContexto {

    private static final ThreadLocal<String> ACTUAL = new ThreadLocal<>();

    private ClienteContexto() { }

    public static String actual() {
        return ACTUAL.get();
    }

    static void fijar(String cliente) {
        ACTUAL.set(cliente);
    }

    static void limpiar() {
        ACTUAL.remove();
    }

    /** Ejecuta la tarea con el cliente indicado y restaura el anterior al terminar. */
    public static void ejecutarComo(String cliente, Runnable tarea) {
        String previo = ACTUAL.get();
        ACTUAL.set(cliente);
        try {
            tarea.run();
        } finally {
            if (previo == null) {
                ACTUAL.remove();
            } else {
                ACTUAL.set(previo);
            }
        }
    }
}
