// The live sky as the Windows screensaver (FLEET-612): one borderless window over every screen that opens the same
// sky page as the Lively wallpaper, in a fixed WebView2 profile, so its pack files come from the cache and are
// downloaded once. Lively's own screensaver opens a new temporary profile on each start and downloads the pack again.
// The page URL is the one in the Lively stub (install-lively.ps1). The profile is the wallpaper's own when WebView2
// lets this process share it, else one fixed profile of the screensaver's. Any key, click or mouse move ends it;
// Windows then locks the PC if its policy asks for a password on resume.
//   LiveSky.scr /s   run;   /p <hwnd>   no preview;   /c or none   a note
//   LiveSky.scr /still <png>   no window on screen: a PNG of the page at the size of the whole desktop, for the lock
//   screen (lockscreen.ps1), from the same profile, so the lock picture downloads no pack of its own (FLEET-612)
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

    // The wallpaper's own profile when WebView2 lets this process share it, else one fixed profile of ours: the
    // wallpaper's player runs with other browser options at times, and WebView2 does not share its profile then.
    static async System.Threading.Tasks.Task<WebView2> Attach(Form form)
    {
        var view = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.Black };
        form.Controls.Add(view);
        try
        {
            var env = await CoreWebView2Environment.CreateAsync(null, Local("Lively Wallpaper", "WebView2", "Lively.Player.WebView2", "Span"));
            await view.EnsureCoreWebView2Async(env);
            return view;
        }
        catch (Exception)
        {
            view.Dispose();
        }
        view = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.Black };
        form.Controls.Add(view);
        var own = await CoreWebView2Environment.CreateAsync(null, Local("LiveSky", "saver-profile"));
        await view.EnsureCoreWebView2Async(own);
        return view;
    }

    // The still: the page drawn off screen at the desktop's size, captured after DrawMs. Exit code 0 with a PNG.
    const int DrawMs = 25000;
    const int StillLimitMs = 60000;

    static int Still(string url, string png)
    {
        var desk = SystemInformation.VirtualScreen;
        var form = new Form
        {
            FormBorderStyle = FormBorderStyle.None,
            StartPosition = FormStartPosition.Manual,
            Bounds = new Rectangle(-32000, -32000, desk.Width, desk.Height),
            ShowInTaskbar = false,
            BackColor = Color.Black,
        };
        int code = 1;
        form.Shown += async (sender, e) =>
        {
            try
            {
                var view = await Attach(form);
                view.CoreWebView2.Navigate(url);
                await System.Threading.Tasks.Task.Delay(DrawMs);
                using (var file = File.Create(png))
                {
                    await view.CoreWebView2.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png, file);
                }
                code = 0;
            }
            catch (Exception ex)
            {
                File.WriteAllText(png + ".err", ex.ToString());
            }
            finally
            {
                form.Close();
            }
        };
        var limit = new Timer { Interval = StillLimitMs };
        limit.Tick += (sender, e) => form.Close();
        limit.Start();
        Application.Run(form);
        return code;
    }

    [STAThread]
    static int Main(string[] args)
    {
        string mode = args.Length > 0 ? args[0].ToLowerInvariant() : "/c";
        if (mode.StartsWith("/p")) return 0;
        string stub = File.ReadAllText(Local("Lively Wallpaper", "Library", "wallpapers", "live-sky", "index.html"));
        string url = Regex.Match(stub, @"location\.replace\('([^']+)'\)").Groups[1].Value;
        if (mode == "/still" && args.Length > 1) return Still(url, args[1]);
        if (!mode.StartsWith("/s"))
        {
            MessageBox.Show("The live sky screensaver has no settings: it shows the Lively wallpaper's sky page.", "Live sky");
            return 0;
        }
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
        form.Shown += async (sender, e) =>
        {
            Cursor.Hide();
            var view = await Attach(form);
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
        return 0;
    }
}
