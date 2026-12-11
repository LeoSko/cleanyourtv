# Sets the live sky (FLEET-332) as Lively's wallpaper: one picture spanned over the screens, or, while a virtual
# display is up (a Sunshine stream), one per real screen and none on the virtual one (screens.ps1, FLEET-570).
# Lively drops the wallpaper when it is set while the lock screen is up ("WorkerW handle not found"), so this
# tries again until Lively's layout lists the sky.
# Each setwp closes the running player first, and that close sometimes throws in Lively ("Collection was
# modified", a toast on the desktop). So without -Force a sky that still runs in the right layout is left
# alone; heal.ps1 passes -Force, because its player runs but draws nothing, or the screens changed.
param([switch]$Force)
$lively = Join-Path $env:LOCALAPPDATA 'Programs\Lively Wallpaper\Lively.exe'
$settings = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Settings.json'
$layout = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\WallpaperLayout.json'
. (Join-Path $PSScriptRoot 'screens.ps1')
$screens = @(Get-SkyScreens)
$real = @($screens | Where-Object { -not $_.Virtual })
# Lively's WallpaperArrangement: 0 one per screen, 1 spanned.
$per = $real.Count -lt $screens.Count
$arrangement = if ($per) { 0 } else { 1 }
$wanted = if ($per) { $real.Count } else { 1 }
function Skies { ([regex]::Matches((Get-Content -Raw $layout -ErrorAction SilentlyContinue) + '', 'live-sky')).Count }
function Arranged { (Get-Content -Raw $settings -ErrorAction SilentlyContinue) -match "`"WallpaperArrangement`": $arrangement" }
# Lively opens its main window when Windows starts it, and when it starts here: close that window of a Lively
# started in the last 3 minutes. One the owner opened later stays.
function Hide-Fresh {
    $app = Get-Process Lively -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($app -and $app.StartTime -gt (Get-Date).AddMinutes(-3)) { & $lively app --showApp false }
}
Hide-Fresh
$player = Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" |
    Where-Object { $_.CommandLine -match 'webview-exe-name=Lively' }
if (-not $Force -and $player -and (Arranged) -and (Skies) -ge $wanted) { exit }
for ($i = 0; $i -lt 30; $i++) {
    if (-not (Get-Process Lively -ErrorAction SilentlyContinue)) {
        Start-Process $lively
        Start-Sleep -Seconds 8
    }
    # A layout change closes the players too: two closes at once make the toast more likely.
    if (-not (Arranged)) {
        & $lively app --layout $(if ($per) { 'per' } else { 'span' })
        Start-Sleep -Seconds 3
    }
    if ($per) {
        foreach ($screen in $real) { & $lively setwp --file $PSScriptRoot --monitor $screen.Number; Start-Sleep -Seconds 2 }
    } else {
        & $lively setwp --file $PSScriptRoot
    }
    Start-Sleep -Seconds 5
    if ((Skies) -ge $wanted) { Hide-Fresh; break }
    Start-Sleep -Seconds 15
}
