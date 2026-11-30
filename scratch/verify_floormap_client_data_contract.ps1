param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/../scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$admin = Connect-E2E ADMIN
$staff = Connect-E2E STAFF
$customer = New-E2ECustomer $staff
$available = New-E2EComputer $admin
$inUse = New-E2EComputer $admin
$maintenance = New-E2EComputer $admin 'STANDARD' 10000 'MAINTENANCE'
$session = Start-E2ESession $staff $customer $inUse
try {
    $computers = @{}
    foreach ($computer in (Get-E2EPageRows '/api/computers' $staff)) { $computers[$computer.id] = $computer }
    $sessions = @{}
    foreach ($active in (Get-E2EPageRows '/api/sessions?status=ACTIVE' $staff)) { $sessions[$active.computerId] = $active }
    Assert-E2E ($computers[$available.id].status -eq 'AVAILABLE' -and -not $sessions.ContainsKey($available.id)) 'Idle fixture was not returned as available without a session.'
    Assert-E2E ($computers[$maintenance.id].status -eq 'MAINTENANCE' -and -not $sessions.ContainsKey($maintenance.id)) 'Maintenance fixture had an unexpected active session.'
    Assert-E2E ($computers[$inUse.id].status -eq 'IN_USE' -and $sessions[$inUse.id].id -eq $session.id) 'Occupied fixture was not matched to its active session.'
    $matched = $sessions[$inUse.id]
    Assert-E2E ($matched.accountName -and ([datetime]$matched.expiresAt -gt [datetime]$matched.serverTime)) 'Active session omitted account or usable countdown data.'
} finally {
    Stop-E2ESession $staff $session
}
Write-Host 'PASS: floor map pagination and machine/session data contract.'
