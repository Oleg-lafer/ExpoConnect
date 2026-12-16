#Requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][uri]$ApiUrl,
    [Parameter(Mandatory)][uri]$BackendApiUrl,
    [Parameter(Mandatory)][uri]$FrontendOrigin,
    [switch]$AllowLoopbackHttp
)

$ErrorActionPreference = 'Stop'

function Assert-WebAddress([uri]$Address, [string]$Name) {
    if (-not $Address.IsAbsoluteUri -or $Address.Scheme -notin @('http', 'https') -or
        $Address.UserInfo -or $Address.Query -or $Address.Fragment) {
        throw "$Name must be an HTTP(S) address without credentials, a query, or a fragment."
    }
}

Assert-WebAddress $ApiUrl 'ApiUrl'
Assert-WebAddress $BackendApiUrl 'BackendApiUrl'
Assert-WebAddress $FrontendOrigin 'FrontendOrigin'
if ($ApiUrl.AbsolutePath -cnotlike '*/expoconnect/ExpoConnect.jsp' -or
    $BackendApiUrl.AbsolutePath -cnotlike '*/ExpoConnect.jsp' -or $FrontendOrigin.AbsolutePath -ne '/') {
    throw 'Supply both full JSP addresses and the frontend origin (scheme, host and optional port).'
}
foreach ($address in @($ApiUrl, $FrontendOrigin)) {
    if ($address.Scheme -ne 'https' -and -not ($AllowLoopbackHttp -and $address.IsLoopback)) {
        throw 'The public API URL and frontend origin must use HTTPS. Loopback HTTP is available for local tests.'
    }
}

$email = $env:EXPOCONNECT_SMOKE_EMAIL
$password = $env:EXPOCONNECT_SMOKE_PASSWORD
if ([string]::IsNullOrWhiteSpace($email) -or [string]::IsNullOrEmpty($password)) {
    throw 'Set EXPOCONNECT_SMOKE_EMAIL and EXPOCONNECT_SMOKE_PASSWORD for the test participant.'
}
$origin = $FrontendOrigin.GetLeftPart([UriPartial]::Authority)

function Invoke-ExpoRequest {
    param(
        [uri]$Address = $ApiUrl,
        [Parameter(Mandatory)][string]$Command,
        [hashtable]$Fields,
        [hashtable]$Headers,
        [string]$LogMarker,
        [int]$ExpectedStatus = 200
    )

    $request = @{
        Uri = $Address
        Method = 'Get'
        MaximumRedirection = 0
        SkipHttpErrorCheck = $true
        TimeoutSec = 75
        ErrorAction = 'Stop'
    }
    if ($Headers) { $request.Headers = $Headers }
    if ($null -ne $Fields) {
        $request.Method = 'Post'
        $request.ContentType = 'application/x-www-form-urlencoded'
        $request.Body = @{ Command = $Command; Lang = 'en' } + $Fields
    } else {
        $query = 'Command=' + [uri]::EscapeDataString($Command)
        if ($LogMarker) { $query += '&SmokeProbe=' + [uri]::EscapeDataString($LogMarker) }
        $request.Uri = [uri]($Address.AbsoluteUri + '?' + $query)
    }

    try {
        $response = Invoke-WebRequest @request
    } catch {
        throw "$Command did not return an HTTP response."
    }
    if ([int]$response.StatusCode -ne $ExpectedStatus) {
        throw "$Command returned HTTP $([int]$response.StatusCode). Expected $ExpectedStatus."
    }
    return $response
}

function Read-ExpoJson($Response, [string]$Command) {
    try {
        $payload = ConvertFrom-Json -InputObject $Response.Content -ErrorAction Stop
    } catch {
        throw "$Command did not return valid JSON."
    }
    return $payload
}

function Read-ExpoResult($Response, [string]$Command) {
    $payload = Read-ExpoJson $Response $Command
    if ($payload.status -cne 'ok') { throw "$Command did not return a success response." }
    # Keep empty arrays, single items, and null results in their original shape.
    return ,$payload.result
}

function Read-CommandInventory([uri]$Address) {
    $commands = Read-ExpoResult (Invoke-ExpoRequest -Address $Address -Command ListCommands) 'ListCommands'
    if ($commands.Count -eq 0 -or @($commands.command | Sort-Object -Unique).Count -ne $commands.Count) {
        throw 'Expected a non-empty list of distinct registered commands.'
    }
    $commands | ForEach-Object {
        '{0}|{1}|{2}' -f $_.command, $_.role, (($_.options | Sort-Object) -join ',')
    } | Sort-Object
}

