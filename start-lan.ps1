$ErrorActionPreference = "Stop"
$env:PYTHONUTF8 = "1"

Set-Location -LiteralPath $PSScriptRoot

if (-not (Get-Command uv -ErrorAction SilentlyContinue)) {
    throw "uv is not installed. Install it from https://docs.astral.sh/uv/getting-started/installation/"
}

# Print LAN IPv4 addresses so the tablet app can connect easily
$lanIps = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object {
        $_.IPAddress -notlike "127.*" -and
        $_.IPAddress -notlike "169.254.*" -and
        $_.PrefixOrigin -ne "WellKnown"
    } |
    Select-Object -ExpandProperty IPAddress -Unique

Write-Host "Starting Study Agent (LAN mode) on port 8000..."
Write-Host "Local:  http://localhost:8000"
foreach ($ip in $lanIps) {
    Write-Host "Tablet: http://${ip}:8000"
}
Write-Host "Tip: If your tablet cannot connect, allow TCP port 8000 in Windows Firewall."
Write-Host "Press Ctrl+C to stop."

& uv run uvicorn api.server:app --host 0.0.0.0 --port 8000
exit $LASTEXITCODE
