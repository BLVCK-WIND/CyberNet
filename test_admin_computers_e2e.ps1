param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$headers = Connect-E2E ADMIN
$computer = New-E2EComputer $headers 'STANDARD' 22000 'MAINTENANCE'
Assert-E2E ($computer.status -eq 'MAINTENANCE') 'Created computer did not enter maintenance.'
$otherIp = '198.19.{0}.{1}' -f (Get-Random -Minimum 0 -Maximum 255), (Get-Random -Minimum 1 -Maximum 255)
$duplicateCode = @{ code = $computer.code; ipAddress = $otherIp; zone = 'STANDARD'; pricePerHour = 10000 }
$duplicateIp = @{
    code = "E2E-$([guid]::NewGuid().ToString('N').Substring(0, 12))"
    ipAddress = $computer.ipAddress; zone = 'STANDARD'; pricePerHour = 10000
}
Invoke-E2ERequest POST '/api/computers' -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $headers -Body $duplicateCode
Invoke-E2ERequest POST '/api/computers' -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $headers -Body $duplicateIp
$updated = Invoke-E2ERequest PUT "/api/computers/$($computer.id)" -Headers $headers -Body @{
    code = $computer.code; ipAddress = $computer.ipAddress; zone = 'VIP'; pricePerHour = 28000; status = 'AVAILABLE'
}
Assert-E2E ($updated.status -eq 'AVAILABLE' -and $updated.zone -eq 'VIP' -and $updated.pricePerHour -eq 28000) 'Computer update did not persist.'
$fetched = Invoke-E2ERequest GET "/api/computers/$($computer.id)" -Headers $headers
Assert-E2E ($fetched.code -ceq $computer.code -and $fetched.status -eq 'AVAILABLE') 'Computer lookup did not return the updated row.'

# Only an ADMIN creates computers and sets prices. STAFF may only move a computer in and out of maintenance.
$staff = Connect-E2E STAFF
$staffEdit = @{ code = $computer.code; ipAddress = $computer.ipAddress; zone = 'VIP'; pricePerHour = 1; status = 'AVAILABLE' }
Invoke-E2ERequest PUT "/api/computers/$($computer.id)" -Status 403 -ErrorCode FORBIDDEN -Headers $staff -Body $staffEdit
$staffNew = @{ code = "E2E-$([guid]::NewGuid().ToString('N').Substring(0, 12))"; ipAddress = $otherIp; zone = 'STANDARD'; pricePerHour = 1 }
Invoke-E2ERequest POST '/api/computers' -Status 403 -ErrorCode FORBIDDEN -Headers $staff -Body $staffNew
foreach ($status in 'MAINTENANCE', 'AVAILABLE') {
    $moved = Invoke-E2ERequest PATCH "/api/computers/$($computer.id)/status" -Headers $staff -Body @{ status = $status }
    Assert-E2E ($moved.status -ceq $status -and $moved.pricePerHour -eq 28000) "STAFF could not set $status, or the price changed."
}
Invoke-E2ERequest PATCH "/api/computers/$($computer.id)/status" -Status 400 -ErrorCode VALIDATION_ERROR -Headers $staff -Body @{ status = 'IN_USE' }
$audits = Invoke-E2ERequest GET '/api/audit-logs?action=UPDATE_COMPUTER_PRICE&size=100' -Headers $headers
$audit = $audits.content | Where-Object { $_.entityId -eq $computer.id }
Assert-E2E (@($audit).Count -eq 1 -and $audit.details -match '22000.*28000') 'The price change was not audited exactly once with both prices.'
Invoke-E2ERequest DELETE "/api/computers/$($computer.id)" -Status 204 -Headers $headers
Invoke-E2ERequest GET "/api/computers/$($computer.id)" -Status 404 -ErrorCode NOT_FOUND -Headers $headers
Write-Host 'PASS: computer CRUD, duplicate code and duplicate IP.'
