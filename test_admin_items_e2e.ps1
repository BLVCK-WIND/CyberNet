param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/scripts/e2e-common.ps1"
Set-E2ETarget $BaseUrl

$headers = Connect-E2E ADMIN
$name = "E2E noodles $([guid]::NewGuid().ToString('N').Substring(0, 12))"
$item = Invoke-E2ERequest POST '/api/items' -Status 201 -Headers $headers -Body @{
    name = "  $name  "; type = 'FOOD'; price = 45000; available = $true
}
Assert-E2E ($item.name -ceq $name) 'Item name was not trimmed.'
Invoke-E2ERequest POST '/api/items' -Status 400 -ErrorCode MALFORMED_REQUEST -Headers $headers -Body @{
    name = "  $($name.ToLowerInvariant())  "; type = 'FOOD'; price = 50000; available = $true
}
$updated = Invoke-E2ERequest PUT "/api/items/$($item.id)" -Headers $headers -Body @{
    name = "$name Size L"; type = 'FOOD'; price = 52000; available = $false
}
Assert-E2E (-not $updated.available -and $updated.price -eq 52000) 'Item update did not persist.'
Invoke-E2ERequest PUT "/api/items/$($item.id)" -Headers $headers -Body @{
    name = $name; type = 'FOOD'; price = 45000; available = $true
} | Out-Null

$customer = New-E2ECustomer $headers
$computer = New-E2EComputer $headers
$session = Start-E2ESession $headers $customer $computer
try {
    $order = Invoke-E2ERequest POST '/api/orders/direct' -Status 201 -Headers $headers -Body @{
        sessionId = $session.id; paymentMethod = 'CASH'; items = @(@{ itemId = $item.id; quantity = 2 })
    }
    Assert-E2E ($order.status -eq 'CONFIRMED' -and $order.totalAmount -eq 90000) 'Direct order did not record the expected payment.'
    # Nobody has seen a transfer arrive yet, so a direct order is cash only.
    Invoke-E2ERequest POST '/api/orders/direct' -Status 400 -ErrorCode VALIDATION_ERROR -Headers $headers -Body @{
        sessionId = $session.id; paymentMethod = 'QR'; items = @(@{ itemId = $item.id; quantity = 1 })
    }
} finally {
    Stop-E2ESession $headers $session
}
Invoke-E2ERequest DELETE "/api/items/$($item.id)" -Status 400 -ErrorCode ORDER_OUT_OF_STOCK -Headers $headers

$unsold = Invoke-E2ERequest POST '/api/items' -Status 201 -Headers $headers -Body @{
    name = "$name Unsold"; type = 'DRINK'; price = 15000; available = $true
}
Invoke-E2ERequest DELETE "/api/items/$($unsold.id)" -Status 204 -Headers $headers
Invoke-E2ERequest GET "/api/items/$($unsold.id)" -Status 404 -ErrorCode NOT_FOUND -Headers $headers
Write-Host 'PASS: item CRUD, duplicate name, cash-only counter sale and sold-item protection.'
