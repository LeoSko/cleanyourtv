# Puts the live sky (FLEET-332) on this PC's desktop with Lively Wallpaper, one picture spanned over all
# monitors: on two side-by-side screens the page takes the wide 32:9 sky pack (FLEET-349).
# A wallpaper needs a live desktop: on a PC used over Remote Desktop it fails while the session is
# disconnected, so a scheduled task sets it again at logon, connect and unlock, and Lively does not
# pause it under Remote Desktop.
# Lively's library takes a local web wallpaper only, so a stub page there opens the hosted one, which
# reads the sky packs with this PC's own read-only token.
# The lock screen gets a still of the sky every 15 minutes (lockscreen.ps1, which must sit next to this file),
# and the screensaver is Lively's, so the idle screen shows the moving sky.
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

# DisplayPauseSettings 0 (per display): spanned, the sky pauses only when every screen is covered. With 1 a
# maximized window on either screen pauses it, and a pause before the first frame leaves the desktop black
# (Lively suspends the page's GPU process; FLEET-332).
$settings = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Settings.json'
if ((Test-Path $settings) -and (Get-Content -Raw $settings) -match '"RemoteDesktopPause": 0|"DisplayPauseSettings": 1') {
    Get-Process Lively -ErrorAction SilentlyContinue | Stop-Process -Force
    Start-Sleep -Seconds 2
    (Get-Content -Raw $settings) -replace '"RemoteDesktopPause": 0', '"RemoteDesktopPause": 1' `
        -replace '"DisplayPauseSettings": 1', '"DisplayPauseSettings": 0' | Set-Content -Encoding UTF8 $settings
}
# Lively drops the wallpaper when it is set while the lock screen is up ("WorkerW handle not found"), so
# the set script tries again until Lively's layout lists the sky.
$set = Join-Path $dir 'set.ps1'
@"
`$layout = Join-Path `$env:LOCALAPPDATA 'Lively Wallpaper\WallpaperLayout.json'
for (`$i = 0; `$i -lt 30; `$i++) {
    if (-not (Get-Process Lively -ErrorAction SilentlyContinue)) {
        Start-Process '$lively'
        Start-Sleep -Seconds 8
    }
    & '$lively' app --layout span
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
Copy-Item (Join-Path $PSScriptRoot 'lockscreen.ps1') $lock -Force
$quarter = New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 15)
Register-ScheduledTask -TaskName 'LiveSkyLockScreen' -Force -Trigger $quarter `
    -Action (Hidden $lock "-Url `"$url`"") -Principal $principal -Settings $taskSettings | Out-Null
Start-ScheduledTask -TaskName 'LiveSkyLockScreen'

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
