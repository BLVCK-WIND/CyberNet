$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/e2e-common.ps1"
Set-E2ETarget 'http://127.0.0.1:18080'

function Invoke-WebRequest {
    $script:response
}

$script:response = @{ StatusCode = 403; Content = '{"errorCode":"FORBIDDEN"}' }
Invoke-E2ERequest GET '/api/reports/revenue/summary' -Status 403 -ErrorCode FORBIDDEN

foreach ($script:response in @(
    @{ StatusCode = 200; Content = '{}' },
    @{ StatusCode = 500; Content = '{"errorCode":"INTERNAL_ERROR"}' },
    @{ StatusCode = 403; Content = '{"errorCode":"NOT_FOUND"}' }
)) {
    $message = $null
    try {
        Invoke-E2ERequest GET '/api/reports/revenue/summary' -Status 403 -ErrorCode FORBIDDEN
    } catch {
        $message = $_.Exception.Message
    }
    Assert-E2E ($message -match '^GET /api/reports/revenue/summary: expected ') 'Invalid response did not fail as expected.'
}
Write-Host 'PASS: E2E assertions reject unexpected success, wrong status and wrong error code.'
