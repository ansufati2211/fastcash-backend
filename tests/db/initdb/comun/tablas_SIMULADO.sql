-- =====================================================================
--  SIMULADO - NO ES EL ESQUEMA REAL DE PRODUCCION
--  Estructura deducida del codigo Java (entidades JPA y SQL de los
--  servicios). Reemplazar por el volcado real (pg_dump --schema-only)
--  cuando este disponible.
--
--  Se ejecuta una vez por esquema: las tablas se crean en el primer
--  esquema del search_path que fija el archivo que lo incluye.
--  Identificadores sin comillas = minusculas, igual que el SQL de la app.
-- =====================================================================

CREATE TABLE Roles (
    RolID        SERIAL PRIMARY KEY,
    Nombre       VARCHAR(50)  NOT NULL,
    Descripcion  VARCHAR(200)
);

CREATE TABLE Turnos (
    TurnoID     SERIAL PRIMARY KEY,
    Nombre      VARCHAR(50) NOT NULL,
    HoraInicio  TIME,
    HoraFin     TIME,
    Activo      BOOLEAN DEFAULT TRUE
);

CREATE TABLE Usuarios (
    UsuarioID       SERIAL PRIMARY KEY,
    RolID           INT REFERENCES Roles(RolID),
    NombreCompleto  VARCHAR(150),
    Username        VARCHAR(50) NOT NULL UNIQUE,
    Pswd            VARCHAR(255) NOT NULL,
    Activo          BOOLEAN DEFAULT TRUE,
    FechaRegistro   TIMESTAMP DEFAULT now(),
    UltimoAcceso    TIMESTAMP
);

CREATE TABLE UsuarioTurnos (
    UsuarioTurnoID   SERIAL PRIMARY KEY,
    UsuarioID        INT REFERENCES Usuarios(UsuarioID),
    TurnoID          INT REFERENCES Turnos(TurnoID),
    FechaAsignacion  DATE DEFAULT current_date,
    AdminAsignaID    INT,
    Activo           BOOLEAN DEFAULT TRUE
);

CREATE TABLE SesionesCaja (
    SesionID      SERIAL PRIMARY KEY,
    UsuarioID     INT REFERENCES Usuarios(UsuarioID),
    TurnoID       INT,
    FechaInicio   TIMESTAMP DEFAULT now(),
    FechaCierre   TIMESTAMP,
    SaldoInicial  NUMERIC(12,2),
    SaldoFinal    NUMERIC(12,2),
    Estado        VARCHAR(20) DEFAULT 'ABIERTO'
);

CREATE TABLE CategoriasVenta (
    CategoriaID  SERIAL PRIMARY KEY,
    Nombre       VARCHAR(100),
    Activo       BOOLEAN DEFAULT TRUE
);

CREATE TABLE EntidadesFinancieras (
    EntidadID  SERIAL PRIMARY KEY,
    Nombre     VARCHAR(100),
    Tipo       VARCHAR(20),
    Activo     BOOLEAN DEFAULT TRUE
);

CREATE TABLE TiposComprobante (
    TipoID                       SERIAL PRIMARY KEY,
    CodigoSUNAT                  VARCHAR(5),
    Nombre                       VARCHAR(50),
    Serie                        VARCHAR(10),
    CorrelativoActual            INT DEFAULT 0,
    RequiereClienteIdentificado  BOOLEAN DEFAULT FALSE,
    AfectaIGV                    BOOLEAN DEFAULT FALSE,
    PermiteAnular                BOOLEAN DEFAULT TRUE
);

CREATE TABLE Ventas (
    VentaID             SERIAL PRIMARY KEY,
    UsuarioID           INT REFERENCES Usuarios(UsuarioID),
    SesionID            INT REFERENCES SesionesCaja(SesionID),
    TipoComprobanteID   INT REFERENCES TiposComprobante(TipoID),
    NumeroComprobante   VARCHAR(30),
    ClienteDoc          VARCHAR(20),
    ClienteNombre       VARCHAR(150),
    ComprobanteExterno  VARCHAR(50),
    Total               NUMERIC(12,2) DEFAULT 0,
    FechaEmision        TIMESTAMP DEFAULT now(),
    Estado              VARCHAR(20) DEFAULT 'PAGADO',
    MotivoAnulacion     VARCHAR(250),
    UsuarioAnulaID      INT,
    FechaAnulacion      TIMESTAMP
);

CREATE TABLE VentaDetalle (
    DetalleID    SERIAL PRIMARY KEY,
    VentaID      INT REFERENCES Ventas(VentaID),
    CategoriaID  INT REFERENCES CategoriasVenta(CategoriaID),
    Monto        NUMERIC(12,2)
);

CREATE TABLE PagosRegistrados (
    PagoID               SERIAL PRIMARY KEY,
    VentaID              INT REFERENCES Ventas(VentaID),
    FormaPago            VARCHAR(20),
    MontoPagado          NUMERIC(12,2),
    EntidadFinancieraID  INT REFERENCES EntidadesFinancieras(EntidadID),
    NumeroOperacion      VARCHAR(50),
    LoteTarjeta          VARCHAR(20),
    Ultimos4Digitos      VARCHAR(4),
    NombreTitular        VARCHAR(150)
);
