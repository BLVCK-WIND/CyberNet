param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/../scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$admin = Connect-E2E ADMIN
$staff = Connect-E2E STAFF
$customer = New-E2ECustomer $staff
$standard = New-E2EComputer $admin 'STANDARD' 10000
$vip = New-E2EComputer $admin 'VIP' 20000
$session = Start-E2ESession $staff $customer $standard
try {
    $path = "/api/sessions/$($session.id)/transfer"
    $transferred = Invoke-E2ERequest PATCH $path -Headers $staff -Body @{ toComputerId = $vip.id }
    Assert-E2E ($transferred.id -eq $session.id -and $transferred.computerId -eq $vip.id -and $transferred.pricePerHour -eq 20000) 'The transfer did not snapshot the destination tariff.'
    Assert-E2E ($transferred.remainingMinutesUntilExpiry -ge 58 -and $transferred.remainingMinutesUntilExpiry -le 60) 'The VIP gaming time did not reflect the conversion.'
    $old = Invoke-E2ERequest GET "/api/computers/$($standard.id)" -Headers $staff
    $new = Invoke-E2ERequest GET "/api/computers/$($vip.id)" -Headers $staff
    Assert-E2E ($old.status -eq 'AVAILABLE' -and $new.status -eq 'IN_USE') 'Transfer did not swap machine occupancy.'
    $return = Invoke-E2ERequest PATCH $path -Headers $staff -Body @{
        toComputerId = $standard.id; markOldAsMaintenance = $true; reason = 'E2E test'
    }
    Assert-E2E ($return.computerId -eq $standard.id -and $return.pricePerHour -eq 10000) 'The return transfer did not restore the standard tariff.'
    $vipStatus = Invoke-E2ERequest GET "/api/computers/$($vip.id)" -Headers $staff
    Assert-E2E ($vipStatus.status -eq 'MAINTENANCE') 'The previous machine did not enter maintenance.'
} finally {
    Stop-E2ESession $staff $session
}
Write-Host 'PASS: dynamic tariff on two transfers and machine state updates.'
