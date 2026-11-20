# Puts the live sky (FLEET-332) on this PC's desktop with Lively Wallpaper, one picture spanned over all
# monitors: on two side-by-side screens the page takes the wide 32:9 sky pack (FLEET-349).
# A wallpaper needs a live desktop: on a PC used over Remote Desktop it fails while the session is
# disconnected, so a scheduled task sets it again at logon, connect and unlock, and Lively does not
# pause it under Remote Desktop.
# Lively's library takes a local web wallpaper only, so a stub page there opens the hosted one, which
# reads the sky packs with this PC's own read-only token.
# The lock screen gets a still of the sky every 15 minutes (lockscreen.ps1), a sky that Lively left paused is
# set again (heal.ps1; both, and explore.ps1, must sit next to this file),
# the screensaver is Lively's, so the idle screen shows the moving sky, and the desktop's right-click
# menu gets "Next sky picture".
#   powershell -ExecutionPolicy Bypass -File install-lively.ps1 -Token <token> -Facing 270
param(
    [Parameter(Mandatory = $true)][string]$Token,
    [Parameter(Mandatory = $true)][int]$Facing
)
$ErrorActionPreference = 'Stop'
$lively = Join-Path $env:LOCALAPPDATA 'Programs\Lively Wallpaper\Lively.exe'
$dir = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Library\wallpapers\live-sky'
$url = "https://dash.seapy.org/api/tv/device/sky/web/index.html?token=$Token&facing=$Facing"

New-Item -ItemType Directory -Force -Path $dir | Out-Null
@{
    AppVersion = '2.0.6.6'; Title = 'Live sky'; Desc = 'The real sky and the Limassol weather over the picture of the day.'
    Author = 'cleanyourtv'; License = ''; Contact = ''; Type = 1; FileName = 'index.html'
} | ConvertTo-Json | Set-Content -Encoding UTF8 (Join-Path $dir 'LivelyInfo.json')
"<!doctype html><meta charset=utf-8><script>location.replace('$url')</script>" |
    Set-Content -Encoding UTF8 (Join-Path $dir 'index.html')

# Lively pauses a wallpaper by suspending its GPU process, and after some pauses it never resumes it: the
# page runs, but the desktop stays black or shows the Windows picture (FLEET-332, FLEET-379). So no pause
# rule is on: AppFullscreenPause 1 keeps the sky running behind maximized windows, RemoteDesktopPause 1
# under Remote Desktop; DisplayPauseSettings 0 is per display, for a Lively that pauses after all.
$settings = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Settings.json'
$rules = @{ AppFullscreenPause = 1; RemoteDesktopPause = 1; DisplayPauseSettings = 0 }
if (Test-Path $settings) {
    $text = Get-Content -Raw $settings
    $fixed = $text
    foreach ($rule in $rules.Keys) { $fixed = $fixed -replace "`"$rule`": \d+", "`"$rule`": $($rules[$rule])" }
    if ($fixed -ne $text) {
        Get-Process Lively -ErrorAction SilentlyContinue | Stop-Process -Force
        Start-Sleep -Seconds 2
        $fixed | Set-Content -Encoding UTF8 $settings
    }
}
# Lively drops the wallpaper when it is set while the lock screen is up ("WorkerW handle not found"), so
# the set script tries again until Lively's layout lists the sky.
# Each setwp closes the running player first, and that close sometimes throws in Lively ("Collection was
# modified", a toast on the desktop). So an unlock does not set a sky that still runs. heal.ps1 passes
# -Force, because its player runs but draws nothing.
$set = Join-Path $dir 'set.ps1'
@"
`$layout = Join-Path `$env:LOCALAPPDATA 'Lively Wallpaper\WallpaperLayout.json'
`$player = Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" |
    Where-Object { `$_.CommandLine -match 'webview-exe-name=Lively' }
