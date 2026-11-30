function Set-E2ETarget([string]$BaseUrl) {
    $uri = $null
    if (-not [uri]::TryCreate($BaseUrl, [UriKind]::Absolute, [ref]$uri) -or
        $uri.Scheme -notin @('http', 'https') -or $uri.UserInfo -or $uri.Query -or $uri.Fragment) {
        throw 'Pass -BaseUrl for the disposable E2E backend, for example http://127.0.0.1:18080.'
    }
    $script:E2EBaseUrl = $uri.AbsoluteUri.TrimEnd('/')
}

function Assert-E2E([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Invoke-E2ERequest {
    param(
        [string]$Method,
        [string]$Path,
        [int]$Status = 200,
        [string]$ErrorCode,
        [hashtable]$Headers = @{},
        [hashtable]$Body
    )
    $request = @{
        Uri = "$script:E2EBaseUrl$Path"
        Method = $Method
        Headers = $Headers
        UseBasicParsing = $true
        TimeoutSec = 20
        ErrorAction = 'Stop'
    }
    if ($null -ne $Body) {
        $request.Body = $Body | ConvertTo-Json -Depth 10 -Compress
        $request.ContentType = 'application/json; charset=utf-8'
    }
    try {
        $response = Invoke-WebRequest @request
        $actualStatus = [int]$response.StatusCode
        $content = $response.Content
    } catch {
        $httpResponse = $_.Exception.Response
        if ($null -eq $httpResponse) { throw }
        $actualStatus = [int]$httpResponse.StatusCode
        $content = $_.ErrorDetails.Message
        if (-not $content -and $httpResponse -is [System.Net.HttpWebResponse]) {
            $stream = $httpResponse.GetResponseStream()
            if ($null -ne $stream) {
                $reader = [System.IO.StreamReader]::new($stream)
                try { $content = $reader.ReadToEnd() } finally { $reader.Dispose() }
            }
        }
    }
    Assert-E2E ($actualStatus -eq $Status) "$Method ${Path}: expected HTTP $Status, received $actualStatus."
    if ($ErrorCode) {
        $errorBody = $content | ConvertFrom-Json -ErrorAction Stop
        Assert-E2E ($errorBody.errorCode -ceq $ErrorCode) "$Method ${Path}: expected $ErrorCode, received $($errorBody.errorCode)."
        return
    }
    if ($Status -ne 204 -and $content) { $content | ConvertFrom-Json -ErrorAction Stop }
}

function Get-E2EAuthorization($Auth) {
    Assert-E2E (-not [string]::IsNullOrWhiteSpace($Auth.accessToken)) 'Login did not return an access token.'
    @{ Authorization = "Bearer $($Auth.accessToken)" }
}

function Connect-E2E([ValidateSet('ADMIN', 'STAFF')][string]$Role) {
    $phone = [Environment]::GetEnvironmentVariable("CYBERNET_E2E_$($Role)_PHONE")
    $password = [Environment]::GetEnvironmentVariable("CYBERNET_E2E_$($Role)_PASSWORD")
    if (-not $phone -or -not $password) {
        throw "Set CYBERNET_E2E_$($Role)_PHONE and CYBERNET_E2E_$($Role)_PASSWORD for the disposable fixture."
    }
    $auth = Invoke-E2ERequest POST '/api/auth/login' -Body @{ phone = $phone; password = $password }
    Assert-E2E ($auth.account.role -eq $Role) "Expected a $Role fixture login."
    Get-E2EAuthorization $auth
}

function New-E2EComputer($Headers, [string]$Zone = 'STANDARD', [int]$Price = 10000, [string]$Status = 'AVAILABLE') {
    $suffix = [guid]::NewGuid().ToString('N').Substring(0, 12)
    $ip = '198.18.{0}.{1}' -f (Get-Random -Minimum 0 -Maximum 255), (Get-Random -Minimum 1 -Maximum 255)
    Invoke-E2ERequest POST '/api/computers' -Status 201 -Headers $Headers -Body @{
        code = "E2E-$suffix"
        ipAddress = $ip
        zone = $Zone
        pricePerHour = $Price
        status = $Status
    }
}

function New-E2EPhone {
    "08$(Get-Random -Minimum 10000000 -Maximum 99999999)"
}

function New-E2ECustomer($Headers) {
    $phone = New-E2EPhone
    $registration = Invoke-E2ERequest POST '/api/accounts/register-with-deposit' -Status 201 -Headers $Headers -Body @{
        phone = $phone
        name = "E2E $phone"
        password = 'E2e-customer-password'
        initialDeposit = 20000
        paymentMethod = 'CASH'
    }
    Assert-E2E ($registration.account.remainingMinutes -eq 120) 'Initial deposit did not credit 120 standard minutes.'
    $registration.account
}

function Start-E2ESession($Headers, $Customer, $Computer) {
    Invoke-E2ERequest POST '/api/sessions/start' -Status 201 -Headers $Headers -Body @{
        computerId = $Computer.id
        accountId = $Customer.id
    }
}

function Stop-E2ESession($Headers, $Session) {
    if ($null -ne $Session) {
        Invoke-E2ERequest PATCH "/api/sessions/$($Session.id)/end" -Headers $Headers | Out-Null
    }
}

function Get-E2EPageRows([string]$Path, $Headers) {
    $page = 0
    $separator = if ($Path.Contains('?')) { '&' } else { '?' }
    do {
        $pageResponse = Invoke-E2ERequest GET "$Path${separator}size=100&sort=id%2Casc&page=$page" -Headers $Headers
        $pageResponse.content
        $page++
    } while ($pageResponse.hasNext)
}
