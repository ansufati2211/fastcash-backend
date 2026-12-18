-- =====================================================================
--  SIMULADO - BD LOCAL DE PRUEBAS. NUNCA EJECUTAR CONTRA PRODUCCION.
--  Las 9 funciones almacenadas que llama el codigo Java, como stubs con
--  la firma actual de cada cliente. Reemplazar por el volcado real.
--
--    Funcion                            public (C1)        cliente2 (C2)
--    sp_caja_abrir                      (int, numeric)     (int)
--    sp_caja_cerrar                     (int, numeric)     (int)
--    sp_operacion_obtenercierreactual   (int) columnas C1  (int) columnas C2
--    sp_caja_cierreautomatico           ()                 ()
--    sp_ventas_registrar                (int,int,varchar,varchar,jsonb,jsonb,varchar)
--    sp_historialventas_filtrado        (int, int)
--    sp_operacion_anularventa           (int, int, varchar)
--    sp_reporte_detalladoventas         (date, date, int, int)
--    sp_reporte_porcaja                 (date, date, int)
-- =====================================================================
\set ON_ERROR_STOP on

-- ---------------------------------------------------------------------
--  CLIENTE 1: esquema public
-- ---------------------------------------------------------------------
SET search_path TO public;
\ir comun/funciones_comunes_SIMULADO.sql

-- 7) sp_caja_abrir(usuario, saldoInicial)  [C1: 2 parametros]
CREATE OR REPLACE FUNCTION sp_caja_abrir(p_usuario INT, p_saldo NUMERIC)
RETURNS INT
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE v_turno INT; v_id INT;
BEGIN
    IF EXISTS (SELECT 1 FROM SesionesCaja s WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO') THEN
        RAISE EXCEPTION 'El usuario ya tiene una caja abierta';
    END IF;
    SELECT ut.TurnoID INTO v_turno FROM UsuarioTurnos ut
     WHERE ut.UsuarioID = p_usuario AND ut.Activo
     ORDER BY ut.FechaAsignacion DESC, ut.UsuarioTurnoID DESC LIMIT 1;
    INSERT INTO SesionesCaja (UsuarioID, TurnoID, FechaInicio, SaldoInicial, Estado)
    VALUES (p_usuario, v_turno, now(), COALESCE(p_saldo, 0), 'ABIERTO')
    RETURNING SesionesCaja.SesionID INTO v_id;
    RETURN v_id;
END $$;

-- 8) sp_caja_cerrar(usuario, saldoFinalReal)  [C1: 2 parametros]
CREATE OR REPLACE FUNCTION sp_caja_cerrar(p_usuario INT, p_saldo NUMERIC)
RETURNS TABLE(status VARCHAR, mensaje VARCHAR, sesionid INT, saldoinicial NUMERIC,
              ventasefectivo NUMERIC, saldoesperado NUMERIC, saldoreal NUMERIC, diferencia NUMERIC)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE v_sesion INT; v_ini NUMERIC; v_efec NUMERIC;
BEGIN
    SELECT s.SesionID, COALESCE(s.SaldoInicial, 0) INTO v_sesion, v_ini FROM SesionesCaja s
     WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO' ORDER BY s.SesionID DESC LIMIT 1;
    IF v_sesion IS NULL THEN
        RAISE EXCEPTION 'No hay caja abierta';
    END IF;
    SELECT COALESCE(SUM(p.MontoPagado), 0) INTO v_efec
      FROM PagosRegistrados p JOIN Ventas v ON v.VentaID = p.VentaID
     WHERE v.SesionID = v_sesion AND v.Estado <> 'ANULADO' AND p.FormaPago = 'EFECTIVO';
    UPDATE SesionesCaja s SET Estado = 'CERRADO', FechaCierre = now(), SaldoFinal = p_saldo
     WHERE s.SesionID = v_sesion;
    RETURN QUERY SELECT 'OK'::varchar, 'Caja cerrada correctamente'::varchar, v_sesion, v_ini,
                        v_efec, v_ini + v_efec, p_saldo, p_saldo - (v_ini + v_efec);
END $$;

-- 9) sp_operacion_obtenercierreactual(usuario)  [C1: columnas con saldo y efectivo]
CREATE OR REPLACE FUNCTION sp_operacion_obtenercierreactual(p_usuario INT)
RETURNS TABLE(turnonombre VARCHAR, fechaapertura TIMESTAMP, saldoinicial NUMERIC, ventasefectivo NUMERIC,
              ventasdigital NUMERIC, ventastarjeta NUMERIC, totalvendido NUMERIC,
              saldoesperadoencaja NUMERIC, totalanulado NUMERIC)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE v_sesion INT;
