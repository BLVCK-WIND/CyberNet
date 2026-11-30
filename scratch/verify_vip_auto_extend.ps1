param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/../scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$admin = Connect-E2E ADMIN
$staff = Connect-E2E STAFF
$customer = New-E2ECustomer $staff
$computer = New-E2EComputer $admin 'VIP' 20000
$session = Start-E2ESession $staff $customer $computer
try {
    $before = Invoke-E2ERequest GET "/api/sessions/active/computer/$($computer.code)" -Headers $staff
    $body = @{ accountId = $customer.id; minutes = 60; amount = 10000; paymentMethod = 'CASH' }
    $idempotent = $staff.Clone()
    $idempotent['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $first = Invoke-E2ERequest POST '/api/time-purchases' -Status 201 -Headers $idempotent -Body $body
    $paid = Invoke-E2ERequest PATCH "/api/time-purchases/$($first.id)/confirm" -Headers $idempotent
    $retry = Invoke-E2ERequest POST '/api/time-purchases' -Status 201 -Headers $idempotent -Body $body
    Assert-E2E ($paid.status -eq 'CONFIRMED' -and $retry.id -eq $first.id -and $retry.status -eq 'CONFIRMED') 'Retry did not return the already-paid purchase.'
    Assert-E2E ($paid.appliedMachineMinutes -eq 30 -and $retry.appliedMachineMinutes -eq 30) 'Paid receipt did not report the actual extension.'
    $updated = Invoke-E2ERequest GET "/api/sessions/active/computer/$($computer.code)" -Headers $staff
    Assert-E2E (([datetime]$updated.expiresAt - [datetime]$before.expiresAt).TotalMinutes -eq 30) 'VIP tariff did not extend the session by exactly 30 minutes.'
} finally {
    Stop-E2ESession $staff $session
}
Write-Host 'PASS: VIP top-up with persisted idempotency and correct tariff.'
