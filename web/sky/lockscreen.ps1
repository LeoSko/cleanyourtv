# Makes the live sky (FLEET-332) the Windows lock-screen picture. Windows shows no live content on the lock
# screen, so this renders one still of the hosted page in headless Edge and sets it as the lock picture;
# install-lively.ps1 runs it every 15 minutes, so the lock screen shows the sky of the last quarter hour.
#   powershell -ExecutionPolicy Bypass -File lockscreen.ps1 -Url <hosted page url>
param([Parameter(Mandatory = $true)][string]$Url)
$edge = Join-Path ${env:ProgramFiles(x86)} 'Microsoft\Edge\Application\msedge.exe'
# Windows keeps using a lock picture by path, so a new still goes to the other of two files.
$a = Join-Path $PSScriptRoot 'lock-a.png'
$b = Join-Path $PSScriptRoot 'lock-b.png'
$out = if ((Test-Path $a) -and (-not (Test-Path $b) -or (Get-Item $a).LastWriteTime -gt (Get-Item $b).LastWriteTime)) { $b } else { $a }
Remove-Item $out -ErrorAction SilentlyContinue
& $edge --headless=new --disable-gpu --hide-scrollbars --window-size=3840,2160 --virtual-time-budget=20000 `
    "--user-data-dir=$(Join-Path $env:TEMP 'live-sky-lock')" "--screenshot=$out" $Url 2>&1 | Out-Null
# Edge logs to stderr, which Stop would turn into an error, so Stop starts here. Without --disable-gpu a
# 2 GB card (work PC) gives a black 4K still.
$ErrorActionPreference = 'Stop'
if (-not (Test-Path $out) -or (Get-Item $out).Length -lt 100KB) { throw "no still from $edge" }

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
