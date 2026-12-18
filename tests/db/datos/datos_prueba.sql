-- =====================================================================
--  DATOS DE PRUEBA - SOLO BD LOCAL. NUNCA EJECUTAR CONTRA PRODUCCION.
--  Lo ejecutan las pruebas de contrato antes de cada recorrido para que
--  las respuestas sean deterministas (IDs reiniciados).
--  Contrasena de todos los usuarios de prueba: Clave-Prueba-123
--  (hash bcrypt fijo, generado con pgcrypto; no es una credencial real).
--  Los datos de cada esquema son distintos a proposito para detectar
--  cualquier mezcla entre clientes.
--  Tablas y columnas: las del esquema real de produccion (PostgreSQL 17).
--  Los roles se llaman ADMINISTRADOR y CAJERO porque las funciones reales
--  reconocen al administrador por el nombre 'ADMINISTRADOR'.
-- =====================================================================

-- ------------------------- public (cliente 1) ------------------------
TRUNCATE public.ComprobantesEmitidos, public.PagosRegistrados, public.VentaDetalle, public.Ventas,
         public.SesionesCaja, public.UsuarioTurnos, public.Usuarios, public.Roles, public.Turnos,
         public.CategoriasVenta, public.EntidadesFinancieras, public.TiposComprobante,
         public.SysConfig_Licencia
         RESTART IDENTITY CASCADE;

INSERT INTO public.Roles (Nombre, Descripcion) VALUES
  ('ADMINISTRADOR', 'Administrador C1'),
  ('CAJERO', 'Cajero C1');

INSERT INTO public.Turnos (Nombre, HoraInicio, HoraFin, Activo) VALUES
  ('MAÑANA', '07:00', '15:00', TRUE),
  ('NOCHE',  '15:00', '23:00', TRUE);

INSERT INTO public.Usuarios (RolID, NombreCompleto, Username, Pswd, Activo, FechaRegistro) VALUES
  (1, 'Admin Cliente Uno',    'admin1',    '$2a$10$7ZQyKKL5w272ZpcjJCWpn.mjNRlMoanUNjlqZXHbkSKodckJG57Hu', TRUE,  '2026-01-01 08:00:00'),
  (2, 'Cajera Cliente Uno',   'cajero1',   '$2a$10$7ZQyKKL5w272ZpcjJCWpn.mjNRlMoanUNjlqZXHbkSKodckJG57Hu', TRUE,  '2026-01-01 08:00:00'),
  (2, 'Inactivo Cliente Uno', 'inactivo1', '$2a$10$7ZQyKKL5w272ZpcjJCWpn.mjNRlMoanUNjlqZXHbkSKodckJG57Hu', FALSE, '2026-01-01 08:00:00');

INSERT INTO public.UsuarioTurnos (UsuarioID, TurnoID, FechaAsignacion, AdminAsignaID, Activo) VALUES
  (2, 1, current_date, 1, TRUE);

INSERT INTO public.CategoriasVenta (Nombre, Activo) VALUES
  ('Recargas C1', TRUE), ('Servicios C1', TRUE), ('Antigua C1', FALSE);

INSERT INTO public.EntidadesFinancieras (Nombre, Tipo, Activo) VALUES
  ('BCP C1', 'BANCO', TRUE), ('YAPE C1', 'BILLETERA', TRUE);

INSERT INTO public.TiposComprobante (CodigoSUNAT, Nombre, Serie, CorrelativoActual, RequiereClienteIdentificado, AfectaIGV, PermiteAnular) VALUES
  ('00', 'TICKET', 'T001', 0, FALSE, FALSE, TRUE),
  ('03', 'BOLETA', 'B001', 0, TRUE,  TRUE,  TRUE);

-- Caja olvidada de ayer (la debe cerrar sp_caja_cierreautomatico al arrancar)
INSERT INTO public.SesionesCaja (UsuarioID, TurnoID, FechaInicio, SaldoInicial, Estado) VALUES
  (1, 1, now() - interval '1 day', 10.00, 'ABIERTO');

-- ------------------------- cliente2 (cliente 2) ----------------------
TRUNCATE cliente2.ComprobantesEmitidos, cliente2.PagosRegistrados, cliente2.VentaDetalle, cliente2.Ventas,
         cliente2.SesionesCaja, cliente2.UsuarioTurnos, cliente2.Usuarios, cliente2.Roles, cliente2.Turnos,
         cliente2.CategoriasVenta, cliente2.EntidadesFinancieras, cliente2.TiposComprobante,
         cliente2.SysConfig_Licencia
         RESTART IDENTITY CASCADE;

INSERT INTO cliente2.Roles (Nombre, Descripcion) VALUES
  ('ADMINISTRADOR', 'Administrador C2'),
  ('CAJERO', 'Cajero C2');

INSERT INTO cliente2.Turnos (Nombre, HoraInicio, HoraFin, Activo) VALUES
  ('DIA C2',   '08:00', '16:00', TRUE),
  ('TARDE C2', '16:00', '22:00', TRUE);

INSERT INTO cliente2.Usuarios (RolID, NombreCompleto, Username, Pswd, Activo, FechaRegistro) VALUES
  (1, 'Admin Cliente Dos',    'admin2',    '$2a$10$7ZQyKKL5w272ZpcjJCWpn.mjNRlMoanUNjlqZXHbkSKodckJG57Hu', TRUE,  '2026-02-02 09:00:00'),
  (2, 'Cajera Cliente Dos',   'cajero2',   '$2a$10$7ZQyKKL5w272ZpcjJCWpn.mjNRlMoanUNjlqZXHbkSKodckJG57Hu', TRUE,  '2026-02-02 09:00:00'),
  (2, 'Inactivo Cliente Dos', 'inactivo2', '$2a$10$7ZQyKKL5w272ZpcjJCWpn.mjNRlMoanUNjlqZXHbkSKodckJG57Hu', FALSE, '2026-02-02 09:00:00');

INSERT INTO cliente2.UsuarioTurnos (UsuarioID, TurnoID, FechaAsignacion, AdminAsignaID, Activo) VALUES
  (2, 2, current_date, 1, TRUE);

INSERT INTO cliente2.CategoriasVenta (Nombre, Activo) VALUES
  ('Giros C2', TRUE), ('Depositos C2', TRUE), ('Antigua C2', FALSE);

INSERT INTO cliente2.EntidadesFinancieras (Nombre, Tipo, Activo) VALUES
  ('INTERBANK C2', 'BANCO', TRUE), ('PLIN C2', 'BILLETERA', TRUE);

INSERT INTO cliente2.TiposComprobante (CodigoSUNAT, Nombre, Serie, CorrelativoActual, RequiereClienteIdentificado, AfectaIGV, PermiteAnular) VALUES
  ('00', 'TICKET', 'T201', 0, FALSE, FALSE, TRUE),
  ('03', 'BOLETA', 'B201', 0, TRUE,  TRUE,  TRUE);

-- SaldoInicial es NOT NULL en el esquema real; C2 abre siempre con 0 (cliente2.sp_caja_abrir).
INSERT INTO cliente2.SesionesCaja (UsuarioID, TurnoID, FechaInicio, SaldoInicial, Estado) VALUES
  (1, 1, now() - interval '1 day', 0, 'ABIERTO');
