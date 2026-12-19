<#
=====================================================================
 Migracion de la BD de FastCash (Railway -> Neon). Version PowerShell
 (Windows PowerShell 5.1 o PowerShell 7). Hace lo mismo que scripts/migrar-bd.sh.
 Copia completa (estructura + datos) de los esquemas public (C1) y cliente2 (C2)
 con pg_dump/pg_restore de postgres:17-alpine en Docker.

 Uso:  .\scripts\migrar-bd.ps1 <volcar|restaurar|verificar|todo>
   volcar     pg_dump de ORIGEN_URL -> $CARPETA\fastcash-<fecha>.dump + conteos del origen
   restaurar  restaura el ultimo volcado (o $env:ARCHIVO) en DESTINO_URL (debe estar vacia)
   verificar  compara filas por tabla, secuencias y objetos del destino con los del origen
              al volcar; si ORIGEN_URL esta definida, avisa si el origen cambio despues
   todo       volcar + restaurar + verificar

 Variables de entorno (las URL nunca se escriben en el comando ni en archivos):
   $env:ORIGEN_URL   = 'postgresql://USUARIO:CLAVE@HOST:PUERTO/BASE?sslmode=require'
   $env:DESTINO_URL  = 'postgresql://USUARIO:CLAVE@ep-xxxx.REGION.aws.neon.tech/neondb?sslmode=require'
                       (conexion DIRECTA de Neon, sin '-pooler')
   $env:RED_DOCKER   red Docker para llegar a las BD (con Neon no hace falta: dejar vacia)
   $env:ESQUEMAS     por defecto 'public cliente2'
   $env:CARPETA      por defecto .\respaldos (los .dump llevan datos reales: no versionar)
   $env:ARCHIVO      volcado a restaurar (por defecto el mas reciente)
   $env:IMAGEN_PG    por defecto postgres:17-alpine

 Seguridad: no restaura nunca en un host de Railway, ni sobre una BD con tablas,
 ni con DESTINO_URL igual a ORIGEN_URL. No borra nada del origen.
=====================================================================
#>
param([Parameter(Position = 0)][string]$Comando = '')

$ErrorActionPreference = 'Stop'
function Get-Valor([string]$nombre, [string]$defecto) {
    $v = [Environment]::GetEnvironmentVariable($nombre)
    if ([string]::IsNullOrEmpty($v)) { return $defecto } else { return $v }
}
$Esquemas = Get-Valor 'ESQUEMAS' 'public cliente2'
$env:ESQUEMAS = $Esquemas
$Carpeta  = Get-Valor 'CARPETA' (Join-Path (Get-Location) 'respaldos')
$ImagenPg = Get-Valor 'IMAGEN_PG' 'postgres:17-alpine'
$Red      = Get-Valor 'RED_DOCKER' ''
New-Item -ItemType Directory -Force $Carpeta | Out-Null
$Carpeta  = (Resolve-Path $Carpeta).Path

function Stop-Migracion([string]$msg) { Write-Host "ERROR: $msg" -ForegroundColor Red; exit 1 }
function Hide-Clave([string]$url) { return ($url -replace '(://)[^@/]*@', '$1***@') }
function Assert-Variable([string]$nombre) {
    if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($nombre))) { Stop-Migracion "falta la variable $nombre" }
}

# Ejecuta un script sh dentro de postgres:17-alpine. El script se escribe en la carpeta
# montada (solo lleva nombres de variables, nunca las URL), y las URL pasan como
# variables de entorno (docker -e NOMBRE sin valor).
function Invoke-Pg([string]$script, [string]$entrada = $null) {
    $archivo = Join-Path $Carpeta '.paso.sh'
    [IO.File]::WriteAllText($archivo, "set -e`numask 077`n" + ($script -replace "`r", '') + "`n")
    $dockerArgs = @('run', '--rm', '-i')
    if ($Red) { $dockerArgs += @('--network', $Red) }
    $dockerArgs += @('-e', 'ORIGEN_URL', '-e', 'DESTINO_URL', '-e', 'ESQUEMAS', '-e', 'PGCONNECT_TIMEOUT=15',
               '-v', "${Carpeta}:/respaldos", $ImagenPg, 'sh', '/respaldos/.paso.sh')
    try {
        if ($null -ne $entrada) { $salida = $entrada | & docker @dockerArgs } else { $salida = & docker @dockerArgs }
        if ($LASTEXITCODE -ne 0) { Stop-Migracion "fallo el paso en Docker (codigo $LASTEXITCODE)" }
        return $salida
    } finally { Remove-Item $archivo -ErrorAction SilentlyContinue }
}

