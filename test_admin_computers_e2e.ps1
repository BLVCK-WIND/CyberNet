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
Invoke-E2ERequest DELETE "/api/computers/$($computer.id)" -Status 204 -Headers $headers
Invoke-E2ERequest GET "/api/computers/$($computer.id)" -Status 404 -ErrorCode NOT_FOUND -Headers $headers
Write-Host 'PASS: computer CRUD, duplicate code and duplicate IP.'
