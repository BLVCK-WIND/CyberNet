param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$admin = Connect-E2E ADMIN
$staff = Connect-E2E STAFF
$path = '/api/reports/revenue/summary'
Invoke-E2ERequest GET $path -Status 403 -ErrorCode FORBIDDEN -Headers $staff
Invoke-E2ERequest GET $path -Status 401 -ErrorCode UNAUTHORIZED

$summary = Invoke-E2ERequest GET $path -Headers $admin
foreach ($key in @('totalRevenue', 'totalOrderRevenue', 'totalTimePurchaseRevenue', 'cashRevenue',
        'qrRevenue', 'totalFoodAndDrinkRevenue', 'totalPlaytimeRevenue')) {
    Assert-E2E ($null -ne $summary.$key) "Revenue summary omitted $key."
}
Assert-E2E ($summary.totalRevenue -eq ($summary.totalOrderRevenue + $summary.totalTimePurchaseRevenue)) 'Revenue by source does not reconcile.'
Assert-E2E ($summary.totalRevenue -eq ($summary.cashRevenue + $summary.qrRevenue)) 'Revenue by payment does not reconcile.'
Assert-E2E ($summary.totalRevenue -eq ($summary.totalFoodAndDrinkRevenue + $summary.totalPlaytimeRevenue)) 'Revenue by category does not reconcile.'
$day = [DateTime]::UtcNow.AddHours(7).Date
$from = $day.AddDays(-6).ToString('yyyy-MM-dd')
$to = $day.ToString('yyyy-MM-dd')
$daily = @(Invoke-E2ERequest GET "/api/reports/revenue/daily?fromDate=$from&toDate=$to" -Headers $admin)
Assert-E2E ($daily.Count -eq 7) 'Daily report must return seven rows, including zero-revenue days.'
for ($i = 0; $i -lt 7; $i++) {
    $expected = $day.AddDays($i - 6).ToString('yyyy-MM-dd')
    $actual = ([datetime]$daily[$i].date).ToString('yyyy-MM-dd')
    Assert-E2E ($actual -eq $expected) 'Daily report skipped or reordered a date.'
}
foreach ($report in @('items/top-selling', 'customers/top-spenders')) {
    $rows = @(Invoke-E2ERequest GET "/api/reports/${report}?limit=5" -Headers $admin)
    Assert-E2E ($rows.Count -le 5) "Report $report exceeded its requested limit."
}
$usage = @(Invoke-E2ERequest GET '/api/reports/computers/usage' -Headers $admin)
Assert-E2E ($usage.Count -gt 0 -and @($usage | Where-Object { $null -eq $_.computerId -or $_.totalMinutesUsed -lt 0 }).Count -eq 0) 'Computer usage report returned invalid rows.'
Write-Host 'PASS: report authorization, revenue reconciliation and report contracts.'
