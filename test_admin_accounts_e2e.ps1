param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$headers = Connect-E2E ADMIN
$admin = Invoke-E2ERequest GET '/api/accounts/me' -Headers $headers
$accounts = Invoke-E2ERequest GET '/api/accounts?size=100' -Headers $headers
Assert-E2E ($accounts.totalElements -gt 0) 'Account directory is empty.'
$phone = New-E2EPhone
$body = @{ phone = $phone; name = '   E2E Staff   '; password = 'E2E-staff-password'; role = 'STAFF' }
$first = Invoke-E2ERequest POST '/api/accounts' -Status 201 -Headers $headers -Body $body
Assert-E2E ($first.name -ceq 'E2E Staff' -and $first.role -ceq 'STAFF') 'Staff was not created and trimmed correctly.'
Invoke-E2ERequest POST '/api/accounts' -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $headers -Body $body
$changed = Invoke-E2ERequest PUT "/api/accounts/$($first.id)" -Headers $headers -Body @{
    name = 'E2E Staff Updated'; role = 'STAFF'; password = 'E2E-updated-password'
}
Assert-E2E ($changed.name -ceq 'E2E Staff Updated') 'Staff update did not persist.'
Invoke-E2ERequest DELETE "/api/accounts/$($admin.id)" -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $headers

$customer = New-E2ECustomer $headers
$computer = New-E2EComputer $headers
$session = Start-E2ESession $headers $customer $computer
try {
    Invoke-E2ERequest DELETE "/api/accounts/$($customer.id)" -Status 400 -ErrorCode ACTIVE_SESSION_EXISTS -Headers $headers
    Invoke-E2ERequest PUT "/api/accounts/$($customer.id)" -Status 400 -ErrorCode ACTIVE_SESSION_EXISTS -Headers $headers -Body @{
        name = $customer.name; role = 'STAFF'
    }
} finally {
    Stop-E2ESession $headers $session
}
Invoke-E2ERequest DELETE "/api/accounts/$($customer.id)" -Status 400 -ErrorCode SESSION_NOT_ACTIVE -Headers $headers
Invoke-E2ERequest DELETE "/api/accounts/$($first.id)" -Status 204 -Headers $headers
Invoke-E2ERequest GET "/api/accounts/$($first.id)" -Status 404 -ErrorCode NOT_FOUND -Headers $headers
Write-Host 'PASS: account CRUD, duplicate phone and active/history protection.'
