param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/../scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$operator = Connect-E2E ADMIN
$staff = Connect-E2E STAFF
$customer = New-E2ECustomer $staff
$computer = New-E2EComputer $operator
$check = Invoke-E2ERequest GET "/api/sessions/check/$($computer.code)"
Assert-E2E ($check.status -eq 'AVAILABLE' -and -not $check.hasActiveSession) 'New workstation should be idle.'
$session = Invoke-E2ERequest POST '/api/sessions/login' -Status 201 -Body @{
    computerCode = $computer.code; phone = $customer.phone; password = 'E2e-customer-password'
}
try {
    $mobile = Invoke-E2ERequest POST '/api/auth/customer-session-login' -Body @{
        computerCode = $computer.code; phone = $customer.phone
    }
    $mobileHeaders = Get-E2EAuthorization $mobile
    $active = Invoke-E2ERequest GET "/api/sessions/active/computer/$($computer.code)" -Headers $mobileHeaders
    Assert-E2E ($active.id -eq $session.id -and $active.status -eq 'ACTIVE') 'Active session was not restored after mobile sign-in.'
    $rotated = Invoke-E2ERequest POST '/api/auth/refresh' -Body @{ refreshToken = $mobile.refreshToken }
    Assert-E2E ($rotated.refreshToken -and $rotated.refreshToken -cne $mobile.refreshToken) 'Refresh did not rotate the token.'
    Invoke-E2ERequest POST '/api/auth/refresh' -Status 400 -ErrorCode REFRESH_TOKEN_INVALID -Body @{ refreshToken = $mobile.refreshToken }
    Invoke-E2ERequest POST '/api/auth/logout' -Status 204 -Body @{ refreshToken = $rotated.refreshToken }
    Invoke-E2ERequest POST '/api/auth/refresh' -Status 400 -ErrorCode REFRESH_TOKEN_INVALID -Body @{ refreshToken = $rotated.refreshToken }
    $mobile = Invoke-E2ERequest POST '/api/auth/customer-session-login' -Body @{
        computerCode = $computer.code; phone = $customer.phone
    }
} finally {
    Stop-E2ESession $staff $session
}
$check = Invoke-E2ERequest GET "/api/sessions/check/$($computer.code)"
Assert-E2E ($check.status -eq 'AVAILABLE' -and -not $check.hasActiveSession) 'Ending the session did not release the computer.'
Invoke-E2ERequest POST '/api/auth/refresh' -Status 400 -ErrorCode REFRESH_TOKEN_INVALID -Body @{ refreshToken = $mobile.refreshToken }
Write-Host 'PASS: customer login, reload recovery, rotation, logout and session-end revocation.'