$SqlConteos = @'
SELECT 'tabla    ' || n.nspname || '.' || c.relname || ' = ' ||
       (xpath('/row/c/text()', query_to_xml(format('SELECT count(*) AS c FROM %I.%I', n.nspname, c.relname), false, true, '')))[1]::text
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind IN ('r', 'p') AND n.nspname = ANY (string_to_array(:'esquemas', ' '))
UNION ALL
SELECT 'secuencia ' || schemaname || '.' || sequencename || ' = ' || coalesce(last_value::text, 'sin usar')
FROM pg_sequences WHERE schemaname = ANY (string_to_array(:'esquemas', ' '))
UNION ALL
SELECT 'objetos  ' || n.nspname || ' = ' ||
       (SELECT count(*) FROM pg_class t WHERE t.relnamespace = n.oid AND t.relkind IN ('r', 'p')) || ' tablas, ' ||
       (SELECT count(*) FROM pg_class v WHERE v.relnamespace = n.oid AND v.relkind IN ('v', 'm')) || ' vistas, ' ||
       (SELECT count(*) FROM pg_proc p WHERE p.pronamespace = n.oid) || ' funciones, ' ||
       (SELECT count(*) FROM pg_index i JOIN pg_class ic ON ic.oid = i.indexrelid WHERE ic.relnamespace = n.oid) || ' indices'
FROM pg_namespace n WHERE n.nspname = ANY (string_to_array(:'esquemas', ' '))
ORDER BY 1;
'@

# Escribe en la carpeta los conteos de la BD de la variable indicada (ORIGEN_URL o DESTINO_URL).
function Save-Conteos([string]$variable, [string]$nombre) {
    Invoke-Pg "psql `"`$$variable`" -X -q -tA -v ON_ERROR_STOP=1 -v esquemas=`"`$ESQUEMAS`" > /respaldos/$nombre" $SqlConteos | Out-Null
}
function Read-Lineas([string]$nombre) { return @(Get-Content (Join-Path $Carpeta $nombre) | Where-Object { $_ -ne '' }) }

function Invoke-Volcar {
    Assert-Variable 'ORIGEN_URL'
    $nombre = 'fastcash-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.dump'
    $filtro = ($Esquemas -split ' ' | Where-Object { $_ } | ForEach-Object { "-n $_" }) -join ' '
    Write-Host "Volcando $(Hide-Clave $env:ORIGEN_URL) (esquemas: $Esquemas) -> $Carpeta\$nombre"
    Invoke-Pg "pg_dump `"`$ORIGEN_URL`" --format=custom --compress=6 $filtro --file=/respaldos/$nombre" | Out-Null
    Save-Conteos 'ORIGEN_URL' "$nombre.conteos-origen.txt"
    $kb = [math]::Round((Get-Item (Join-Path $Carpeta $nombre)).Length / 1KB)
    $tablas = @(Read-Lineas "$nombre.conteos-origen.txt" | Where-Object { $_ -like 'tabla*' }).Count
    Write-Host "  volcado: $kb KB; tablas contadas: $tablas; conteos en $Carpeta\$nombre.conteos-origen.txt"
    Set-Content -Path (Join-Path $Carpeta 'ULTIMO') -Value $nombre -Encoding ascii
}

function Get-Archivo {
    $a = Get-Valor 'ARCHIVO' ''
    if (-not $a -and (Test-Path (Join-Path $Carpeta 'ULTIMO'))) { $a = (Get-Content (Join-Path $Carpeta 'ULTIMO') -TotalCount 1).Trim() }
    if (-not $a) { Stop-Migracion "no hay volcado: ejecute 'volcar' o defina `$env:ARCHIVO" }
    $a = Split-Path $a -Leaf
    if (-not (Test-Path (Join-Path $Carpeta $a))) { Stop-Migracion "no existe $Carpeta\$a" }
    return $a
}

function Assert-Destino {
    Assert-Variable 'DESTINO_URL'
    if ($env:DESTINO_URL -match 'railway|rlwy\.net') { Stop-Migracion 'DESTINO_URL apunta a Railway; la restauracion es solo para el servidor nuevo' }
    if ($env:DESTINO_URL -eq $env:ORIGEN_URL) { Stop-Migracion 'DESTINO_URL es igual a ORIGEN_URL' }
    if ($env:DESTINO_URL -match '-pooler\.') { Stop-Migracion 'DESTINO_URL usa el pooler de Neon (-pooler); use la conexion directa' }
}

