param(
	# The API the pages call (ExpoConnect.jsp on the company's Tomcat).
	[string]$Api = 'https://api.leadspotting.com/expoconnect/ExpoConnect.jsp',
	# Where to put the pages.
	[string]$Out = (Join-Path $PSScriptRoot 'client-pages')
)
# Copies the static pages (HTML, js, css, i18n, assets; no JSP, no WEB-INF / META-INF) into one folder that can be
# uploaded as it is to S3 or any web host, with the API address set in js/config.js. A client then gets a link like
#   https://pages.example.com/expoconnect/index.html?event=<event-slug>
$ErrorActionPreference = 'Stop'
$src = Join-Path $PSScriptRoot 'src\main\webapp'
if (Test-Path $Out) {
	Remove-Item -Recurse -Force $Out
}
New-Item -ItemType Directory -Force $Out | Out-Null
Get-ChildItem $src -Force | Where-Object { $_.Name -notin 'WEB-INF', 'META-INF' -and $_.Extension -ne '.jsp' } |
	Copy-Item -Destination $Out -Recurse -Force
$cfg = Join-Path $Out 'js\config.js'
$utf8 = New-Object Text.UTF8Encoding($false)
$text = [IO.File]::ReadAllText($cfg, $utf8)
$text = [regex]::Replace($text, "var EXPO_API = '[^']*';", "var EXPO_API = '$Api';")
[IO.File]::WriteAllText($cfg, $text, $utf8)
"Pages ready in $Out (they call $Api)"
