$ErrorActionPreference = 'Stop'
$repository = Split-Path $PSScriptRoot -Parent
$webApp = Join-Path $repository 'target\lsapi-expo'
if (-not (Test-Path -LiteralPath (Join-Path $webApp 'WEB-INF\web.xml') -PathType Leaf)) {
    throw 'Build the ExpoConnect gateway with mvn package first.'
}
if (-not $env:CATALINA_HOME -or
    -not (Test-Path -LiteralPath (Join-Path $env:CATALINA_HOME 'lib\catalina.jar') -PathType Leaf)) {
    throw 'Set CATALINA_HOME to the Tomcat 9 installation.'
}

$classpath = Join-Path $env:CATALINA_HOME 'lib\*'
$classpath += ';' + (Join-Path $env:CATALINA_HOME 'bin\tomcat-juli.jar')
$previousBackend = $env:EXPOCONNECT_BACKEND_URL
$env:EXPOCONNECT_BACKEND_URL = 'http://127.0.0.1:8081/expoconnect/'
Push-Location -LiteralPath $repository
try {
    & java -cp $classpath (Join-Path $PSScriptRoot 'ExpoConnectGateway.java') $webApp
    $gatewayExitCode = $LASTEXITCODE
} finally {
    Pop-Location
    $env:EXPOCONNECT_BACKEND_URL = $previousBackend
}
exit $gatewayExitCode
