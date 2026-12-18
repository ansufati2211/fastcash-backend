-- =====================================================================
--  SIMULADO - NO SON LAS FUNCIONES REALES DE PRODUCCION
--  Stubs con la firma que usa el codigo Java. La logica es una
--  aproximacion minima para que los endpoints respondan; las columnas
--  devueltas son supuestas. Reemplazar por el volcado real.
--
--  Funciones con la MISMA firma en public y cliente2. Se crean en el
--  esquema activo y, con SET search_path FROM CURRENT, cada funcion
--  trabaja siempre sobre las tablas de su propio esquema.
-- =====================================================================

-- 1) sp_caja_cierreautomatico(): cierra cajas abiertas de dias anteriores
CREATE OR REPLACE FUNCTION sp_caja_cierreautomatico()
RETURNS TABLE(cajascerradas INT)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE n INT;
BEGIN
    UPDATE SesionesCaja s
       SET Estado = 'CERRADO', FechaCierre = now()
     WHERE s.Estado = 'ABIERTO' AND s.FechaInicio::date < current_date;
    GET DIAGNOSTICS n = ROW_COUNT;
    RETURN QUERY SELECT n;
END $$;

-- 2) sp_ventas_registrar(usuario, tipoComprobante, doc, nombre, detalles, pagos, externo)
CREATE OR REPLACE FUNCTION sp_ventas_registrar(
    p_usuario INT, p_tipo INT, p_doc VARCHAR, p_nombre VARCHAR,
    p_detalles JSONB, p_pagos JSONB, p_externo VARCHAR)
RETURNS TABLE(status VARCHAR, mensaje VARCHAR, ventaid INT, comprobante VARCHAR, total NUMERIC)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE
    v_sesion INT; v_id INT; v_total NUMERIC; v_serie VARCHAR; v_corr INT; v_num VARCHAR;
BEGIN
    IF p_detalles IS NULL OR jsonb_typeof(p_detalles) <> 'array' OR jsonb_array_length(p_detalles) = 0 THEN
        RAISE EXCEPTION 'Debe registrar al menos un concepto de venta';
    END IF;

    SELECT s.SesionID INTO v_sesion FROM SesionesCaja s
     WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO'
     ORDER BY s.SesionID DESC LIMIT 1;
    IF v_sesion IS NULL THEN
        RAISE EXCEPTION 'No hay caja abierta para el usuario %', p_usuario;
    END IF;

    UPDATE TiposComprobante t SET CorrelativoActual = t.CorrelativoActual + 1
     WHERE t.TipoID = p_tipo
     RETURNING t.Serie, t.CorrelativoActual INTO v_serie, v_corr;
    IF v_serie IS NULL THEN
        RAISE EXCEPTION 'Tipo de comprobante no valido';
    END IF;
    v_num := v_serie || '-' || lpad(v_corr::text, 6, '0');

    SELECT COALESCE(SUM((d->>'Monto')::numeric), 0) INTO v_total
      FROM jsonb_array_elements(p_detalles) d;

    INSERT INTO Ventas (UsuarioID, SesionID, TipoComprobanteID, NumeroComprobante,
                        ClienteDoc, ClienteNombre, ComprobanteExterno, Total, Estado)
    VALUES (p_usuario, v_sesion, p_tipo, v_num, p_doc, p_nombre, p_externo, v_total, 'PAGADO')
    RETURNING Ventas.VentaID INTO v_id;

    INSERT INTO VentaDetalle (VentaID, CategoriaID, Monto)
    SELECT v_id, (d->>'CategoriaID')::int, (d->>'Monto')::numeric
      FROM jsonb_array_elements(p_detalles) d;

    INSERT INTO PagosRegistrados (VentaID, FormaPago, MontoPagado, EntidadFinancieraID,
                                  NumeroOperacion, NombreTitular)
    SELECT v_id, p->>'FormaPago', (p->>'Monto')::numeric, (p->>'EntidadID')::int,
           p->>'NumOperacion', p->>'NombreTitular'
      FROM jsonb_array_elements(COALESCE(p_pagos, '[]'::jsonb)) p;

    RETURN QUERY SELECT 'OK'::varchar, 'Venta registrada correctamente'::varchar, v_id, v_num, v_total;
END $$;

-- 3) sp_historialventas_filtrado(usuario, filtroUsuario)
CREATE OR REPLACE FUNCTION sp_historialventas_filtrado(p_usuario INT, p_filtro INT)
RETURNS TABLE(ventaid INT, fechaemision TIMESTAMP, comprobante VARCHAR, clientedoc VARCHAR,
              clientenombre VARCHAR, total NUMERIC, estado VARCHAR, cajero VARCHAR, formaspago TEXT)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
