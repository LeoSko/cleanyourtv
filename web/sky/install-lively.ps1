# Puts the live sky (FLEET-332) on this PC's desktop with Lively Wallpaper, spanned over all monitors.
# A wallpaper needs a live desktop: on a PC used over Remote Desktop it fails while the session is
# disconnected, so a scheduled task sets it again at logon and at every connect, and Lively does not
# pause it under Remote Desktop.
# Lively's library takes a local web wallpaper only, so a stub page there opens the hosted one, which
# reads the sky packs with this PC's own read-only token.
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

$settings = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Settings.json'
if ((Test-Path $settings) -and (Get-Content -Raw $settings) -match '"RemoteDesktopPause": 0') {
    Get-Process Lively -ErrorAction SilentlyContinue | Stop-Process -Force
    Start-Sleep -Seconds 2
    (Get-Content -Raw $settings) -replace '"RemoteDesktopPause": 0', '"RemoteDesktopPause": 1' |
        Set-Content -Encoding UTF8 $settings
}
if (-not (Get-Process Lively -ErrorAction SilentlyContinue)) {
    Start-Process $lively
    Start-Sleep -Seconds 8
}
& $lively app --layout span
Start-Sleep -Seconds 2
& $lively setwp --file $dir

$user = "$env:USERDOMAIN\$env:USERNAME"
$logon = New-ScheduledTaskTrigger -AtLogOn -User $user
$logon.Delay = 'PT30S'
$session = Get-CimClass -Namespace ROOT\Microsoft\Windows\TaskScheduler -ClassName MSFT_TaskSessionStateChangeTrigger
# StateChange 1: console connect, 3: remote connect.
$connects = 1, 3 | ForEach-Object {
    New-CimInstance -CimClass $session -ClientOnly -Property @{ StateChange = $_; UserId = $user; Delay = 'PT15S' }
}
Register-ScheduledTask -TaskName 'LiveSkyWallpaper' -Force -Trigger (@($logon) + $connects) `
    -Action (New-ScheduledTaskAction -Execute $lively -Argument "setwp --file `"$dir`"") `
    -Principal (New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive) `
    -Settings (New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries) | Out-Null
