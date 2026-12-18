package com.rojas.fastcash.contrato;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Recorrido fijo que congela el comportamiento ACTUAL de los 26 endpoints
 * (incluido lo malo: errores 403 en lugar de 500/400, hash de contrasena en
 * /api/caja/estado, etc.). Es el mismo para los dos clientes; solo cambian los
 * usuarios de prueba. Los pasos dependen del orden (IDs deterministas tras
 * reiniciar los datos).
 */
final class EscenarioContrato {

    enum Token { NINGUNO, VALIDO, INVALIDO }

    record Paso(String id, String endpoint, String descripcion, String metodo, String ruta,
                String cuerpo, Token token, Map<String, String> cabeceras) { }

    /** Los 26 endpoints del analisis (seccion 3). El recorrido debe cubrirlos todos. */
    static final Set<String> ENDPOINTS = Set.of(
            "POST /api/auth/login",
            "POST /api/admin/usuario", "GET /api/admin/usuarios", "PUT /api/admin/usuario",
            "POST /api/admin/turno", "DELETE /api/admin/usuario/{id}",
            "GET /api/caja/estado/{usuarioID}", "POST /api/caja/abrir", "POST /api/caja/cerrar",
            "GET /api/maestros/roles", "GET /api/maestros/turnos", "GET /api/maestros/categorias",
            "GET /api/maestros/entidades", "POST /api/maestros/categorias", "PUT /api/maestros/categorias/{id}",
            "POST /api/maestros/entidades", "PUT /api/maestros/entidades/{id}",
            "GET /api/reportes/ventas", "GET /api/reportes/cajas", "GET /api/reportes/graficos-hoy",
            "GET /api/reportes/cierre-actual/{usuarioID}", "GET /api/reportes/cierre-caja",
            "GET /api/reportes/cierre-detalle/{usuarioID}",
            "POST /api/ventas/registrar", "GET /api/ventas/historial/{usuarioID}", "POST /api/ventas/anular");

    static final String CLAVE_PRUEBA = "Clave-Prueba-123";

    private EscenarioContrato() { }