BEGIN
    SELECT s.SesionID INTO v_sesion FROM SesionesCaja s
     WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO' ORDER BY s.SesionID DESC LIMIT 1;
    IF v_sesion IS NULL THEN
        RAISE EXCEPTION 'No hay caja abierta';
    END IF;
    RETURN QUERY
    SELECT COALESCE(t.Nombre, 'GENERAL')::varchar, s.FechaInicio, COALESCE(s.SaldoInicial, 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago = 'EFECTIVO'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago NOT IN ('EFECTIVO', 'TARJETA')), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago = 'TARJETA'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO'), 0),
           COALESCE(s.SaldoInicial, 0)
             + COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago = 'EFECTIVO'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado = 'ANULADO'), 0)
      FROM SesionesCaja s
      LEFT JOIN Turnos t ON t.TurnoID = s.TurnoID
      LEFT JOIN Ventas v ON v.SesionID = s.SesionID
      LEFT JOIN PagosRegistrados p ON p.VentaID = v.VentaID
     WHERE s.SesionID = v_sesion
     GROUP BY t.Nombre, s.FechaInicio, s.SaldoInicial;
END $$;

-- ---------------------------------------------------------------------
--  CLIENTE 2: esquema cliente2
-- ---------------------------------------------------------------------
SET search_path TO cliente2;
\ir comun/funciones_comunes_SIMULADO.sql

-- 7) sp_caja_abrir(usuario)  [C2: 1 parametro, sin saldo]
CREATE OR REPLACE FUNCTION sp_caja_abrir(p_usuario INT)
RETURNS INT
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE v_turno INT; v_id INT;
BEGIN
    IF EXISTS (SELECT 1 FROM SesionesCaja s WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO') THEN
        RAISE EXCEPTION 'El usuario ya tiene una caja abierta';
    END IF;
    SELECT ut.TurnoID INTO v_turno FROM UsuarioTurnos ut
     WHERE ut.UsuarioID = p_usuario AND ut.Activo
     ORDER BY ut.FechaAsignacion DESC, ut.UsuarioTurnoID DESC LIMIT 1;
    INSERT INTO SesionesCaja (UsuarioID, TurnoID, FechaInicio, SaldoInicial, Estado)
    VALUES (p_usuario, v_turno, now(), NULL, 'ABIERTO')
    RETURNING SesionesCaja.SesionID INTO v_id;
    RETURN v_id;
END $$;

-- 8) sp_caja_cerrar(usuario)  [C2: 1 parametro, sin saldo]
CREATE OR REPLACE FUNCTION sp_caja_cerrar(p_usuario INT)
RETURNS TABLE(status VARCHAR, mensaje VARCHAR, sesionid INT, ventasqr NUMERIC,
              ventastransferencia NUMERIC, ventastarjeta NUMERIC, totalvendido NUMERIC)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE v_sesion INT;
BEGIN
    SELECT s.SesionID INTO v_sesion FROM SesionesCaja s
     WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO' ORDER BY s.SesionID DESC LIMIT 1;
    IF v_sesion IS NULL THEN
        RAISE EXCEPTION 'No hay caja abierta';
    END IF;
    UPDATE SesionesCaja s SET Estado = 'CERRADO', FechaCierre = now() WHERE s.SesionID = v_sesion;
    RETURN QUERY
    SELECT 'OK'::varchar, 'Caja cerrada correctamente'::varchar, v_sesion,
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE p.FormaPago NOT IN ('TARJETA', 'TRANSFERENCIA')), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE p.FormaPago = 'TRANSFERENCIA'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE p.FormaPago = 'TARJETA'), 0),
           COALESCE(SUM(p.MontoPagado), 0)
      FROM Ventas v JOIN PagosRegistrados p ON p.VentaID = v.VentaID
     WHERE v.SesionID = v_sesion AND v.Estado <> 'ANULADO';
END $$;

-- 9) sp_operacion_obtenercierreactual(usuario)  [C2: columnas QR / transferencia / tarjeta]
CREATE OR REPLACE FUNCTION sp_operacion_obtenercierreactual(p_usuario INT)
RETURNS TABLE(turnonombre VARCHAR, fechaapertura TIMESTAMP, ventasqr NUMERIC, ventastransferencia NUMERIC,
              ventastarjeta NUMERIC, totalvendido NUMERIC, totalanulado NUMERIC)
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
#variable_conflict use_column
DECLARE v_sesion INT;
BEGIN
    SELECT s.SesionID INTO v_sesion FROM SesionesCaja s
     WHERE s.UsuarioID = p_usuario AND s.Estado = 'ABIERTO' ORDER BY s.SesionID DESC LIMIT 1;
    IF v_sesion IS NULL THEN
        RAISE EXCEPTION 'No hay caja abierta';
    END IF;
    RETURN QUERY
    SELECT COALESCE(t.Nombre, 'GENERAL')::varchar, s.FechaInicio,
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago NOT IN ('TARJETA', 'TRANSFERENCIA')), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago = 'TRANSFERENCIA'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO' AND p.FormaPago = 'TARJETA'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado <> 'ANULADO'), 0),
           COALESCE(SUM(p.MontoPagado) FILTER (WHERE v.Estado = 'ANULADO'), 0)
      FROM SesionesCaja s
      LEFT JOIN Turnos t ON t.TurnoID = s.TurnoID
      LEFT JOIN Ventas v ON v.SesionID = s.SesionID
      LEFT JOIN PagosRegistrados p ON p.VentaID = v.VentaID
     WHERE s.SesionID = v_sesion
     GROUP BY t.Nombre, s.FechaInicio;
END $$;

RESET search_path;
