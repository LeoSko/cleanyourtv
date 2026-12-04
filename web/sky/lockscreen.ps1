# Makes the live sky (FLEET-332) the Windows lock-screen picture. Windows shows no live content on the lock
# screen, so this renders one still of the hosted page in headless Edge and sets it as the lock picture;
# install-lively.ps1 runs it every 15 minutes, so the lock screen shows the sky of the last quarter hour.
# The still covers the whole desktop, so it takes the same pack and framing as the spanned wallpaper
# (the 32:9 set on two screens side by side), and the lock picture is the primary screen's part of it.
#   powershell -ExecutionPolicy Bypass -File lockscreen.ps1 -Url <hosted page url>
param([Parameter(Mandatory = $true)][string]$Url)
$edge = Join-Path ${env:ProgramFiles(x86)} 'Microsoft\Edge\Application\msedge.exe'
# Windows keeps using a lock picture by path, so a new still goes to the other of two files.
$a = Join-Path $PSScriptRoot 'lock-a.png'
$b = Join-Path $PSScriptRoot 'lock-b.png'
$out = if ((Test-Path $a) -and (-not (Test-Path $b) -or (Get-Item $a).LastWriteTime -gt (Get-Item $b).LastWriteTime)) { $b } else { $a }
# Without --disable-gpu a 2 GB card (work PC) gives a black 4K still. A black still (a few KB of PNG) also
# comes now and then before the page has drawn, so it tries three times. Edge hung once when it wrote into
# the Lively folder (home PC), so it writes to TEMP.
$still = Join-Path $env:TEMP 'live-sky-lock.png'
$profileDir = Join-Path $env:TEMP 'live-sky-lock'
# The HTTP cache lives outside the fresh profile and outside TEMP, which disk cleanup empties: the 4K picture
# (2-3 MB, cached for a year at its rev) then downloads once per pack, not on every try of every quarter hour
# (FLEET-612: ~1 GB a day per PC).
$cacheDir = Join-Path $env:LOCALAPPDATA 'LiveSky\lock-cache'
# The screensaver (install-lively.ps1) draws the still off screen in the wallpaper's own WebView2 profile: the pack's
# pictures then come from the wallpaper's cache, and the lock screen downloads nothing of its own (FLEET-612: the same
# 4K pictures came 2-3 times a day per PC). Edge stays the way when the screensaver is not built.
$saver = Join-Path $env:LOCALAPPDATA 'LiveSky\LiveSky.scr'
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
$desk = [System.Windows.Forms.SystemInformation]::VirtualScreen
$primary = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
# A hung Edge holds the profile, and a new one then hands its work over and writes nothing, so a run that
# takes over a minute is killed, and so is one left from before.
function Stop-Render {
    Get-CimInstance Win32_Process -Filter "Name='msedge.exe'" | Where-Object { $_.CommandLine -match 'live-sky-lock' } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
}
# At the size of two screens about one still in four comes out black: up to five tries, each with a fresh profile.
for ($try = 0; $try -lt 5; $try++) {
    Remove-Item $still -ErrorAction SilentlyContinue
    if (Test-Path $saver) {
        # Not Start-Process: the shell opens a .scr with its own "/S" and drops the arguments. No hidden window
        # either: a hidden window draws nothing. Its window sits off screen, outside the taskbar.
        $start = New-Object System.Diagnostics.ProcessStartInfo $saver, "/still `"$still`""
        $start.UseShellExecute = $false
        $render = [System.Diagnostics.Process]::Start($start)
        if (-not $render.WaitForExit(75000)) { Stop-Process -Id $render.Id -Force -ErrorAction SilentlyContinue }
        if ((Test-Path $still) -and (Get-Item $still).Length -ge 100KB) { break }
        Start-Sleep -Seconds 5
        continue
    }
    Stop-Render
    Remove-Item $profileDir -Recurse -Force -ErrorAction SilentlyContinue
    $edgeArgs = @('--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1',
        "--window-size=$($desk.Width),$($desk.Height)",
        '--virtual-time-budget=45000', "`"--user-data-dir=$profileDir`"",
        "`"--disk-cache-dir=$cacheDir`"", "`"--screenshot=$still`"", "`"$Url`"")
    $render = Start-Process $edge -ArgumentList $edgeArgs -PassThru -WindowStyle Hidden
    if (-not $render.WaitForExit(60000)) { Stop-Render }
    if ((Test-Path $still) -and (Get-Item $still).Length -ge 100KB) { break }
    Start-Sleep -Seconds 5
}
$ErrorActionPreference = 'Stop'
if (-not (Test-Path $still) -or (Get-Item $still).Length -lt 100KB) { throw "no still from $edge" }
$whole = [System.Drawing.Image]::FromFile($still)
$part = New-Object System.Drawing.Bitmap $primary.Width, $primary.Height
$g = [System.Drawing.Graphics]::FromImage($part)
$g.DrawImage($whole, (New-Object System.Drawing.Rectangle 0, 0, $primary.Width, $primary.Height),
    (New-Object System.Drawing.Rectangle ($primary.X - $desk.X), ($primary.Y - $desk.Y), $primary.Width, $primary.Height),
    [System.Drawing.GraphicsUnit]::Pixel)
$g.Dispose(); $whole.Dispose()
$part.Save($out, [System.Drawing.Imaging.ImageFormat]::Png)
$part.Dispose()
Remove-Item $still

Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.System.UserProfile.LockScreen, Windows.System.UserProfile, ContentType = WindowsRuntime]
$asTask = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
    $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1
}
$operation = $asTask | Where-Object { $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' }
$action = $asTask | Where-Object { $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncAction' }
$open = $operation.MakeGenericMethod([Windows.Storage.StorageFile]).Invoke(
    $null, @([Windows.Storage.StorageFile]::GetFileFromPathAsync($out)))
$open.Wait()
$action.Invoke($null, @([Windows.System.UserProfile.LockScreen]::SetImageFileAsync($open.Result))).Wait()