if (`$args -notcontains '-Force' -and `$player -and
    (Get-Content -Raw `$layout -ErrorAction SilentlyContinue) -match 'live-sky') { exit }
for (`$i = 0; `$i -lt 30; `$i++) {
    if (-not (Get-Process Lively -ErrorAction SilentlyContinue)) {
        Start-Process '$lively'
        Start-Sleep -Seconds 8
    }
    # A layout change closes the players too: two closes at once make the toast more likely.
    if ((Get-Content -Raw '$settings' -ErrorAction SilentlyContinue) -notmatch '"WallpaperArrangement": 1') {
        & '$lively' app --layout span
        Start-Sleep -Seconds 3
    }
    & '$lively' setwp --file '$dir'
    Start-Sleep -Seconds 5
    if ((Get-Content -Raw `$layout -ErrorAction SilentlyContinue) -match 'live-sky') { break }
    Start-Sleep -Seconds 15
}
"@ | Set-Content -Encoding UTF8 $set
& powershell -NoProfile -ExecutionPolicy Bypass -File $set

$user = "$env:USERDOMAIN\$env:USERNAME"
$logon = New-ScheduledTaskTrigger -AtLogOn -User $user
$logon.Delay = 'PT30S'
$session = Get-CimClass -Namespace ROOT\Microsoft\Windows\TaskScheduler -ClassName MSFT_TaskSessionStateChangeTrigger
# StateChange 1: console connect, 3: remote connect, 8: unlock.
$connects = 1, 3, 8 | ForEach-Object {
    New-CimInstance -CimClass $session -ClientOnly -Property @{ StateChange = $_; UserId = $user; Delay = 'PT15S' }
}
# conhost --headless runs the scripts with no console window flashing up.
function Hidden([string]$script, [string]$more = '') {
    New-ScheduledTaskAction -Execute 'conhost.exe' `
        -Argument "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$script`" $more"
}
$principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive
$taskSettings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
Register-ScheduledTask -TaskName 'LiveSkyWallpaper' -Force -Trigger (@($logon) + $connects) `
    -Action (Hidden $set) -Principal $principal -Settings $taskSettings | Out-Null

# The lock screen: a still of the sky every 15 minutes (lockscreen.ps1).
$lock = Join-Path $dir 'lockscreen.ps1'
$heal = Join-Path $dir 'heal.ps1'
Copy-Item (Join-Path $PSScriptRoot 'lockscreen.ps1'), (Join-Path $PSScriptRoot 'heal.ps1'), (Join-Path $PSScriptRoot 'explore.ps1') $dir -Force
$quarter = New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 15)
Register-ScheduledTask -TaskName 'LiveSkyLockScreen' -Force -Trigger $quarter `
    -Action (Hidden $lock "-Url `"$url`"") -Principal $principal -Settings $taskSettings | Out-Null
Start-ScheduledTask -TaskName 'LiveSkyLockScreen'

# A sky that Lively left suspended is set again (heal.ps1, every 2 minutes).
$two = New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 2)
Register-ScheduledTask -TaskName 'LiveSkyHeal' -Force -Trigger $two `
    -Action (Hidden $heal) -Principal $principal -Settings $taskSettings | Out-Null

# The desktop's right-click menu acts on the sky (FLEET-408). Windows Spotlight as the hidden desktop
# background put its own "Next desktop background" and "Explore background" there, for a picture under the
# sky, so the background becomes a still of the sky and these two items replace them. Next is not a click on
# the page: a stray double click moved every screen to an older picture (FLEET-407). The screens follow the
# shared pick within 30 seconds.
$still = Get-ChildItem (Join-Path $dir 'lock-*.png') -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime | Select-Object -Last 1
if ($still) {
    Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\DesktopSpotlight\Settings' -Name EnabledState -Value 0
    Set-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Wallpapers' -Name BackgroundType -Value 0
    Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name WallpaperStyle -Value '22'
    Add-Type 'using System.Runtime.InteropServices; public class LiveSkyWall {
        [DllImport("user32", CharSet = CharSet.Unicode)] public static extern bool SystemParametersInfo(int a, int b, string c, int d); }'
    # SPI_SETDESKWALLPAPER, saved and broadcast.
    [LiveSkyWall]::SystemParametersInfo(20, 0, $still.FullName, 3) | Out-Null
}
$explore = Join-Path $dir 'explore.ps1'
$menu = 'HKCU:\Software\Classes\DesktopBackground\Shell'
Remove-Item "$menu\LiveSkyNext" -Recurse -ErrorAction SilentlyContinue
$items = [ordered]@{
    LiveSkyANext    = @('Next background', ("conhost.exe --headless powershell.exe -NoProfile -Command " +
            "`"Invoke-RestMethod -Method Post 'https://dash.seapy.org/api/tv/device/sky/next?token=$Token'`""))
    LiveSkyBExplore = @('Explore background', ("conhost.exe --headless powershell.exe -NoProfile " +
            "-ExecutionPolicy Bypass -File `"$explore`" -Token $Token"))
}
foreach ($key in $items.Keys) {
    New-Item -Force "$menu\$key\command" | Out-Null
    Set-ItemProperty "$menu\$key" -Name '(default)' -Value $items[$key][0]
    Set-ItemProperty "$menu\$key\command" -Name '(default)' -Value $items[$key][1]
}

# The screensaver: Lively's own .scr shows the moving sky while the PC idles. The timeout and the password
# on wake stay as Windows (or the employer's policy) has them. Windows runs a .scr path with no spaces only.
$saver = Join-Path $env:LOCALAPPDATA 'LiveSky'
$scr = Join-Path $saver 'Lively.scr'
New-Item -ItemType Directory -Force -Path $saver | Out-Null
$zip = Join-Path $env:TEMP 'lively_utility_screensaver.zip'
Invoke-WebRequest -UseBasicParsing -OutFile $zip `
    'https://github.com/lively-community/lively/releases/download/v2.2.1.0/lively_utility_screensaver.zip'
Expand-Archive $zip $saver -Force
Remove-Item $zip
if ((Get-FileHash $scr -Algorithm SHA256).Hash -ne 'AEEEDE258CBF10C79704167A2EFAB17EA75020F5F44C9389FCF82FF1DAEBFF51') {
    Remove-Item $scr
    throw 'Lively.scr does not match the v2.2.1.0 release'
}
Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name 'SCRNSAVE.EXE' -Value $scr
Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name 'ScreenSaveActive' -Value '1'