function Invoke-Restaurar {
    Assert-Destino
    $a = Get-Archivo
    $sql = "SELECT count(*) FROM pg_tables WHERE schemaname = ANY (string_to_array(:'esquemas', ' '));"
    $n = (Invoke-Pg "psql `"`$DESTINO_URL`" -X -q -tA -v ON_ERROR_STOP=1 -v esquemas=`"`$ESQUEMAS`"" $sql | Select-Object -First 1).Trim()
    if ($n -ne '0') { Stop-Migracion "el destino ya tiene $n tablas en ($Esquemas). Use una BD vacia (no se sobrescribe nada)." }
    Write-Host "Restaurando $Carpeta\$a en $(Hide-Clave $env:DESTINO_URL)"
    # El esquema public ya existe en una BD nueva: se quita su CREATE/COMMENT de la lista.
    # Sin duenos ni permisos de Railway. Todo en una transaccion: si algo falla, el destino queda igual.
    Invoke-Pg @"
pg_restore -l /respaldos/$a | grep -vE ' SCHEMA - public | COMMENT - SCHEMA public ' > /tmp/lista
pg_restore --dbname="`$DESTINO_URL" --use-list=/tmp/lista --no-owner --no-privileges --exit-on-error --single-transaction /respaldos/$a
psql "`$DESTINO_URL" -X -q -c ANALYZE
"@ | Out-Null
    Write-Host '  restaurado y analizado'
}

function Invoke-Verificar {
    Assert-Variable 'DESTINO_URL'
    $a = Get-Archivo
    $refNombre = "$a.conteos-origen.txt"
    if (-not (Test-Path (Join-Path $Carpeta $refNombre))) { Stop-Migracion "faltan los conteos del origen: $Carpeta\$refNombre" }
    Save-Conteos 'DESTINO_URL' "$a.conteos-destino.txt"
    $ref = Read-Lineas $refNombre
    $dest = Read-Lineas "$a.conteos-destino.txt"
    $ok = $true
    Write-Host 'Comparando conteos (origen al volcar vs destino):'
    $dif = Compare-Object $ref $dest
    if (-not $dif) {
        Write-Host "  IGUALES: $(@($dest | Where-Object { $_ -like 'tabla*' }).Count) tablas, $(@($dest | Where-Object { $_ -like 'secuencia*' }).Count) secuencias"
        $dest | Where-Object { $_ -like 'objetos*' } | ForEach-Object { Write-Host "  $_" }
    } else {
        $ok = $false
        Write-Host '  DIFERENTES (<= origen, => destino):' -ForegroundColor Yellow
        $dif | Select-Object -First 40 | ForEach-Object { Write-Host "  $($_.SideIndicator) $($_.InputObject)" }
        $dif | ForEach-Object { "$($_.SideIndicator) $($_.InputObject)" } | Set-Content (Join-Path $Carpeta "$a.diferencias.txt")
    }
    if (-not [string]::IsNullOrEmpty($env:ORIGEN_URL)) {
        Save-Conteos 'ORIGEN_URL' "$a.conteos-origen-ahora.txt"
        $ahora = Read-Lineas "$a.conteos-origen-ahora.txt"
        $cambio = Compare-Object $ref $ahora
        if (-not $cambio) {
            Write-Host '  El origen no cambio desde el volcado (no hubo escrituras en la ventana)'
        } else {
            $ok = $false
            Write-Host '  ATENCION: el ORIGEN cambio despues del volcado (hubo ventas u otras escrituras):' -ForegroundColor Yellow
            $cambio | Select-Object -First 20 | ForEach-Object { Write-Host "  $($_.SideIndicator) $($_.InputObject)" }
            Write-Host '  Repetir volcar + restaurar (en una BD vacia) con las ventas detenidas.'
        }
    }
    if ($ok) { Write-Host 'VERIFICACION OK' -ForegroundColor Green } else { Write-Host 'VERIFICACION CON DIFERENCIAS' -ForegroundColor Red; exit 1 }
}

switch ($Comando) {
    'volcar'    { Invoke-Volcar }
    'restaurar' { Invoke-Restaurar }
    'verificar' { Invoke-Verificar }
    'todo'      { Invoke-Volcar; Invoke-Restaurar; Invoke-Verificar }
    default     { Get-Content $PSCommandPath -TotalCount 26 | Select-Object -Skip 1; exit 2 }
}
