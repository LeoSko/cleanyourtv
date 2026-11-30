# The screens the live sky goes on (FLEET-570): every active display but those of a virtual display adapter
# (Sunshine's SudoMaker, Parsec, an IddSample driver), which nobody looks at. Lively spans one picture over
# every display, also a virtual one that Sunshine adds for a stream: then the page draws a third, unseen screen.
# Dot-source it: it defines Get-SkyScreens.
Add-Type -Namespace LiveSky -Name Displays -MemberDefinition @'
[System.Runtime.InteropServices.StructLayout(System.Runtime.InteropServices.LayoutKind.Sequential, CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
public struct Device {
    public int Size;
    [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 32)] public string Name;
    [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 128)] public string Adapter;
    public int Flags;
    [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 128)] public string Id;
    [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 128)] public string Key;
}
[System.Runtime.InteropServices.DllImport("user32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
public static extern bool EnumDisplayDevices(string device, int index, ref Device info, int flags);
'@ -ErrorAction SilentlyContinue

$virtualAdapters = 'SudoMaker|Parsec|IddSample|Virtual Display|usbmmidd|Amyuni|spacedesk'

# Active displays: @{ Number = n of \\.\DISPLAYn (Lively's screen id); Virtual = on a virtual adapter }.
function Get-SkyScreens {
    $screens = @()
    for ($i = 0; $i -lt 32; $i++) {
        $d = New-Object LiveSky.Displays+Device
        $d.Size = [System.Runtime.InteropServices.Marshal]::SizeOf($d)
        if (-not [LiveSky.Displays]::EnumDisplayDevices([NullString]::Value, $i, [ref]$d, 0)) { break }
        # 1: attached to the desktop. ($null would reach the API as "", not NULL.)
        if (($d.Flags -band 1) -eq 0) { continue }
        $screens += [pscustomobject]@{
            Number = [int]($d.Name -replace '\D', ''); Virtual = $d.Adapter -match $virtualAdapters; Adapter = $d.Adapter
        }
    }
    $screens
}
