# Puts the live sky (FLEET-332) on this PC's desktop with Lively Wallpaper, one picture spanned over all
# monitors: on two side-by-side screens the page takes the wide 32:9 sky pack (FLEET-349).
# A wallpaper needs a live desktop: on a PC used over Remote Desktop it fails while the session is
# disconnected, so a scheduled task sets it again at logon, connect and unlock, and Lively does not
# pause it under Remote Desktop.
# Lively's library takes a local web wallpaper only, so a stub page there opens the hosted one, which
# reads the sky packs with this PC's own read-only token.
# The lock screen gets a still of the sky every 15 minutes (lockscreen.ps1), a sky that Lively left paused is
# set again (heal.ps1; both, and explore.ps1, set.ps1, screens.ps1 and LiveSky.cs, must sit next to this file), no sky goes
# on a virtual display (screens.ps1),
# the screensaver (LiveSky.cs, built here) shows the moving sky while the PC idles, and the desktop's right-click
# menu gets "Next sky picture".
#   powershell -ExecutionPolicy Bypass -File install-lively.ps1 -Token <token> -Facing 270 [-Size 0.5]
param(
    [Parameter(Mandatory = $true)][string]$Token,
    [Parameter(Mandatory = $true)][int]$Facing,
    # The page's share of the screen's resolution: 0.5 on a weak GPU at 4K (the work PC's P400, FLEET-570).
    [double]$Size = 1
)
$ErrorActionPreference = 'Stop'
$lively = Join-Path $env:LOCALAPPDATA 'Programs\Lively Wallpaper\Lively.exe'
$dir = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Library\wallpapers\live-sky'
# scale=auto: a slow GPU draws the sky's flow, and if still slow the moving picture, at half size (FLEET-570).
$url = "https://dash.seapy.org/api/tv/device/sky/web/index.html?token=$Token&facing=$Facing&scale=auto&size=$Size"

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
# CefDiskCache true gives each player one fixed WebView2 profile (WebView2\Lively.Player.WebView2\Span), so the
# pack's pictures stay in its HTTP cache; without it every new player starts with an empty profile in TEMP and
# downloads the pack again (FLEET-612).
$settings = Join-Path $env:LOCALAPPDATA 'Lively Wallpaper\Settings.json'
$rules = @{ AppFullscreenPause = 1; RemoteDesktopPause = 1; DisplayPauseSettings = 0 }
if (Test-Path $settings) {
    $text = Get-Content -Raw $settings
    $fixed = $text -replace '"CefDiskCache": false', '"CefDiskCache": true' -replace '"Startup": true', '"Startup": false'
    foreach ($rule in $rules.Keys) { $fixed = $fixed -replace "`"$rule`": \d+", "`"$rule`": $($rules[$rule])" }
    if ($fixed -ne $text) {
        Get-Process Lively -ErrorAction SilentlyContinue | Stop-Process -Force
        Start-Sleep -Seconds 2
        $fixed | Set-Content -Encoding UTF8 $settings
    }
}
# The logon task below starts Lively. Windows reached its own entry minutes later (6 min on 2026-12-22), and a
# second start opens Lively's main window (SKY-9).
Remove-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -Name Lively -ErrorAction SilentlyContinue
# set.ps1 sets the sky (again at logon, connect and unlock, below); screens.ps1 keeps it off virtual displays.
$set = Join-Path $dir 'set.ps1'
Copy-Item (Join-Path $PSScriptRoot 'set.ps1'), (Join-Path $PSScriptRoot 'screens.ps1') $dir -Force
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

# The screensaver shows the moving sky while the PC idles: LiveSky.scr opens the stub's page in one fixed WebView2
# profile, so the pack comes from its cache. Lively's own .scr opened a new profile in TEMP on each start and
# downloaded the pack again (FLEET-612). The timeout and the password on wake stay as Windows (or the employer's
# policy) has them. Windows runs a .scr path with no spaces only.
$saver = Join-Path $env:LOCALAPPDATA 'LiveSky'
$scr = Join-Path $saver 'LiveSky.scr'
New-Item -ItemType Directory -Force -Path $saver | Out-Null
Remove-Item (Join-Path $saver 'Lively.scr'), (Join-Path $saver 'Instructions.txt') -ErrorAction SilentlyContinue
$sdk = Join-Path $env:TEMP 'webview2-sdk'
Invoke-WebRequest -UseBasicParsing -OutFile "$sdk.zip" 'https://www.nuget.org/api/v2/package/Microsoft.Web.WebView2/1.0.2903.40'
if ((Get-FileHash "$sdk.zip" -Algorithm SHA256).Hash -ne 'EF128016DD1E51C59178C827ED5B8AA3322C57AFA8675D930F8109505542AD74') {
    throw 'The WebView2 SDK package does not match 1.0.2903.40'
}
Expand-Archive "$sdk.zip" $sdk -Force
Copy-Item "$sdk\lib\net462\Microsoft.Web.WebView2.Core.dll", "$sdk\lib\net462\Microsoft.Web.WebView2.WinForms.dll",
    "$sdk\runtimes\win-x64\native\WebView2Loader.dll" $saver -Force
Remove-Item "$sdk.zip", $sdk -Recurse
Get-Process LiveSky -ErrorAction SilentlyContinue | Stop-Process
& "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /platform:x64 /target:winexe "/out:$scr" `
    "/r:$saver\Microsoft.Web.WebView2.Core.dll" "/r:$saver\Microsoft.Web.WebView2.WinForms.dll" `
    /r:System.Windows.Forms.dll /r:System.Drawing.dll (Join-Path $PSScriptRoot 'LiveSky.cs')
if ($LASTEXITCODE) { throw 'LiveSky.scr did not build' }
Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name 'SCRNSAVE.EXE' -Value $scr
Set-ItemProperty 'HKCU:\Control Panel\Desktop' -Name 'ScreenSaveActive' -Value '1'
