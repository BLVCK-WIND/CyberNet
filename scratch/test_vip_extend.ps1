param([string]$BaseUrl)
$ErrorActionPreference = 'Stop'
& "$PSScriptRoot/verify_vip_auto_extend.ps1" -BaseUrl $BaseUrl
