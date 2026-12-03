"""Edge on this PC for the sky checks (psnr-check.py): headless runs that dump the DOM or shoot a still, and
live pages on a desktop of their own for the GPU load, never on the owner's screen or taskbar.
"""

import base64
import shutil
import subprocess
from pathlib import Path

import numpy as np
from PIL import Image

EDGE = "/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
WIN_DIR, DIR = r"C:\Android\tmp\fleet570-psnr", Path("/mnt/c/Android/tmp/fleet570-psnr")
W, H = 3840, 2160


def stop_edge():
    kill = (
        "Get-CimInstance Win32_Process -Filter \"Name='msedge.exe'\" | Where-Object { $_.CommandLine -match "
        "'fleet570-psnr' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }"
    )
    subprocess.run(
        ["powershell.exe", "-NoProfile", "-Command", kill],
        check=False,
        capture_output=True,
        stdin=subprocess.DEVNULL,
    )


def edge(url, name, mode):
    """One headless Edge run with the GPU on: --dump-dom output, or the screenshot as an RGB array."""
    profile = DIR / f"profile-{name}"
    shutil.rmtree(profile, ignore_errors=True)
    shot = DIR / f"{name}.png"
    shot.unlink(missing_ok=True)
    args = [
        EDGE,
        "--headless=new",
        "--hide-scrollbars",
        "--force-device-scale-factor=1",
        "--no-first-run",
        "--ignore-gpu-blocklist",
        f"--window-size={W},{H}",
        f"--user-data-dir={WIN_DIR}\\profile-{name}",
    ]
    if mode == "dom":
        args += ["--dump-dom", url]
    else:
        args += [
            "--virtual-time-budget=45000",
            f"--screenshot={WIN_DIR}\\{name}.png",
            url,
        ]
    try:
        out = subprocess.run(
            args,
            check=False,
            capture_output=True,
            text=True,
            timeout=120,
            stdin=subprocess.DEVNULL,
        ).stdout
    except subprocess.TimeoutExpired:
        stop_edge()
        out = ""
    shutil.rmtree(profile, ignore_errors=True)
    if mode == "dom":
        return out
    if not shot.exists():
        return None
    a = np.asarray(Image.open(shot).convert("RGB"))
    shot.unlink()
    return a


# A live page on a desktop of its own (CreateDesktop): headless Edge runs the frames but its GPU work does not show
# in the counter, and a headed window on the owner's desktop shows on the taskbar. Then the 3D engine load of its
# gpu-process: the sum over its engines, the median of 10 samples of 2 s after 20 s to settle; each sample also counts the Edge
# windows of this run on the owner's desktop, which must stay 0.
GPU_RUN = r"""
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class HiddenDesktop {
  [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
  public struct Startup { public int cb; public string reserved, desktop, title; public int x, y, w, h, cw, ch, fill, flags;
    public short show, reserved2; public IntPtr reserved3, input, output, error; }
  [StructLayout(LayoutKind.Sequential)] public struct Info { public IntPtr process, thread; public int pid, tid; }
  [DllImport("user32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
  static extern IntPtr CreateDesktop(string name, IntPtr device, IntPtr mode, int flags, uint access, IntPtr security);
  [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
  static extern bool CreateProcess(string app, string cmd, IntPtr pa, IntPtr ta, bool inherit, int flags, IntPtr env,
    string dir, ref Startup si, out Info pi);
  public static void Run(string name, string cmd) {
    if (CreateDesktop(name, IntPtr.Zero, IntPtr.Zero, 0, 0x10000000u, IntPtr.Zero) == IntPtr.Zero)
      throw new System.ComponentModel.Win32Exception();
    var si = new Startup(); si.cb = Marshal.SizeOf(si); si.desktop = name;
    Info pi;
    if (!CreateProcess(null, cmd, IntPtr.Zero, IntPtr.Zero, false, 0, IntPtr.Zero, null, ref si, out pi))
      throw new System.ComponentModel.Win32Exception();
  }
}
'@
[HiddenDesktop]::Run('fleet570', '{cmd}')
$mine = { Get-CimInstance Win32_Process -Filter "Name='msedge.exe'" | Where-Object { $_.CommandLine -match 'profile-{name}' } }
Start-Sleep -Seconds {settle}
$p = (& $mine | Where-Object { $_.CommandLine -match 'type=gpu-process' }).ProcessId
$shown = 0
$s = 1..{samples} | ForEach-Object {
  $shown += @(& $mine | ForEach-Object { Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue } |
    Where-Object { $_.MainWindowHandle -ne 0 }).Count
  ((Get-Counter "\GPU Engine(pid_$($p)_*engtype_3D)\Utilization Percentage" -SampleInterval 2 -MaxSamples 1).CounterSamples |
    Measure-Object CookedValue -Sum).Sum
}
'{0:N2} {1:N2} {2}' -f ($s | Sort-Object)[[int][math]::Floor($s.Count / 2)], ($s | Measure-Object -Maximum).Maximum, $shown
"""


def gpu_load(url, name, width, settle=20, samples=10):
    """Median and peak 3D % of a live page on the hidden desktop, and how many of its windows showed."""
    profile = DIR / f"profile-{name}"
    shutil.rmtree(profile, ignore_errors=True)
    args = [
        EDGE.replace("/mnt/c", "C:").replace("/", "\\"),
        "--no-first-run",
        "--ignore-gpu-blocklist",
        "--disable-backgrounding-occluded-windows",
        "--disable-renderer-backgrounding",
        "--window-position=0,0",
        "--force-device-scale-factor=1",
        f"--window-size={width},{H}",
        f"--user-data-dir={WIN_DIR}\\profile-{name}",
        f"--app={url}",
    ]
    script = (
        GPU_RUN.replace("{cmd}", subprocess.list2cmdline(args).replace("'", "''"))
        .replace("{name}", name)
        .replace("{settle}", str(settle))
        .replace("{samples}", str(samples))
    )
    try:
        out = subprocess.run(
            [
                "powershell.exe",
                "-NoProfile",
                "-EncodedCommand",
                base64.b64encode(script.encode("utf-16-le")).decode(),
            ],
            check=False,
            capture_output=True,
            text=True,
            stdin=subprocess.DEVNULL,
        ).stdout.split()
    finally:
        stop_edge()
        shutil.rmtree(profile, ignore_errors=True)
    return [float(v.replace(",", "")) for v in out[:3]] if len(out) >= 3 else None
