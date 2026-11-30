param(
    [string]$BaseUrl,
    [ValidateSet('ALL', 'FNB', 'TRANSFER', 'FLOORMAP', 'AUTH', 'VIP')]
    [string]$Target = 'ALL'
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/../scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl
$tests = [ordered]@{
    FNB = 'verify_order_fnb_flow.ps1'
    TRANSFER = 'verify_transfer_session_tariff.ps1'
    FLOORMAP = 'verify_floormap_client_data_contract.ps1'
    AUTH = 'verify_customer_session_auth_lifecycle.ps1'
    VIP = 'verify_vip_auto_extend.ps1'
}
$runner = (Get-Process -Id $PID).Path
$failed = $false
foreach ($name in $tests.Keys) {
    if ($Target -ne 'ALL' -and $Target -ne $name) { continue }
    & $runner -NoProfile -NonInteractive -File (Join-Path $PSScriptRoot $tests[$name]) -BaseUrl $BaseUrl
    if ($LASTEXITCODE -ne 0) {
        $failed = $true
        Write-Host "FAIL: $name" -ForegroundColor Red
    }
}
if ($failed) { exit 1 }
exit 0
