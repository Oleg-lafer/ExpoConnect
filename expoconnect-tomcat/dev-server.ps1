param(
    [ValidateRange(1, 65535)]
    [int]$Port = 8081,
    [switch]$ReadOnly
)

$ErrorActionPreference = 'Stop'
$companyDirectory = Join-Path $env:LOCALAPPDATA 'ExpoConnect'
$launcher = Join-Path $companyDirectory 'Start-ExpoConnect.ps1'
$settings = Join-Path $companyDirectory 'company.clixml'
if (-not (Test-Path -LiteralPath $launcher -PathType Leaf) -or
    -not (Test-Path -LiteralPath $settings -PathType Leaf)) {
    throw 'Set up the company launcher and protected settings for this Windows account. See SETUP.md.'
}
if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'target\classpath.txt') -PathType Leaf)) {
    throw 'Build the Tomcat runner and its classpath first. See SETUP.md.'
}

& $launcher -Port $Port -ReadOnly:$ReadOnly
exit $LASTEXITCODE