BEGIN
    RETURN QUERY
    SELECT v.VentaID, v.FechaEmision, v.NumeroComprobante, v.ClienteDoc, v.ClienteNombre,
           v.Total, v.Estado, u.NombreCompleto,
           (SELECT string_agg(p.FormaPago, ', ' ORDER BY p.PagoID)
              FROM PagosRegistrados p WHERE p.VentaID = v.VentaID)
      FROM Ventas v
      JOIN Usuarios u ON u.UsuarioID = v.UsuarioID
     WHERE v.FechaEmision::date = current_date
       AND v.UsuarioID = COALESCE(p_filtro, p_usuario)
     ORDER BY v.VentaID DESC;
END $$;

-- 4) sp_operacion_anularventa(venta, usuario, motivo)
CREATE OR REPLACE FUNCTION sp_operacion_anularventa(p_venta INT, p_usuario INT, p_motivo VARCHAR)
RETURNS TABLE(status VARCHAR, mensaje VARCHAR, ventaid INT)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
BEGIN
    IF NOT EXISTS (SELECT 1 FROM Ventas v WHERE v.VentaID = p_venta) THEN
        RAISE EXCEPTION 'La venta % no existe', p_venta;
    END IF;
    IF EXISTS (SELECT 1 FROM Ventas v WHERE v.VentaID = p_venta AND v.Estado = 'ANULADO') THEN
        RAISE EXCEPTION 'La venta % ya se encuentra anulada', p_venta;
    END IF;
    UPDATE Ventas v
       SET Estado = 'ANULADO', MotivoAnulacion = p_motivo,
           UsuarioAnulaID = p_usuario, FechaAnulacion = now()
     WHERE v.VentaID = p_venta;
    RETURN QUERY SELECT 'OK'::varchar, 'Venta anulada correctamente'::varchar, p_venta;
END $$;

-- 5) sp_reporte_detalladoventas(inicio, fin, usuario, categoria)
CREATE OR REPLACE FUNCTION sp_reporte_detalladoventas(p_inicio DATE, p_fin DATE, p_usuario INT, p_categoria INT)
RETURNS TABLE(ventaid INT, fechaemision TIMESTAMP, comprobante VARCHAR, cajero VARCHAR,
              cliente VARCHAR, categoria VARCHAR, monto NUMERIC, formaspago TEXT, estado VARCHAR)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
BEGIN
    RETURN QUERY
    SELECT v.VentaID, v.FechaEmision, v.NumeroComprobante, u.NombreCompleto, v.ClienteNombre,
           c.Nombre, vd.Monto,
           (SELECT string_agg(p.FormaPago, ', ' ORDER BY p.PagoID)
              FROM PagosRegistrados p WHERE p.VentaID = v.VentaID),
           v.Estado
      FROM Ventas v
      JOIN Usuarios u ON u.UsuarioID = v.UsuarioID
      JOIN VentaDetalle vd ON vd.VentaID = v.VentaID
      LEFT JOIN CategoriasVenta c ON c.CategoriaID = vd.CategoriaID
     WHERE v.FechaEmision::date BETWEEN p_inicio AND p_fin
       AND (p_usuario IS NULL OR v.UsuarioID = p_usuario)
       AND (p_categoria IS NULL OR vd.CategoriaID = p_categoria)
     ORDER BY v.VentaID, vd.DetalleID;
END $$;

-- 6) sp_reporte_porcaja(inicio, fin, usuario)
CREATE OR REPLACE FUNCTION sp_reporte_porcaja(p_inicio DATE, p_fin DATE, p_usuario INT)
RETURNS TABLE(sesionid INT, cajero VARCHAR, turno VARCHAR, fechainicio TIMESTAMP, fechacierre TIMESTAMP,
              saldoinicial NUMERIC, saldofinal NUMERIC, estado VARCHAR, cantidadventas INT, totalventas NUMERIC)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
BEGIN
    RETURN QUERY
    SELECT s.SesionID, u.NombreCompleto, COALESCE(t.Nombre, 'GENERAL')::varchar,
           s.FechaInicio, s.FechaCierre, s.SaldoInicial, s.SaldoFinal, s.Estado,
           (SELECT COUNT(*)::int FROM Ventas v WHERE v.SesionID = s.SesionID AND v.Estado <> 'ANULADO'),
           (SELECT COALESCE(SUM(v.Total), 0) FROM Ventas v WHERE v.SesionID = s.SesionID AND v.Estado <> 'ANULADO')
      FROM SesionesCaja s
      JOIN Usuarios u ON u.UsuarioID = s.UsuarioID
      LEFT JOIN Turnos t ON t.TurnoID = s.TurnoID
     WHERE s.FechaInicio::date BETWEEN p_inicio AND p_fin
       AND (p_usuario IS NULL OR s.UsuarioID = p_usuario)
     ORDER BY s.SesionID;
END $$;
