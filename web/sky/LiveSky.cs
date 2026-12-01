// The live sky as the Windows screensaver (FLEET-612): one borderless window over every screen that opens the same
// sky page as the Lively wallpaper, in a fixed WebView2 profile, so its pack files come from the cache and are
// downloaded once. Lively's own screensaver opens a new temporary profile on each start and downloads the pack again.
// The page URL is the one in the Lively stub (install-lively.ps1). The profile is the wallpaper's own when WebView2
// lets this process share it, else one fixed profile of the screensaver's. Any key, click or mouse move ends it;
// Windows then locks the PC if its policy asks for a password on resume.
//   LiveSky.scr /s   run;   /p <hwnd>   no preview;   /c or none   a note
// install-lively.ps1 builds it with the .NET Framework csc and the WebView2 SDK's net462 assemblies.
using System;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

static class LiveSky
{
    // A mouse that settles after the screen goes dark, or the page's own start, is no wake.
    const int GraceMs = 1500;

    [StructLayout(LayoutKind.Sequential)]
    struct LastInput { public uint Size; public uint Time; }

    [DllImport("user32.dll")]
    static extern bool GetLastInputInfo(ref LastInput info);

    static uint LastInputTime()
    {
        var info = new LastInput { Size = (uint)Marshal.SizeOf(typeof(LastInput)) };
        GetLastInputInfo(ref info);
        return info.Time;
    }

    static string Local(params string[] parts)
    {
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), Path.Combine(parts));
    }

    [STAThread]
    static void Main(string[] args)
    {
        string mode = args.Length > 0 ? args[0].ToLowerInvariant() : "/c";
        if (mode.StartsWith("/p")) return;
        if (!mode.StartsWith("/s"))
        {
            MessageBox.Show("The live sky screensaver has no settings: it shows the Lively wallpaper's sky page.", "Live sky");
            return;
        }
        string stub = File.ReadAllText(Local("Lively Wallpaper", "Library", "wallpapers", "live-sky", "index.html"));
        string url = Regex.Match(stub, @"location\.replace\('([^']+)'\)").Groups[1].Value;
        Application.EnableVisualStyles();
        var form = new Form
        {
            FormBorderStyle = FormBorderStyle.None,
            StartPosition = FormStartPosition.Manual,
            Bounds = SystemInformation.VirtualScreen,
            TopMost = true,
            ShowInTaskbar = false,
            BackColor = Color.Black,
        };
        var view = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.Black };
        form.Controls.Add(view);
        form.Shown += async (sender, e) =>
        {
            Cursor.Hide();
            bool shared = true;
            try
            {
                var env = await CoreWebView2Environment.CreateAsync(null, Local("Lively Wallpaper", "WebView2", "Lively.Player.WebView2", "Span"));
                await view.EnsureCoreWebView2Async(env);
            }
            catch (Exception)
            {
                shared = false;
            }
            if (!shared)
            {
                // The wallpaper's player runs with other browser options: WebView2 does not share its profile then.
                view.Dispose();
                view = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.Black };
                form.Controls.Add(view);
                var own = await CoreWebView2Environment.CreateAsync(null, Local("LiveSky", "saver-profile"));
                await view.EnsureCoreWebView2Async(own);
            }
            view.CoreWebView2.Navigate(url);
        };
        int launched = Environment.TickCount;
        uint seen = LastInputTime();
        var timer = new Timer { Interval = 100 };
        timer.Tick += (sender, e) =>
        {
            uint last = LastInputTime();
            if (Environment.TickCount - launched < GraceMs) seen = last;
            else if (last != seen) form.Close();
        };
        timer.Start();
        Application.Run(form);
    }
}