function Assert-ExpoError($Response, [string]$Command, [string]$Code) {
    $payload = Read-ExpoJson $Response $Command
    if ($payload.status -cne 'error' -or $payload.error.code -cne $Code) {
        throw "$Command did not return the expected error code $Code."
    }
}

$marker = 'expo-smoke-' + [guid]::NewGuid().ToString('N')
$health = Read-ExpoResult (Invoke-ExpoRequest -Command GetHealth -LogMarker $marker) 'GetHealth'
if ($health.status -cne 'UP') { throw 'ExpoConnect database health did not report UP.' }
Write-Host "Health check passed. Query marker for the log check: $marker"

$private = @(Read-CommandInventory $BackendApiUrl)
$public = @(Read-CommandInventory $ApiUrl)
if (Compare-Object -ReferenceObject $private -DifferenceObject $public -CaseSensitive) {
    throw 'The public and private command lists differ.'
}
Write-Host 'Public and private command lists match.'

$preflight = Invoke-WebRequest -Uri $ApiUrl -Method Options -MaximumRedirection 0 -SkipHttpErrorCheck -TimeoutSec 75 -Headers @{
    Origin = $origin
    'Access-Control-Request-Method' = 'POST'
    'Access-Control-Request-Headers' = 'Content-Type'
}
$preflightOrigins = @($preflight.Headers['Access-Control-Allow-Origin'])
$preflightMethods = $preflight.Headers['Access-Control-Allow-Methods'] -split ',\s*'
$preflightHeaders = $preflight.Headers['Access-Control-Allow-Headers'] -split ',\s*'
if ([int]$preflight.StatusCode -ne 204 -or ($preflightOrigins -cnotcontains '*' -and $preflightOrigins -cnotcontains $origin) -or
    $preflightMethods -cnotcontains 'POST' -or $preflightHeaders -notcontains 'Content-Type') {
    throw 'The public API did not allow the browser preflight.'
}
Write-Host 'Browser preflight passed.'

$options = Read-ExpoResult (Invoke-ExpoRequest -Command GetAuthOptions) 'GetAuthOptions'
if ($options.password -ne $true -or $options.demo -ne $false -or $options.google -ne $false) {
    throw 'Expected password sign-in with demo and Google sign-in disabled.'
}
Assert-ExpoError (Invoke-ExpoRequest -Command GetMe -Fields @{ Token = 'invalid-smoke-token' } -ExpectedStatus 401) 'GetMe' 'notLoggedIn'
Assert-ExpoError (Invoke-ExpoRequest -Command GetMetrics -ExpectedStatus 401) 'GetMetrics' 'metricsTokenRequired'

$auth = Read-ExpoResult (Invoke-ExpoRequest -Command SignIn -Fields @{ email = $email; password = $password }) 'SignIn'
$token = $auth.token
if (-not $token) { throw 'SignIn did not return a session token.' }
$authenticatedChecksPassed = $false
try {
    if ($auth.twoFactor) { throw 'Use the dedicated participant account without two-step sign-in for this check.' }

    $browserResponse = Invoke-ExpoRequest -Command GetMe -Fields @{ Token = $token } -Headers @{ Origin = $origin }
    $allowedOrigins = @($browserResponse.Headers['Access-Control-Allow-Origin'])
    if ($allowedOrigins -cnotcontains '*' -and $allowedOrigins -cnotcontains $origin) {
        throw 'The public API did not allow the frontend origin.'
    }
    $me = Read-ExpoResult $browserResponse 'GetMe'
    if (-not $me.participant.id) { throw 'The test account needs a participant profile in the staging event.' }

    $meetings = Read-ExpoResult (Invoke-ExpoRequest -Command GetMeetings -Fields @{ Token = $token; tab = 'upcoming' }) 'GetMeetings'
    if ($meetings.meetings -isnot [array] -or $null -eq $meetings.counts) {
        throw 'GetMeetings did not return a meeting list and counts.'
    }
    $authenticatedChecksPassed = $true
} finally {
    try {
        $null = Read-ExpoResult (Invoke-ExpoRequest -Command SignOut -Fields @{ Token = $token }) 'SignOut'
    } catch {
        if ($authenticatedChecksPassed) { throw }
        Write-Warning 'SignOut failed while cleaning up the test session.'
    }
}
Assert-ExpoError (Invoke-ExpoRequest -Command GetMe -Fields @{ Token = $token } -ExpectedStatus 401) 'GetMe' 'notLoggedIn'
Write-Host 'Password sign-in, frontend origin, authenticated reads, sign-out, and metrics access checks passed.'
