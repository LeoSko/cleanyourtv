# Keeps the live sky (FLEET-332) drawing. Lively pauses a wallpaper by suspending its WebView2 GPU process,
# and sometimes it never resumes it: the page still runs and polls, but nothing reaches the screen, so the
# desktop shows black or the Windows picture (FLEET-379). install-lively.ps1 turns off every pause rule, so
# while the session is unlocked a suspended GPU process is always this fault. Two such checks in a row
# (install-lively.ps1 runs this every 2 minutes) set the wallpaper again with set.ps1 -Force.
# It also ends the GPU processes that Lively leaves behind when it replaces a player.
$ErrorActionPreference = 'Stop'
$flag = Join-Path $env:TEMP 'live-sky-suspended'
$views = @(Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" |
    Where-Object { $_.CommandLine -match 'webview-exe-name=Lively' })
$alive = @(Get-Process -Id ($views.ProcessId + @(Get-Process Lively.Player.WebView2 -ErrorAction SilentlyContinue).Id) `
    -ErrorAction SilentlyContinue).Id
$gpus = @($views | Where-Object { $_.CommandLine -match '--type=gpu-process' })
foreach ($orphan in $gpus | Where-Object { $alive -notcontains $_.ParentProcessId }) {
    Stop-Process -Id $orphan.ProcessId -Force -ErrorAction SilentlyContinue
}
$current = $gpus | Where-Object { $alive -contains $_.ParentProcessId } | Select-Object -First 1
$locked = [bool](Get-Process LogonUI -ErrorAction SilentlyContinue)
$stuck = $false
if ($current -and -not $locked) {
    $threads = (Get-Process -Id $current.ProcessId).Threads
    $stuck = @($threads | Where-Object { $_.WaitReason -eq 'Suspended' }).Count -ge $threads.Count - 1
}
if (-not $stuck) {
    Remove-Item $flag -ErrorAction SilentlyContinue
} elseif (-not (Test-Path $flag)) {
    New-Item -ItemType File $flag | Out-Null
} else {
    Remove-Item $flag
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'set.ps1') -Force
}
