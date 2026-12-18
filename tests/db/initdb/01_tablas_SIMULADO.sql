-- =====================================================================
--  SIMULADO - BD LOCAL DE PRUEBAS. NUNCA EJECUTAR CONTRA PRODUCCION.
--  Crea las mismas tablas en public (cliente 1) y en cliente2 (cliente 2).
-- =====================================================================
\set ON_ERROR_STOP on

CREATE SCHEMA IF NOT EXISTS cliente2;

SET search_path TO public;
\ir comun/tablas_SIMULADO.sql

SET search_path TO cliente2;
\ir comun/tablas_SIMULADO.sql

RESET search_path;
