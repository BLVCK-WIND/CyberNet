# Requires PowerShell 7 and Docker. Uses fresh containers for all writes and outage tests.
[CmdletBinding()]
param(
    [ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9._:/-]+$')]
    [string]$Image = 'internet-cafe-management-app',
    [switch]$IncludeExistingHttp,
    [switch]$IncludeMaven
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/e2e-common.ps1"
$root = Split-Path -Parent $PSScriptRoot
$run = 'cybernet-audit-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$database = $null
$application = $null
$network = $null
$results = [Collections.Generic.List[bool]]::new()
$testPassword = [guid]::NewGuid().ToString('N')
$bootstrapPassword = [guid]::NewGuid().ToString('N')
$jwtSecret = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$priorEnv = @{}

function Set-TestEnv([string]$Name, [string]$Value) {
    if (-not $priorEnv.ContainsKey($Name)) { $priorEnv[$Name] = [Environment]::GetEnvironmentVariable($Name) }
    [Environment]::SetEnvironmentVariable($Name, $Value)
}

function Invoke-TestDocker {
    $output = & docker @args
    if ($LASTEXITCODE -ne 0) { throw "Docker command failed: $($args[0])." }
    $output
}

function Wait-TestReady([string]$Label, [scriptblock]$Check) {
    $deadline = [DateTime]::UtcNow.AddSeconds(100)
    do {
        if (& $Check) { return }
        Start-Sleep -Milliseconds 650
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "$Label did not become ready in 100 seconds."
}

function Get-LoopbackPort([string]$ContainerId, [int]$Port) {
    $binding = Invoke-TestDocker port $ContainerId "$Port/tcp"
    if ($binding -notmatch '^127\.0\.0\.1:([1-9][0-9]+)$') { throw "Unexpected published port: $binding" }
    [int]$Matches[1]
}

function Test-DbReady {
    & docker exec $database sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=tcp -h127.0.0.1 -uroot -N -e "SELECT 1" cybernet_e2e' *> $null
    $LASTEXITCODE -eq 0
}

function Test-AppReady {
    $state = Invoke-TestDocker inspect --format '{{.State.Status}}' $application
    if ($state -in @('exited', 'dead')) {
        & docker logs --tail 30 $application
        throw "The disposable API stopped while starting (container state: $state)."
    }
    try {
        (Invoke-RestMethod "$baseUrl/actuator/health" -TimeoutSec 3).status -eq 'UP'
    } catch { $false }
}

function Invoke-AuditCase([string]$Name, [scriptblock]$Check) {
    try {
        & $Check
        $results.Add($true)
        Write-Host "PASS: $Name"
    } catch {
        $results.Add($false)
        Write-Host "FAIL: $Name - $($_.Exception.Message)"
    }
}

function Measure-AuditError([string]$Method, [string]$Path, [hashtable]$Headers = @{}) {
    $response = Invoke-WebRequest -Uri "$baseUrl$Path" -Method $Method -Headers $Headers -SkipHttpErrorCheck -TimeoutSec 10
    $content = $response.Content
    if ($content -is [byte[]]) { $content = [Text.Encoding]::UTF8.GetString($content) }
    $problem = $null
    try { $problem = $content | ConvertFrom-Json -ErrorAction Stop } catch {}
    Write-Host "Observed $Method $Path HTTP $([int]$response.StatusCode); status=$($problem.status); errorCode=$($problem.errorCode)"
    [pscustomobject]@{ Status = [int]$response.StatusCode; Body = $problem }
}

function New-AuditPurchase([long]$AccountId, [hashtable]$Headers) {
    Invoke-E2ERequest POST '/api/time-purchases' -Status 201 -Headers $Headers -Body @{
        accountId = $AccountId; minutes = 60; amount = 10000; paymentMethod = 'CASH'
    }
}

function Test-OwnedContainer([string]$ContainerId) {
    $ContainerId -and (& docker inspect --format '{{index .Config.Labels "cybernet.audit"}}' $ContainerId 2>$null) -ceq $run
}

try {
    $network = Invoke-TestDocker network create --label "cybernet.audit=$run" $run
    $dbArgs = @('run','-d','--name',"$run-db",'--network',$network,'--network-alias','audit-db',
        '--label',"cybernet.audit=$run",'--publish','127.0.0.1::3306',
        '--env','MYSQL_DATABASE=cybernet_e2e','--env',"MYSQL_ROOT_PASSWORD=$testPassword",'--env','MYSQL_ROOT_HOST=%','mysql:8.0')
    $database = Invoke-TestDocker @dbArgs
    Wait-TestReady 'Disposable MySQL' { Test-DbReady }
    $dbPort = Get-LoopbackPort $database 3306

    $appArgs = @('run','-d','--name',"$run-app",'--network',$network,'--label',"cybernet.audit=$run",
        '--publish','127.0.0.1::8080','--mount','type=volume,target=/app/uploads',
        '--env','SPRING_PROFILES_ACTIVE=prod','--env','DB_USERNAME=root','--env',"DB_PASSWORD=$testPassword",
        '--env','DB_URL=jdbc:mysql://audit-db:3306/cybernet_e2e?allowPublicKeyRetrieval=true&sslMode=DISABLED&serverTimezone=Asia/Ho_Chi_Minh',
        '--env',"JWT_SECRET=$jwtSecret",'--env','BOOTSTRAP_ADMIN_PHONE=0000000003','--env',"BOOTSTRAP_ADMIN_PASSWORD=$bootstrapPassword",
        '--env','SPRING_FLYWAY_BASELINE_ON_MIGRATE=false','--env','SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT=1800',
        '--env','SPRING_DATASOURCE_HIKARI_VALIDATIONTIMEOUT=1000','--env','RATE_LIMITING_ENABLED=false',
        '--env','MACHINE_LOGIN_ENABLED=true',
        '--env','VIETQR_BANK_ID=TESTBANK','--env','VIETQR_ACCOUNT_NO=STAGING001','--env','UPLOAD_DIRECTORY=/app/uploads',$Image)
    $application = Invoke-TestDocker @appArgs
    $baseUrl = "http://127.0.0.1:$(Get-LoopbackPort $application 8080)"
    Wait-TestReady 'Disposable production API' { Test-AppReady }
    Set-E2ETarget $baseUrl
    Write-Host "Ready: disposable production API on $baseUrl, MySQL on loopback port $dbPort."

    Get-Content -Raw "$PSScriptRoot/e2e-fixtures.sql" | & docker exec -i $database sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot cybernet_e2e'
    if ($LASTEXITCODE -ne 0) { throw 'Could not create synthetic HTTP fixtures.' }
    Set-TestEnv CYBERNET_E2E_ADMIN_PHONE 0000000001
    Set-TestEnv CYBERNET_E2E_ADMIN_PASSWORD ci-e2e-admin-password
    Set-TestEnv CYBERNET_E2E_STAFF_PHONE 0000000002
    Set-TestEnv CYBERNET_E2E_STAFF_PASSWORD ci-e2e-staff-password
    Set-TestEnv VIETQR_BANK_ID TESTBANK
    Set-TestEnv VIETQR_ACCOUNT_NO STAGING001

    $staff = Connect-E2E STAFF
    $customer = New-E2ECustomer $staff
    $replay = $staff.Clone()
    $replay['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $paid = New-AuditPurchase $customer.id $replay
    $paid = Invoke-E2ERequest PATCH "/api/time-purchases/$($paid.id)/confirm" -Headers $staff
    Assert-E2E ($paid.status -eq 'CONFIRMED') 'Synthetic purchase never reached CONFIRMED.'
    $pending = New-AuditPurchase $customer.id $staff
    $balanceBefore = (Invoke-E2ERequest GET "/api/accounts/$($customer.id)" -Headers $staff).remainingMinutes
    Assert-E2E ($balanceBefore -eq 180) 'Expected 120 initial minutes plus 60 purchased minutes.'

    try {
        Invoke-TestDocker stop --time 5 $database | Out-Null
        Invoke-AuditCase 'DB offline is reflected in health' {
            $health = Measure-AuditError GET '/actuator/health'
            Assert-E2E ($health.Status -eq 503 -and $health.Body.status -eq 'DOWN') 'Expected 503 with DOWN.'
        }
        Invoke-AuditCase 'Public API emits structured failure during DB outage' {
            $failure = Measure-AuditError GET '/api/items?size=1'
            Assert-E2E ($failure.Status -ge 500 -and $failure.Body.errorCode -eq 'INTERNAL_ERROR') 'Public request did not return a structured server error.'
        }
        Invoke-AuditCase 'Protected POS emits structured server error during DB outage' {
            $failure = Measure-AuditError PATCH "/api/time-purchases/$($pending.id)/confirm" $staff
            Assert-E2E ($failure.Status -ge 500 -and $failure.Body.errorCode -eq 'INTERNAL_ERROR') 'POS should receive a structured server error while the database is down.'
        }
    } finally {
        Invoke-TestDocker start $database | Out-Null
        Wait-TestReady 'Restarted MySQL' { Test-DbReady }
        $dbPort = Get-LoopbackPort $database 3306
        Wait-TestReady 'API recovery after database restart' { Test-AppReady }
    }
    Invoke-AuditCase 'Failed confirmation leaves balance and purchase intact' {
        $existing = Invoke-E2ERequest GET "/api/time-purchases/$($pending.id)" -Headers $staff
        $account = Invoke-E2ERequest GET "/api/accounts/$($customer.id)" -Headers $staff
        Assert-E2E ($existing.status -eq 'PENDING_PAYMENT' -and $account.remainingMinutes -eq $balanceBefore) 'Failed confirmation changed persisted state.'
    }
    Invoke-AuditCase 'Retry after recovery credits the pending purchase exactly once' {
        $confirmed = Invoke-E2ERequest PATCH "/api/time-purchases/$($pending.id)/confirm" -Headers $staff
        $account = Invoke-E2ERequest GET "/api/accounts/$($customer.id)" -Headers $staff
        Assert-E2E ($confirmed.status -eq 'CONFIRMED' -and $account.remainingMinutes -eq ($balanceBefore + 60)) 'Purchase or balance disagrees with one successful credit.'
    }
    Invoke-AuditCase 'Committed payment replay survives backend restart' {
        Invoke-TestDocker restart --time 5 $application | Out-Null
        $script:baseUrl = "http://127.0.0.1:$(Get-LoopbackPort $application 8080)"
        Set-E2ETarget $baseUrl
        Wait-TestReady 'Restarted backend' { Test-AppReady }
        $retry = New-AuditPurchase $customer.id $replay
        $account = Invoke-E2ERequest GET "/api/accounts/$($customer.id)" -Headers $staff
        $ledger = Invoke-E2ERequest GET "/api/time-purchases/account/$($customer.id)?size=20" -Headers $staff
        Assert-E2E ($retry.id -eq $paid.id -and $retry.status -eq 'CONFIRMED') 'Replay returned a different or unpaid purchase.'
        Assert-E2E ($account.remainingMinutes -eq ($balanceBefore + 60) -and $ledger.totalElements -eq 3) 'Replay changed the balance or produced an extra ledger entry.'
    }
    Invoke-AuditCase 'Repeating the same customer checkout does not create a duplicate order' {
        $admin = Connect-E2E ADMIN
        $table = New-E2EComputer $admin
        $mobile = Invoke-E2ERequest POST '/api/auth/customer-session-login' -Body @{
            phone = $customer.phone; computerCode = $table.code
        }
        $headers = Get-E2EAuthorization $mobile
        $headers['Idempotency-Key'] = [guid]::NewGuid().ToString()
        $menu = Invoke-E2ERequest GET '/api/items?size=20'
        $food = $menu.content | Where-Object { $_.available -and $_.type -eq 'FOOD' } | Select-Object -First 1
        Assert-E2E ($null -ne $food) 'The disposable menu has no available meal.'
        $body = @{ computerCode = $table.code; paymentMethod = 'CASH'; items = @(@{ itemId = $food.id; quantity = 1 }) }
        $original = Invoke-E2ERequest POST '/api/orders' -Status 201 -Headers $headers -Body $body
        $retry = Invoke-E2ERequest POST '/api/orders' -Status 201 -Headers $headers -Body $body
        $history = Invoke-E2ERequest GET '/api/orders/my-orders?size=20' -Headers $headers
        Assert-E2E ($retry.id -eq $original.id -and $history.totalElements -eq 1) "Same checkout created order $($original.id) and $($retry.id); history has $($history.totalElements) rows."
    }

    if ($IncludeExistingHttp) {
        foreach ($module in @('accounts','computers','items','reports')) {
            Invoke-AuditCase "Existing HTTP admin/$module" {
                $scenario = Join-Path $root ('test_admin_{0}_e2e.ps1' -f $module)
                & pwsh -NoProfile -File $scenario -BaseUrl $baseUrl
                if ($LASTEXITCODE -ne 0) { throw "Admin E2E $module failed." }
            }
        }
        Invoke-AuditCase 'Existing five HTTP customer/POS scenarios' {
            & pwsh -NoProfile -File "$root/scratch/run_all_client_api_tests.ps1" -BaseUrl $baseUrl
            if ($LASTEXITCODE -ne 0) { throw 'Customer/POS HTTP suite failed.' }
        }
    }
    if ($IncludeMaven) {
        Set-TestEnv CYBERNET_TEST_DB_URL "jdbc:mysql://127.0.0.1:$dbPort/cybernet_e2e?allowPublicKeyRetrieval=true&sslMode=DISABLED"
        Set-TestEnv CYBERNET_TEST_DB_USER root
        Set-TestEnv CYBERNET_TEST_DB_PASSWORD $testPassword
        Set-TestEnv CYBERNET_TEST_MYSQL_CONTAINER $database
        Invoke-AuditCase 'Maven suite against disposable MySQL' {
            Push-Location $root
            try {
                if ($IsWindows) { & .\mvnw.cmd -B test } else { & bash ./mvnw -B test }
                if ($LASTEXITCODE -ne 0) { throw 'Maven reported failures. See the Surefire results.' }
            } finally { Pop-Location }
        }
    }
} finally {
    foreach ($containerId in @($application, $database)) {
        if (Test-OwnedContainer $containerId) {
            & docker rm -f -v $containerId | Out-Null
            if ($LASTEXITCODE -ne 0) { Write-Warning "Could not remove test container $containerId." }
        }
    }
    if ($network -and (& docker network inspect --format '{{index .Labels "cybernet.audit"}}' $network 2>$null) -ceq $run) {
        & docker network rm $network | Out-Null
        if ($LASTEXITCODE -ne 0) { Write-Warning "Could not remove test network $network." }
    }
    foreach ($name in $priorEnv.Keys) {
        [Environment]::SetEnvironmentVariable($name, $priorEnv[$name])
    }
}

$passed = @($results | Where-Object { $_ }).Count
Write-Host "SUMMARY: $passed/$($results.Count) checkpoints passed."
if ($passed -ne $results.Count) { exit 1 }
