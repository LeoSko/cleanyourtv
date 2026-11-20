# "Explore background" on the desktop's right-click menu (FLEET-408): opens Bing's page about the picture the
# live sky shows now. The Bing archive gives the last 16 days; an older picture opens a Bing search for its name.
param([Parameter(Mandatory = $true)][string]$Token)
$ErrorActionPreference = 'Stop'
$id = (Invoke-RestMethod "https://dash.seapy.org/api/tv/device/sky/current?token=$Token").id
$links = foreach ($idx in 0, 8) {
    (Invoke-RestMethod "https://www.bing.com/HPImageArchive.aspx?format=js&n=8&idx=$idx&mkt=en-US").images |
        Where-Object { $_.urlbase -match "OHR\.$id`_" } | ForEach-Object { $_.copyrightlink }
}
$link = @($links | Where-Object { $_ })[0]
if (-not $link) {
    # "KnowledgeSculpture" -> "Knowledge Sculpture"
    $link = 'https://www.bing.com/search?q=' + [uri]::EscapeDataString(($id -creplace '(?<=[a-z])(?=[A-Z])', ' '))
}
Start-Process $link
