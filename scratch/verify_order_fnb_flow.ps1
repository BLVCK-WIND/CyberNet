param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/../scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$admin = Connect-E2E ADMIN
$staff = Connect-E2E STAFF
$account = New-E2ECustomer $staff
$machine = New-E2EComputer $admin
$suffix = [guid]::NewGuid().ToString('N').Substring(0, 12)
$food = Invoke-E2ERequest POST '/api/items' -Status 201 -Headers $admin -Body @{
    name = "E2E drink $suffix"; type = 'DRINK'; price = 8000; available = $true
}
$playtime = Invoke-E2ERequest POST '/api/items' -Status 201 -Headers $admin -Body @{
    name = "E2E 1h $suffix"; type = 'PLAYTIME'; price = 10000; available = $true
}
$session = Start-E2ESession $staff $account $machine
try {
    $before = Invoke-E2ERequest GET "/api/sessions/active/computer/$($machine.code)" -Headers $staff
    $customer = Invoke-E2ERequest POST '/api/auth/customer-session-login' -Body @{
        phone = $account.phone; computerCode = $machine.code
    }
    $mobile = Get-E2EAuthorization $customer
    $order = Invoke-E2ERequest POST '/api/orders' -Status 201 -Headers $mobile -Body @{
        sessionId = $session.id; paymentMethod = 'QR'; items = @(
            @{ itemId = $food.id; quantity = 2 }, @{ itemId = $playtime.id; quantity = 1 }
        )
    }
    Assert-E2E ($order.status -eq 'PENDING_PAYMENT' -and $order.totalAmount -eq 26000) 'Order did not persist the expected original prices.'
    $qrPath = "/api/orders/$($order.id)/vietqr"
    $qr = Invoke-E2ERequest GET $qrPath -Headers $mobile
    Assert-E2E ($qr.amount -ceq '26000' -and $qr.content -ceq "ORDER CYBERNET $($order.id)") 'VietQR did not use the persisted amount and order reference.'
    Assert-E2E ($qr.bankId -ceq $env:VIETQR_BANK_ID -and $qr.accountNo -ceq $env:VIETQR_ACCOUNT_NO) 'VietQR did not use the configured synthetic merchant.'
    Invoke-E2ERequest PUT "/api/items/$($playtime.id)" -Headers $admin -Body @{
        name = "E2E edited 2h $suffix"; type = 'PLAYTIME'; price = 50000; available = $true
    } | Out-Null
    $waiting = Invoke-E2ERequest PATCH "/api/orders/$($order.id)/notify-transferred" -Headers $mobile
    Assert-E2E ($waiting.status -eq 'WAITING_CONFIRMATION') 'Transfer notification did not move the order to staff review.'
    $paid = Invoke-E2ERequest PATCH "/api/orders/$($order.id)/confirm" -Headers $staff
    Assert-E2E ($paid.status -eq 'CONFIRMED' -and $paid.totalAmount -eq 26000) 'Confirmed order did not keep the original total.'
    Invoke-E2ERequest GET $qrPath -Status 409 -ErrorCode CONFLICT -Headers $mobile
    $updated = Invoke-E2ERequest GET "/api/sessions/active/computer/$($machine.code)" -Headers $staff
    $extension = ([datetime]$updated.expiresAt - [datetime]$before.expiresAt).TotalMinutes
    Assert-E2E ($extension -eq 60) 'Paid package did not apply exactly its snapshotted 60 minutes.'

    $pending = Invoke-E2ERequest POST '/api/orders' -Status 201 -Headers $mobile -Body @{
        sessionId = $session.id; paymentMethod = 'CASH'; items = @(@{ itemId = $food.id; quantity = 1 })
    }
    $canceled = Invoke-E2ERequest PATCH "/api/orders/$($pending.id)/cancel" -Headers $staff
    Assert-E2E ($canceled.status -eq 'CANCELLED') 'Staff cancellation did not update the order.'
} finally {
    Stop-E2ESession $staff $session
}
Write-Host 'PASS: F&B, QR confirmation, immutable playtime benefits and cancellation.'
