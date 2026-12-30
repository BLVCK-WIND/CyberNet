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

# A QR deposit taken at registration waits for the cashier: no minutes until the transfer is confirmed.
$staff = Connect-E2E STAFF
function Register-E2EQrCustomer($Headers) {
    $phone = New-E2EPhone
    $registration = Invoke-E2ERequest POST '/api/accounts/register-with-deposit' -Status 201 -Headers $Headers -Body @{
        phone = $phone; name = "E2E QR $phone"; initialDeposit = 20000; paymentMethod = 'QR'
    }
    Assert-E2E ($registration.account.remainingMinutes -eq 0) 'A QR registration credited minutes before the transfer was confirmed.'
    Assert-E2E ($registration.initialPurchase.status -ceq 'PENDING_PAYMENT' -and $registration.initialPurchase.minutes -eq 120) 'A QR registration did not leave its 120-minute deposit pending.'
    Assert-E2E ($null -eq $registration.initialPurchase.confirmedAt) 'A pending QR deposit already has a confirmation time.'
    $registration
}
$paid = Register-E2EQrCustomer $staff
$purchaseId = $paid.initialPurchase.id
$qr = Invoke-E2ERequest GET "/api/time-purchases/$purchaseId/vietqr" -Headers $staff
Assert-E2E ($qr.amount -ceq '20000' -and $qr.content -ceq "NAP GIO $purchaseId") 'The VietQR quote does not match the pending registration deposit.'
$confirmed = Invoke-E2ERequest PATCH "/api/time-purchases/$purchaseId/confirm" -Headers $staff
Assert-E2E ($confirmed.status -ceq 'CONFIRMED' -and $null -ne $confirmed.confirmedAt) 'Confirming the transfer did not confirm the deposit.'
$credited = Invoke-E2ERequest GET "/api/accounts/$($paid.account.id)" -Headers $staff
Assert-E2E ($credited.remainingMinutes -eq 120) 'Confirming the transfer did not credit 120 standard minutes.'
Invoke-E2ERequest PATCH "/api/time-purchases/$purchaseId/confirm" -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $staff
$again = Invoke-E2ERequest GET "/api/accounts/$($paid.account.id)" -Headers $staff
Assert-E2E ($again.remainingMinutes -eq 120) 'A second confirmation credited the deposit twice.'

$abandoned = Register-E2EQrCustomer $staff
$cancelled = Invoke-E2ERequest PATCH "/api/time-purchases/$($abandoned.initialPurchase.id)/cancel" -Headers $staff
Assert-E2E ($cancelled.status -ceq 'CANCELLED') 'The abandoned QR deposit was not cancelled.'
$kept = Invoke-E2ERequest GET "/api/accounts/$($abandoned.account.id)" -Headers $staff
Assert-E2E ($kept.remainingMinutes -eq 0 -and $kept.role -ceq 'CUSTOMER') 'Cancelling the QR deposit changed or removed the new account.'
Invoke-E2ERequest PATCH "/api/time-purchases/$($abandoned.initialPurchase.id)/confirm" -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $staff
Write-Host 'PASS: QR registration deposit waits for the cashier; confirm credits once, cancel keeps the account.'

# The minutes of a sale must match its amount: 10,000 VND = 60 minutes, rounded half up. The minimum is 15 minutes.
$buyer = $abandoned.account.id
foreach ($sale in @{ minutes = 600; amount = 10000 }, @{ minutes = 61; amount = 10250 }, @{ minutes = 14; amount = 2333 }) {
    $sale.accountId = $buyer; $sale.paymentMethod = 'CASH'
    Invoke-E2ERequest POST '/api/time-purchases' -Status 400 -ErrorCode VALIDATION_ERROR -Headers $staff -Body $sale
}
$ledger = Invoke-E2ERequest GET "/api/time-purchases/account/$buyer`?size=20" -Headers $staff
Assert-E2E ($ledger.totalElements -eq 1) 'A refused sale was saved.'
$sold = Invoke-E2ERequest POST '/api/time-purchases' -Status 201 -Headers $staff -Body @{ accountId = $buyer; minutes = 62; amount = 10250; paymentMethod = 'CASH' }
Assert-E2E ($sold.minutes -eq 62) 'A sale with matching minutes was not saved as sent.'
Invoke-E2ERequest PATCH "/api/time-purchases/$($sold.id)/cancel" -Headers $staff | Out-Null
Write-Host 'PASS: a sale below 15 minutes, or whose minutes do not match its amount, is refused and not saved.'