    static List<Paso> pasos(String cliente) {
        final String n = cliente.equals("c1") ? "1" : "2";
        final String otro = cliente.equals("c1") ? "2" : "1";
        List<Paso> p = new ArrayList<>();

        // ---------- Autenticacion ----------
        p.add(post("S01", "POST /api/auth/login", "Login correcto del cajero (de aqui sale el token)", "/api/auth/login",
                login("cajero" + n, CLAVE_PRUEBA), Token.NINGUNO));
        p.add(post("S02", "POST /api/auth/login", "Login con contrasena incorrecta", "/api/auth/login",
                login("cajero" + n, "incorrecta"), Token.NINGUNO));
        p.add(post("S03", "POST /api/auth/login", "Login con usuario inexistente", "/api/auth/login",
                login("noexiste", CLAVE_PRUEBA), Token.NINGUNO));
        p.add(post("S04", "POST /api/auth/login", "Login con usuario inactivo", "/api/auth/login",
                login("inactivo" + n, CLAVE_PRUEBA), Token.NINGUNO));
        p.add(post("S05", "POST /api/auth/login", "Login con campos vacios (@Valid)", "/api/auth/login",
                login("", ""), Token.NINGUNO));
        p.add(post("S06", "POST /api/auth/login", "Login con un usuario del OTRO cliente", "/api/auth/login",
                login("cajero" + otro, CLAVE_PRUEBA), Token.NINGUNO));
        p.add(get("S07", "GET /api/maestros/roles", "Sin token", "/api/maestros/roles", Token.NINGUNO));
        p.add(get("S08", "GET /api/maestros/roles", "Token invalido", "/api/maestros/roles", Token.INVALIDO));

        // ---------- Maestros ----------
        p.add(get("S09", "GET /api/maestros/roles", "Listar roles", "/api/maestros/roles", Token.VALIDO));
        p.add(get("S10", "GET /api/maestros/turnos", "Listar turnos", "/api/maestros/turnos", Token.VALIDO));
        p.add(get("S11", "GET /api/maestros/categorias", "Listar categorias (incluye inactivas)", "/api/maestros/categorias", Token.VALIDO));
        p.add(get("S12", "GET /api/maestros/entidades", "Listar entidades", "/api/maestros/entidades", Token.VALIDO));
        p.add(post("S13", "POST /api/maestros/categorias", "Crear categoria (activo por defecto)", "/api/maestros/categorias",
                "{\"nombre\":\"Nueva categoria\"}", Token.VALIDO));
        p.add(put("S14", "PUT /api/maestros/categorias/{id}", "Editar categoria creada", "/api/maestros/categorias/4",
                "{\"nombre\":\"Categoria editada\",\"activo\":false}"));
        p.add(put("S15", "PUT /api/maestros/categorias/{id}", "Editar categoria inexistente", "/api/maestros/categorias/999",
                "{\"nombre\":\"No existe\"}"));
        p.add(post("S16", "POST /api/maestros/entidades", "Crear entidad", "/api/maestros/entidades",
                "{\"nombre\":\"Nueva entidad\",\"tipo\":\"BANCO\"}", Token.VALIDO));
        p.add(put("S17", "PUT /api/maestros/entidades/{id}", "Editar entidad creada", "/api/maestros/entidades/3",
                "{\"nombre\":\"Entidad editada\",\"tipo\":\"BILLETERA\",\"activo\":true}"));
        p.add(put("S18", "PUT /api/maestros/entidades/{id}", "Editar entidad inexistente", "/api/maestros/entidades/999",
                "{\"nombre\":\"No existe\",\"tipo\":\"BANCO\"}"));

        // ---------- Administracion ----------
        p.add(get("S19", "GET /api/admin/usuarios", "Listar usuarios", "/api/admin/usuarios", Token.VALIDO));
        String nuevo = "{\"adminId\":1,\"nombreCompleto\":\"Nuevo Cajero\",\"username\":\"nuevo" + n
                + "\",\"password\":\"Otra-Clave-456\",\"rolId\":2,\"turnoId\":1}";
        p.add(post("S20", "POST /api/admin/usuario", "Crear usuario con turno", "/api/admin/usuario", nuevo, Token.VALIDO));
        p.add(post("S21", "POST /api/admin/usuario", "Crear usuario duplicado", "/api/admin/usuario", nuevo, Token.VALIDO));
        p.add(put("S22", "PUT /api/admin/usuario", "Editar usuario (password vacio no se cambia)", "/api/admin/usuario",
                "{\"usuarioId\":4,\"nombreCompleto\":\"Nuevo Cajero Editado\",\"username\":\"nuevo" + n
                        + "\",\"rolId\":2,\"password\":\"\",\"turnoId\":2,\"activo\":true}"));
        p.add(put("S23", "PUT /api/admin/usuario", "Editar usuario sin ID", "/api/admin/usuario",
                "{\"nombreCompleto\":\"Sin id\"}"));
        p.add(post("S24", "POST /api/admin/turno", "Asignar turno", "/api/admin/turno",
                "{\"adminID\":1,\"usuarioID\":4,\"turnoID\":1}", Token.VALIDO));
        p.add(post("S25", "POST /api/admin/turno", "Asignar turno con datos incompletos", "/api/admin/turno",
                "{\"adminID\":1}", Token.VALIDO));
        p.add(new Paso("S26", "DELETE /api/admin/usuario/{id}", "Eliminar (desactivar) usuario", "DELETE",
                "/api/admin/usuario/4", null, Token.VALIDO, Map.of()));
        p.add(get("S27", "GET /api/admin/usuarios", "Listar usuarios tras los cambios", "/api/admin/usuarios", Token.VALIDO));

        // ---------- Caja cerrada ----------
        p.add(get("S28", "GET /api/caja/estado/{usuarioID}", "Estado con caja cerrada", "/api/caja/estado/2", Token.VALIDO));
        p.add(get("S29", "GET /api/reportes/cierre-actual/{usuarioID}", "Cierre actual SIN caja (mapa por defecto)",
                "/api/reportes/cierre-actual/2", Token.VALIDO));
        p.add(get("S30", "GET /api/reportes/cierre-caja", "Cierre por query param SIN caja (mapa por defecto)",
                "/api/reportes/cierre-caja?usuarioID=2", Token.VALIDO));
        p.add(get("S31", "GET /api/reportes/cierre-caja", "Cierre por query param sin usuarioID",
                "/api/reportes/cierre-caja", Token.VALIDO));
        p.add(post("S32", "POST /api/caja/cerrar", "Cerrar sin caja abierta", "/api/caja/cerrar",
                "{\"usuarioID\":2,\"saldoFinalReal\":0}", Token.VALIDO));
        p.add(post("S33", "POST /api/ventas/registrar", "Vender con caja cerrada", "/api/ventas/registrar",
                ventaEfectivo(), Token.VALIDO));

        // ---------- Caja abierta y ventas ----------
        p.add(post("S34", "POST /api/caja/abrir", "Abrir caja con saldo inicial (C2 lo ignora)", "/api/caja/abrir",
                "{\"usuarioID\":2,\"saldoInicial\":100.50}", Token.VALIDO));
        p.add(post("S35", "POST /api/caja/abrir", "Abrir caja ya abierta", "/api/caja/abrir",
                "{\"usuarioID\":2,\"saldoInicial\":5}", Token.VALIDO));
        p.add(get("S36", "GET /api/caja/estado/{usuarioID}", "Estado con caja abierta (incluye hash de contrasena)",
                "/api/caja/estado/2", Token.VALIDO));
        p.add(post("S37", "POST /api/ventas/registrar", "EFECTIVO sin N° operacion (C1 acepta, C2 rechaza)",
                "/api/ventas/registrar", ventaEfectivo(), Token.VALIDO));
        p.add(post("S38", "POST /api/ventas/registrar", "YAPE sin N° operacion", "/api/ventas/registrar",
                venta(1, "00000000", "Cliente Varios", null, "[{\"CategoriaID\":1,\"Monto\":15}]",
                        "[{\"FormaPago\":\"YAPE\",\"Monto\":15,\"EntidadID\":2}]"), Token.VALIDO));
        p.add(post("S39", "POST /api/ventas/registrar", "TRANSFERENCIA sin titular", "/api/ventas/registrar",
                venta(1, "00000000", "Cliente Varios", null, "[{\"CategoriaID\":1,\"Monto\":30}]",
                        "[{\"FormaPago\":\"TRANSFERENCIA\",\"Monto\":30,\"EntidadID\":1,\"NumOperacion\":\"OP-1\"}]"), Token.VALIDO));
        p.add(post("S40", "POST /api/ventas/registrar", "TARJETA con N° operacion y comprobante externo", "/api/ventas/registrar",
                venta(2, "12345678", "Ana Perez", "EXT-001", "[{\"CategoriaID\":2,\"Monto\":45.50}]",
                        "[{\"FormaPago\":\"TARJETA\",\"Monto\":45.50,\"EntidadID\":1,\"NumOperacion\":\"LOTE-123\"}]"), Token.VALIDO));
        p.add(post("S41", "POST /api/ventas/registrar", "TRANSFERENCIA completa con dos detalles", "/api/ventas/registrar",
                venta(1, "87654321", "Luis Diaz", null, "[{\"CategoriaID\":1,\"Monto\":10},{\"CategoriaID\":2,\"Monto\":25}]",
                        "[{\"FormaPago\":\"TRANSFERENCIA\",\"Monto\":35,\"EntidadID\":1,\"NumOperacion\":\"TRX-789\",\"NombreTitular\":\"Luis Diaz\"}]"),
                Token.VALIDO));
        p.add(post("S42", "POST /api/ventas/registrar", "Venta sin detalles (error de la funcion de BD)", "/api/ventas/registrar",
                venta(1, "00000000", "Cliente Varios", null, "[]",
                        "[{\"FormaPago\":\"TARJETA\",\"Monto\":5,\"NumOperacion\":\"X-1\"}]"), Token.VALIDO));
        p.add(get("S43", "GET /api/ventas/historial/{usuarioID}", "Historial del dia", "/api/ventas/historial/2", Token.VALIDO));
        p.add(get("S44", "GET /api/ventas/historial/{usuarioID}", "Historial con filtro", "/api/ventas/historial/2?filtro=2", Token.VALIDO));

        // ---------- Reportes ----------
        p.add(get("S45", "GET /api/reportes/cierre-actual/{usuarioID}", "Cierre actual CON caja (columnas de la funcion)",
                "/api/reportes/cierre-actual/2", Token.VALIDO));
        p.add(get("S46", "GET /api/reportes/cierre-caja", "Cierre por query param CON caja",
                "/api/reportes/cierre-caja?usuarioID=2", Token.VALIDO));
        p.add(get("S47", "GET /api/reportes/cierre-detalle/{usuarioID}", "Detalle de transacciones del cierre",
                "/api/reportes/cierre-detalle/2", Token.VALIDO));
        p.add(get("S48", "GET /api/reportes/graficos-hoy", "Graficos de hoy", "/api/reportes/graficos-hoy", Token.VALIDO));
        p.add(get("S49", "GET /api/reportes/graficos-hoy", "Graficos por usuario y fecha",
                "/api/reportes/graficos-hoy?usuarioID=2&fecha={hoy}", Token.VALIDO));
        p.add(get("S50", "GET /api/reportes/ventas", "Reporte de ventas de hoy", "/api/reportes/ventas", Token.VALIDO));
        p.add(get("S51", "GET /api/reportes/ventas", "Reporte de ventas con rango y usuario",
                "/api/reportes/ventas?inicio={hoy}&fin={hoy}&usuarioID=2", Token.VALIDO));
        p.add(get("S52", "GET /api/reportes/ventas", "Reporte de ventas con fecha invalida",
                "/api/reportes/ventas?inicio=hoy", Token.VALIDO));
        p.add(get("S53", "GET /api/reportes/cajas", "Reporte por cajas de hoy", "/api/reportes/cajas", Token.VALIDO));
        p.add(get("S54", "GET /api/reportes/cajas", "Reporte por cajas con rango y usuario",
                "/api/reportes/cajas?inicio={hoy}&fin={hoy}&usuarioID=2", Token.VALIDO));

        // ---------- Anulacion y cierre ----------
        p.add(post("S55", "POST /api/ventas/anular", "Anular venta 1", "/api/ventas/anular",
                "{\"ventaID\":1,\"usuarioID\":1,\"motivo\":\"Prueba de contrato\"}", Token.VALIDO));
        p.add(post("S56", "POST /api/ventas/anular", "Anular de nuevo la venta 1", "/api/ventas/anular",
                "{\"ventaID\":1,\"usuarioID\":1,\"motivo\":\"Otra vez\"}", Token.VALIDO));
        p.add(post("S57", "POST /api/ventas/anular", "Anular venta inexistente", "/api/ventas/anular",
                "{\"ventaID\":999,\"usuarioID\":1}", Token.VALIDO));
        p.add(get("S58", "GET /api/reportes/cierre-actual/{usuarioID}", "Cierre actual tras anular",
                "/api/reportes/cierre-actual/2", Token.VALIDO));
        p.add(post("S59", "POST /api/caja/cerrar", "Cerrar caja (C2 ignora el saldo)", "/api/caja/cerrar",
                "{\"usuarioID\":2,\"saldoFinalReal\":150}", Token.VALIDO));
        p.add(get("S60", "GET /api/caja/estado/{usuarioID}", "Estado tras cerrar", "/api/caja/estado/2", Token.VALIDO));

        // ---------- Otros: actuator, 404, CORS ----------
        p.add(get("S61", "GET /actuator/health", "Health de actuator con token", "/actuator/health", Token.VALIDO));
        p.add(get("S62", "GET /api/no-existe", "Ruta inexistente", "/api/no-existe", Token.VALIDO));
        p.add(preflight("S63", "https://jesus9rojas.github.io"));
        p.add(preflight("S64", "https://ansufati2211.github.io"));
        p.add(preflight("S65", "https://sitio-no-permitido.example"));
        p.add(new Paso("S66", "POST /api/auth/login", "Login real con Origin permitido (CORS)", "POST", "/api/auth/login",
                login("cajero" + n, CLAVE_PRUEBA), Token.NINGUNO, Map.of("Origin", "https://jesus9rojas.github.io")));
        return p;
    }

