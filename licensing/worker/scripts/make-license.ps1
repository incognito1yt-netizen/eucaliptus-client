#requires -Version 5.1
<#
.SYNOPSIS
    Issue Eucaliptus license keys through the worker admin API.

.DESCRIPTION
    Calls POST /admin/keys on the license worker and prints the new key(s).
    The admin secret is resolved in this order:

        1. -AdminSecret <value>
        2. $env:EUCALIPTUS_ADMIN_SECRET or $env:ADMIN_SECRET
        3. ADMIN_SECRET from licensing/worker/.dev.vars (gitignored local file)
        4. interactive prompt

    Keys are shown exactly once. The worker stores only a masked copy for the
    admin listing, so save them somewhere before closing the terminal.

.PARAMETER Count
    How many keys to create (1..50, default 1).

.PARAMETER Plan
    Plan name; must be in the worker's ALLOWED_PLANS ("standard" or "lifetime").

.PARAMETER Days
    Expiry in days for time-limited plans. Use 0 for no expiry.
    Ignored for plan "lifetime".

.PARAMETER Email
    Optional buyer e-mail stored on the rows.

.PARAMETER Notes
    Optional free-form note (max 500 chars).

.PARAMETER WorkerUrl
    Base URL of the worker. Defaults to PUBLIC_BASE_URL from wrangler.toml.

.PARAMETER AdminSecret
    Admin secret. Prefer the environment variable or .dev.vars over the
    command line (the command line ends up in the shell history).

.PARAMETER Json
    Print the raw JSON response instead of one key per line.

.EXAMPLE
    .\make-license.ps1

.EXAMPLE
    .\make-license.ps1 -Count 5 -Plan standard -Days 365 -Email buyer@example.com

.EXAMPLE
    .\make-license.ps1 -Plan lifetime -Notes "giveaway"
#>
[CmdletBinding()]
param(
    [ValidateRange(1, 50)]
    [int]$Count = 1,

    [string]$Plan = 'standard',

    [ValidateRange(0, 36500)]
    [int]$Days = 365,

    [string]$Email = '',

    [string]$Notes = '',

    [string]$WorkerUrl = '',

    [string]$AdminSecret = '',

    [switch]$Json
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
} catch {
    # Newer runtimes ignore this; PowerShell 7 negotiates automatically.
}

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$workerDir = Split-Path -Parent $scriptDir
$rootDir = Split-Path -Parent (Split-Path -Parent $workerDir)
$devVars = Join-Path $workerDir '.dev.vars'
$wranglerToml = Join-Path $workerDir 'wrangler.toml'

function Read-TomlVar {
    param([string]$Path, [string]$Name)
    if (-not (Test-Path -LiteralPath $Path)) { return '' }
    $pattern = '^\s*' + [regex]::Escape($Name) + '\s*=\s*"(.*)"\s*$'
    foreach ($line in Get-Content -LiteralPath $Path) {
        $match = [regex]::Match($line, $pattern)
        if ($match.Success) { return $match.Groups[1].Value }
    }
    return ''
}

function Read-DevVar {
    param([string]$Path, [string]$Name)
    if (-not (Test-Path -LiteralPath $Path)) { return '' }
    foreach ($raw in Get-Content -LiteralPath $Path) {
        $line = $raw.Trim()
        if (-not $line -or $line.StartsWith('#')) { continue }
        $eq = $line.IndexOf('=')
        if ($eq -lt 1) { continue }
        if ($line.Substring(0, $eq).Trim() -ne $Name) { continue }
        $value = $line.Substring($eq + 1).Trim()
        if ($value.Length -ge 2 -and $value.StartsWith('"') -and $value.EndsWith('"')) {
            $value = $value.Substring(1, $value.Length - 2)
        } elseif ($value.Length -ge 2 -and $value.StartsWith("'") -and $value.EndsWith("'")) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        return $value
    }
    return ''
}

if (-not $WorkerUrl) {
    $WorkerUrl = Read-TomlVar $wranglerToml 'PUBLIC_BASE_URL'
}
if (-not $WorkerUrl) {
    throw 'WorkerUrl is empty - pass -WorkerUrl or set PUBLIC_BASE_URL in wrangler.toml'
}

if (-not $AdminSecret) { $AdminSecret = $env:EUCALIPTUS_ADMIN_SECRET }
if (-not $AdminSecret) { $AdminSecret = $env:ADMIN_SECRET }
$secretSource = if ($AdminSecret) { 'env' } else { '' }
if (-not $AdminSecret) {
    $AdminSecret = Read-DevVar $devVars 'ADMIN_SECRET'
    if ($AdminSecret) { $secretSource = 'dev.vars' }
}
if (-not $AdminSecret) {
    $secure = Read-Host 'ADMIN_SECRET' -AsSecureString
    $AdminSecret = [Runtime.InteropServices.Marshal]::PtrToStringBSTR(
        [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
    $secretSource = 'prompt'
}
if (-not $AdminSecret) { throw 'ADMIN_SECRET is required' }

$payload = @{
    count = $Count
    plan  = $Plan
}
if ($Days -gt 0 -and $Plan -ne 'lifetime') { $payload.expiresInDays = $Days }
if ($Email) { $payload.email = $Email }
if ($Notes) { $payload.notes = $Notes }

$body = $payload | ConvertTo-Json -Compress
$endpoint = $WorkerUrl.TrimEnd('/') + '/admin/keys'

$attempt = 0
while ($true) {
    $attempt++
    try {
        $response = Invoke-RestMethod -Method Post -Uri $endpoint `
            -Headers @{ 'X-Admin-Secret' = $AdminSecret } `
            -ContentType 'application/json' `
            -Body $body
        break
    } catch {
        $status = $null
        if ($_.Exception -and $_.Exception.Response -and $_.Exception.Response.StatusCode) {
            $status = [int]$_.Exception.Response.StatusCode
        }
        $detail = ''
        if ($_.ErrorDetails -and $_.ErrorDetails.Message) { $detail = $_.ErrorDetails.Message }
        if (-not $detail -and $_.Exception -and $_.Exception.Message) { $detail = $_.Exception.Message }

        if ($status -eq 401) {
            if ($attempt -eq 1 -and $secretSource -ne 'prompt' -and $secretSource -ne 'param') {
                Write-Warning "The stored ADMIN_SECRET ($secretSource) was rejected. If you rotated it, enter the current value."
                $secure = Read-Host 'ADMIN_SECRET' -AsSecureString
                $AdminSecret = [Runtime.InteropServices.Marshal]::PtrToStringBSTR(
                    [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
                $secretSource = 'prompt'
                continue
            }
            throw "worker rejected the admin secret (HTTP 401). Update ADMIN_SECRET in licensing/worker/.dev.vars, set `$env:ADMIN_SECRET, or pass -AdminSecret."
        }
        throw "worker request failed (HTTP $status): $detail"
    }
}

if (-not $response -or -not $response.ok) {
    throw "worker returned an unexpected response: $($response | ConvertTo-Json -Compress)"
}

if ($Json) {
    $response | ConvertTo-Json -Depth 6
    return
}

$expiry = if ($response.expiresAt) { $response.expiresAt } else { 'never' }
Write-Host ("issued {0} x {1} (expires: {2})" -f $response.created, $response.plan, $expiry) -ForegroundColor Green
foreach ($key in $response.keys) { Write-Output $key }