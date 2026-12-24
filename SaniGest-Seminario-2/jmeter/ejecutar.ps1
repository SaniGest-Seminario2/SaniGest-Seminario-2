<#
Ejecuta un plan de JMeter por consola y genera su reporte HTML en jmeter/resultados.
Uso:  ./jmeter/ejecutar.ps1 01-humo
      ./jmeter/ejecutar.ps1 03-carga -Propiedades usuarios=50,duracion=300
#>
param(
    [Parameter(Mandatory)][string]$Plan,
    [string[]]$Propiedades = @(),
    [string]$Password = $env:DEV_SEED_PASSWORD
)
$ErrorActionPreference = 'Stop'
$raiz = Split-Path $PSScriptRoot -Parent
$Plan = $Plan -replace '\.jmx$', ''
$jmx = Join-Path $PSScriptRoot "$Plan.jmx"
if (-not (Test-Path $jmx)) { throw "No existe $jmx" }

# Contraseña de los usuarios de demo: parámetro, variable de entorno, .env o el valor por defecto de la semilla.
if (-not $Password) {
    $fuentes = @{ '.env' = '^DEV_SEED_PASSWORD=(.+)$'; 'compose.override.yml' = 'DEV_SEED_PASSWORD:-([^}]+)\}' }
    foreach ($f in '.env', 'compose.override.yml') {
        $m = Select-String -Path (Join-Path $raiz $f) -Pattern $fuentes[$f] -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($m) { $Password = $m.Matches[0].Groups[1].Value.Trim(); break }
    }
}
if (-not $Password) { throw 'Falta la contraseña de los usuarios de demo (-Password)' }

# El gateway admite 60 escrituras por minuto y usuario: si el plan anterior que escribe acabó en este mismo minuto, espera.
if ($Plan -in '02-funcional', '03-carga') {
    $previo = Get-ChildItem (Join-Path $PSScriptRoot 'resultados') -Filter '*.jtl' -Recurse -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime | Select-Object -Last 1
    $ahora = Get-Date
    if ($previo -and $previo.LastWriteTime -ge $ahora.AddSeconds(-$ahora.Second - 1)) { Start-Sleep (61 - $ahora.Second) }
}

$salida = Join-Path $PSScriptRoot "resultados/$Plan-$(Get-Date -Format 'yyyyMMdd-HHmmss')"
New-Item -ItemType Directory -Path $salida | Out-Null

# Picos y estrés usan un gateway aparte sin límite de solicitudes; el tuyo no se toca.
$temporal = $Plan -in '04-picos', '05-estres'
$nombre = 'sanigest-jmeter-gateway'
try {
    if ($temporal) {
        Push-Location $raiz
        try {
            docker compose run -d --no-deps --name $nombre -e GATEWAY_RATE_LIMIT_ENABLED=false -p 127.0.0.1:18082:8082 gateway-service | Out-Null
            if ($LASTEXITCODE) { throw 'No se pudo iniciar el gateway temporal' }
        } finally { Pop-Location }
        $listo = $false
        for ($n = 0; $n -lt 90 -and -not $listo; $n++) {
            try { $listo = (Invoke-WebRequest 'http://127.0.0.1:18082/actuator/health' -TimeoutSec 2).StatusCode -eq 200 } catch { Start-Sleep 1 }
        }
        if (-not $listo) { throw 'El gateway temporal no respondió' }
    }
    $extra = @($Propiedades | ForEach-Object { "-J$_" })
    & jmeter -n -t $jmx -l "$salida/resultados.jtl" -j "$salida/jmeter.log" -e -o "$salida/reporte" "-Jpassword=$Password" @extra
} finally {
    if ($temporal) { docker rm -f $nombre 2>$null | Out-Null }
}
Write-Host "Reporte: $salida\reporte\index.html"