    // ---------------------------------------------------------------- ayudas
    private static Paso get(String id, String endpoint, String desc, String ruta, Token token) {
        return new Paso(id, endpoint, desc, "GET", ruta, null, token, Map.of());
    }

    private static Paso post(String id, String endpoint, String desc, String ruta, String cuerpo, Token token) {
        return new Paso(id, endpoint, desc, "POST", ruta, cuerpo, token, Map.of());
    }

    private static Paso put(String id, String endpoint, String desc, String ruta, String cuerpo) {
        return new Paso(id, endpoint, desc, "PUT", ruta, cuerpo, Token.VALIDO, Map.of());
    }

    private static Paso preflight(String id, String origen) {
        return new Paso(id, "OPTIONS /api/auth/login", "Preflight CORS desde " + origen, "OPTIONS", "/api/auth/login",
                null, Token.NINGUNO, Map.of("Origin", origen, "Access-Control-Request-Method", "POST",
                "Access-Control-Request-Headers", "content-type,authorization"));
    }

    private static String login(String usuario, String clave) {
        return "{\"username\":\"" + usuario + "\",\"password\":\"" + clave + "\"}";
    }

    private static String ventaEfectivo() {
        return venta(1, "00000000", "Cliente Varios", null, "[{\"CategoriaID\":1,\"Monto\":20.00}]",
                "[{\"FormaPago\":\"EFECTIVO\",\"Monto\":20.00}]");
    }

    private static String venta(int tipo, String doc, String nombre, String externo, String detalles, String pagos) {
        return "{\"usuarioID\":2,\"tipoComprobanteID\":" + tipo + ",\"clienteDoc\":\"" + doc + "\",\"clienteNombre\":\""
                + nombre + "\"" + (externo != null ? ",\"comprobanteExterno\":\"" + externo + "\"" : "")
                + ",\"detalles\":" + detalles + ",\"pagos\":" + pagos + "}";
    }
}
