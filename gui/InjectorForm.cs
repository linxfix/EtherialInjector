// Etherial injector — the main surface.
//
// The window is painted as one continuous sheet of glass: no child controls,
// no designer resources. The layout intentionally follows the reference (auth
// code, Telegram bot, /authorize command, licence, INJECT) while the inject
// action itself opens a second, full-window "reactor" scene.
//
// C# 5 / .NET Framework 4.x (in-box csc.exe).

using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Drawing.Text;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Etherial.Lic;

namespace Etherial.Gui
{
    internal static class Program
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [STAThread]
        private static void Main(string[] args)
        {
            bool preview = false;
            bool previewError = false;
            if (args != null)
            {
                for (int i = 0; i < args.Length; i++)
                {
                    if (string.Equals(args[i], "--preview", StringComparison.OrdinalIgnoreCase))
                        preview = true;
                    if (string.Equals(args[i], "--preview-error", StringComparison.OrdinalIgnoreCase))
                    {
                        preview = true;
                        previewError = true;
                    }
                }
            }

            try { SetProcessDPIAware(); }
            catch { }

            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
            Application.ThreadException += delegate(object sender, ThreadExceptionEventArgs e)
            {
                LogCrash(e.Exception);
            };
            AppDomain.CurrentDomain.UnhandledException += delegate(object sender, UnhandledExceptionEventArgs e)
            {
                LogCrash(e.ExceptionObject as Exception);
            };
            Application.Run(new InjectorForm(preview, previewError));
        }

        private static void LogCrash(Exception ex)
        {
            try
            {
                string dir = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "EtherialGost");
                Directory.CreateDirectory(dir);
                File.AppendAllText(Path.Combine(dir, "gui-crash.log"),
                    DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + Environment.NewLine +
                    (ex == null ? "unknown" : ex.ToString()) + Environment.NewLine +
                    new string('-', 70) + Environment.NewLine);
            }
            catch { }
        }
    }

    internal sealed partial class InjectorForm : Form, IFrame
    {
        // ------------------------------------------------------------- layout

        private const int W = 438;
        private const int H = 430;
        private const int Pad = 20;
        private const int Content = W - Pad * 2;
        private const int Radius = 9;

        private const int IdNone = 0;
        private const int IdClose = 1;
        private const int IdCodeCopy = 2;
        private const int IdBot = 3;
        private const int IdCmdCopy = 4;
        private const int IdLicense = 5;
        private const int IdInject = 6;
        private const int IdRetry = 7;
        private const int IdDismiss = 8;
        private const int IdCount = 9;

        [DllImport("user32.dll")]
        private static extern bool ReleaseCapture();

        [DllImport("user32.dll")]
        private static extern IntPtr SendMessage(IntPtr hWnd, int msg, IntPtr wParam, IntPtr lParam);

        private readonly Hit[] btns = new Hit[IdCount];
        private readonly bool previewMode;
        private readonly bool previewError;

        private Rectangle rClose, rPill;
        private Rectangle rCodeLabel, rCodeField, rCodeCopy;
        private Rectangle rBot, rCmdLabel, rCmdField, rCmdCopy;
        private Rectangle rLic, rInject, rStatus;
        private Rectangle rRetry, rDismiss;

        // ------------------------------------------------------------- assets

        private readonly Bitmap glowAccent;
        private readonly Bitmap glowWhite;
        private readonly Bitmap glowGood;
        private readonly Bitmap glowBad;
        private readonly TextureBrush gridBrush;
        private readonly ShaderField shader;
        private readonly List<Spark> dust = new List<Spark>();
        private float shaderClock;

        // -------------------------------------------------------------- state

        private LicenseClient lic;
        private bool licensing;
        private bool licensed;
        private bool busy;
        private bool injected;
        private bool probing;
        private bool previewStarted;

        private string code = "";
        private string plan = "";
        private string statusText = "ИНИЦИАЛИЗАЦИЯ";
        private string statusPrev = "";
        private Color statusColor = Pal.Dim;
        private float statusMix = 1f;
        private float statusPulse;
        private int lastPid;
        private int pressed = IdNone;
        private int hoverId = IdNone;

        // ---------------------------------------------------------- animation

        private float t;
        private float introT;
        private bool shown;
        private bool mouseInside;
        private float mouseX = W * 0.5f;
        private float mouseY = H * 0.35f;

        private float codeStarted = -10f;
        private float codeReveal = 1f;
        private float codeFlash;
        private float codeCheckAnim;
        private float cmdCheckAnim;
        private float licenseSuccess;
        private float licenseError;
        private float injectShake;
        private float successPulse;

        private bool closing;
        private bool closePosted;
        private bool allowClose;
        private float windowFade = 1f;

        // temporary instrumentation
        private long perfPaintTicks;
        private long perfWorstTicks;
        private long perfBgTicks;
        private long perfMainTicks;
        private long perfOverlayTicks;
        private int perfPaints;
        private long perfWindowStart = Stopwatch.GetTimestamp();

        private readonly System.Windows.Forms.Timer probeTimer;

        private sealed class Spark
        {
            public float X;
            public float Y;
            public float Vx;
            public float Vy;
            public float Size;
            public float Phase;
            public float Speed;
        }

        // ----------------------------------------------------------- lifetime

        public InjectorForm(bool preview, bool demoError)
        {
            previewMode = preview;
            previewError = demoError;

            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(W, H);
            MinimumSize = new Size(W, H);
            MaximumSize = new Size(W, H);
            AutoScaleMode = AutoScaleMode.None;
            BackColor = Pal.Bg;
            DoubleBuffered = true;
            Text = "Etherial";
            Font = Fonts.Status;
            KeyPreview = true;
            ShowInTaskbar = true;
            Opacity = 1.0;
            MaximizeBox = false;
            MinimizeBox = false;
            SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint |
                     ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw |
                     ControlStyles.Opaque, true);

            for (int i = 0; i < IdeCountSafe(); i++)
                btns[i] = new Hit();

            LayoutUi();

            glowAccent = Fx.Glow(256, Pal.AccentDeep, 95);
            glowWhite = Fx.Glow(256, Color.White, 62);
            glowGood = Fx.Glow(256, Pal.GoodDeep, 90);
            glowBad = Fx.Glow(256, Pal.BadDeep, 90);
            gridBrush = Fx.Grid(26, 13);
            shader = new ShaderField();
            shader.Render(0f);

            Random rnd = new Random(0xE7E71A);
            for (int i = 0; i < 34; i++)
            {
                Spark s = new Spark();
                s.X = (float)rnd.NextDouble() * W;
                s.Y = (float)rnd.NextDouble() * H;
                s.Vx = ((float)rnd.NextDouble() - 0.5f) * 3.2f;
                s.Vy = -2.2f - (float)rnd.NextDouble() * 7.0f;
                s.Size = 0.45f + (float)rnd.NextDouble() * 1.05f;
                s.Phase = (float)rnd.NextDouble() * 6.283f;
                s.Speed = 0.4f + (float)rnd.NextDouble() * 1.4f;
                dust.Add(s);
            }

            InitOverlay();

            Etherial.Stage1.LogSink = delegate(string line)
            {
                Post(delegate { OnStageLog(line); });
            };

            probeTimer = new System.Windows.Forms.Timer();
            probeTimer.Interval = 3000;
            probeTimer.Tick += delegate { Probe(); };

            Shown += delegate
            {
                shown = true;
                introT = 0f;
                Anim.Wake();
                if (previewMode)
                {
                    StartPreview();
                }
                else
                {
                    Probe();
                    StartLicense();
                }
            };

            MouseMove += OnMove;
            MouseDown += OnDown;
            MouseUp += OnUp;
            MouseLeave += OnLeave;
            MouseEnter += delegate { mouseInside = true; Anim.Wake(); };

            Anim.Add(this);

            try { Icon = MakeIcon(); }
            catch { }
        }

        private static int IdeCountSafe()
        {
            return IdCount;
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing)
            {
                probeTimer.Stop();
                probeTimer.Dispose();
                if (glowAccent != null) glowAccent.Dispose();
                if (glowWhite != null) glowWhite.Dispose();
                if (glowGood != null) glowGood.Dispose();
                if (glowBad != null) glowBad.Dispose();
                if (gridBrush != null) gridBrush.Dispose();
                if (shader != null) shader.Dispose();
            }
            base.Dispose(disposing);
        }

        private void LayoutUi()
        {
            // header
            rClose = new Rectangle(W - Pad - 24, 15, 24, 24);
            rPill = new Rectangle(rClose.X - 8 - 64, 16, 64, 22);

            // auth code
            rCodeLabel = new Rectangle(Pad, 80, Content, 15);
            rCodeField = new Rectangle(Pad, 99, Content, 54);
            rCodeCopy = new Rectangle(rCodeField.Right - 10 - 34, rCodeField.Y + 10, 34, 34);

            // telegram
            rBot = new Rectangle(Pad, 166, Content, 42);

            // command
            rCmdLabel = new Rectangle(Pad, 219, Content, 15);
            rCmdField = new Rectangle(Pad, 238, Content, 54);
            rCmdCopy = new Rectangle(rCmdField.Right - 10 - 34, rCmdField.Y + 10, 34, 34);

            // footer actions
            rLic = new Rectangle(Pad, 304, Content, 42);
            rInject = new Rectangle(Pad, 356, Content, 46);
            rStatus = new Rectangle(Pad, 411, Content, 13);

            // overlay error actions
            rRetry = new Rectangle(W / 2 - 108, 300, 104, 32);
            rDismiss = new Rectangle(W / 2 + 4, 300, 104, 32);

            Assign(IdClose, rClose);
            Assign(IdCodeCopy, rCodeCopy);
            Assign(IdBot, rBot);
            Assign(IdCmdCopy, rCmdCopy);
            Assign(IdLicense, rLic);
            Assign(IdInject, rInject);
            Assign(IdRetry, rRetry);
            Assign(IdDismiss, rDismiss);
        }

        private void Assign(int id, Rectangle r)
        {
            if (id > 0 && id < btns.Length) btns[id].R = r;
        }

        private static Icon MakeIcon()
        {
            using (Bitmap bmp = new Bitmap(32, 32, PixelFormat.Format32bppArgb))
            {
                using (Graphics g = Graphics.FromImage(bmp))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias;
                    using (GraphicsPath p = Gfx.Round(new RectangleF(1, 1, 30, 30), 8f))
                    using (LinearGradientBrush br = new LinearGradientBrush(
                        new Rectangle(0, 0, 32, 32), Color.FromArgb(0x18, 0x1C, 0x24),
                        Color.FromArgb(0x07, 0x08, 0x0B), LinearGradientMode.Vertical))
                    {
                        g.FillPath(br, p);
                        using (Pen pen = new Pen(Color.FromArgb(0x32, 0x37, 0x44)))
                            g.DrawPath(pen, p);
                    }
                    using (Pen pen = new Pen(Pal.Text, 2.2f))
                    {
                        pen.StartCap = LineCap.Round;
                        pen.EndCap = LineCap.Round;
                        g.DrawLine(pen, 11, 9, 21, 9);
                        g.DrawLine(pen, 11, 9, 11, 23);
                        g.DrawLine(pen, 11, 23, 21, 23);
                        g.DrawLine(pen, 11, 16, 19, 16);
                    }
                    using (SolidBrush b = new SolidBrush(Pal.Accent))
                        g.FillEllipse(b, 21.5f, 15f, 2.4f, 2.4f);
                }
                return Icon.FromHandle(bmp.GetHicon());
            }
        }

        protected override CreateParams CreateParams
        {
            get
            {
                CreateParams cp = base.CreateParams;
                cp.ClassStyle |= 0x20000; // CS_DROPSHADOW
                return cp;
            }
        }

        // --------------------------------------------------------------- clock

        public bool Frame(float dt)
        {
            t += dt;
            if (shown) introT += dt;

            if (closing)
            {
                windowFade = Math.Min(1f, windowFade + dt * 5.5f);
                if (windowFade >= 0.999f && !closePosted)
                {
                    closePosted = true;
                    allowClose = true;
                    try { BeginInvoke(new Action(Close)); }
                    catch { Close(); }
                }
            }
            else if (windowFade > 0f)
            {
                windowFade = Math.Max(0f, windowFade - dt * 4.8f);
            }

            for (int i = 1; i < btns.Length; i++)
            {
                Hit b = btns[i];
                bool can = b.Enabled && (hoverId == i);
                b.Hot = Gfx.Damp(b.Hot, can ? 1f : 0f, 15f, dt);
                b.Press = Gfx.Damp(b.Press, (b.Down && can) ? 1f : 0f, 22f, dt);
                if (b.Ripple > 0f) b.Ripple = Math.Max(0f, b.Ripple - dt / 0.62f);
                if (b.Shake > 0f) b.Shake = Math.Max(0f, b.Shake - dt * 2.1f);
            }

            if (codeReveal < 1f)
                codeReveal = Gfx.Clamp01((t - codeStarted) / 0.82f);
            if (codeFlash > 0f) codeFlash = Math.Max(0f, codeFlash - dt * 2.2f);
            if (codeCheckAnim > 0f) codeCheckAnim = Math.Max(0f, codeCheckAnim - dt / 1.15f);
            if (cmdCheckAnim > 0f) cmdCheckAnim = Math.Max(0f, cmdCheckAnim - dt / 1.15f);
            if (licenseError > 0f) licenseError = Math.Max(0f, licenseError - dt * 1.3f);
            if (injectShake > 0f) injectShake = Math.Max(0f, injectShake - dt * 2.6f);
            if (successPulse > 0f) successPulse = Math.Max(0f, successPulse - dt / 2.6f);
            statusPulse += dt;
            statusMix = Math.Min(1f, statusMix + dt / 0.26f);
            licenseSuccess = Math.Min(1f, licenseSuccess + dt / 0.4f);

            for (int i = 0; i < dust.Count; i++)
            {
                Spark s = dust[i];
                s.Y += s.Vy * dt;
                s.X += s.Vx * dt;
                if (s.Y < -8f)
                {
                    s.Y = H + 8f;
                    s.X = (float)Math.IEEERemainder(s.X * 1.7f, W);
                    if (s.X < 0f) s.X += W;
                }
                if (s.X < -8f) s.X = W + 8f;
                if (s.X > W + 8f) s.X = -8f;
            }

            shaderClock += dt;
            if (shaderClock >= 0.033f)
            {
                shader.Render(t);
                shaderClock = 0f;
            }

            UpdateOverlay(dt);
            return true;
        }

        // --------------------------------------------------------------- paint

        protected override void OnPaint(PaintEventArgs e)
        {
            long perfStart = Stopwatch.GetTimestamp();
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
            g.CompositingMode = CompositingMode.SourceOver;

            long perfA = Stopwatch.GetTimestamp();
            DrawBackground(g);
            long perfB = Stopwatch.GetTimestamp();
            DrawMain(g);
            long perfC = Stopwatch.GetTimestamp();
            if (ovT > 0.001f) DrawOverlay(g);
            long perfD = Stopwatch.GetTimestamp();
            DrawFrame(g);
            if (windowFade > 0.001f)
            {
                int a = (int)(255f * Gfx.Clamp01(windowFade));
                if (a > 0)
                {
                    using (SolidBrush b = new SolidBrush(Color.FromArgb(a, 0, 0, 0)))
                        g.FillRectangle(b, 0, 0, W, H);
                }
            }

            long perfEnd = Stopwatch.GetTimestamp();
            long elapsed = perfEnd - perfStart;
            perfPaintTicks += elapsed;
            perfWorstTicks = Math.Max(perfWorstTicks, elapsed);
            perfBgTicks += perfB - perfA;
            perfMainTicks += perfC - perfB;
            perfOverlayTicks += perfD - perfC;
            perfPaints++;
            long span = perfEnd - perfWindowStart;
            if (span >= Stopwatch.Frequency * 3L)
            {
                double avgMs = perfPaintTicks * 1000.0 / Stopwatch.Frequency / perfPaints;
                double fps = perfPaints * (double)Stopwatch.Frequency / span;
                double worstMs = perfWorstTicks * 1000.0 / Stopwatch.Frequency;
                try
                {
                    File.AppendAllText(Path.Combine(Path.GetTempPath(), "etherial-perf.txt"),
                        string.Format("fps={0:0.0} paintAvg={1:0.00}ms worst={2:0.00}ms bg={3:0.00} main={4:0.00} overlay={5:0.00}{6}",
                            fps, avgMs, worstMs,
                            perfBgTicks * 1000.0 / Stopwatch.Frequency / perfPaints,
                            perfMainTicks * 1000.0 / Stopwatch.Frequency / perfPaints,
                            perfOverlayTicks * 1000.0 / Stopwatch.Frequency / perfPaints,
                            Environment.NewLine));
                }
                catch { }
                perfPaintTicks = 0;
                perfWorstTicks = 0;
                perfBgTicks = 0;
                perfMainTicks = 0;
                perfOverlayTicks = 0;
                perfPaints = 0;
                perfWindowStart = perfEnd;
            }
        }

        // ---------------------------------------------------------- background

        private void DrawBackground(Graphics g)
        {
            // The low-res procedural field is the whole background. Keeping it
            // as one scaled image means no per-pixel work at paint time.
            InterpolationMode oldInterpolation = g.InterpolationMode;
            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
            g.DrawImage(shader.Bitmap, new Rectangle(0, 0, W, H));
            g.InterpolationMode = oldInterpolation;

            // A barely-there technical grid; the shader supplies the motion.
            GraphicsState gs = g.Save();
            float parX = mouseInside ? (mouseX - W * 0.5f) * 0.012f : 0f;
            float parY = mouseInside ? (mouseY - H * 0.5f) * 0.012f : 0f;
            g.TranslateTransform(parX + (t * 1.2f) % 26f, parY + (t * 0.8f) % 26f);
            g.FillRectangle(gridBrush, -40, -40, W + 80, H + 80);
            g.Restore(gs);

            using (SolidBrush sb = new SolidBrush(Gfx.A(Pal.Accent, 0.13f)))
            {
                for (int i = 0; i < dust.Count; i++)
                {
                    Spark s = dust[i];
                    float tw = 0.35f + 0.65f * Gfx.Pulse(t * s.Speed + s.Phase, 1.7f);
                    float size = s.Size * (0.7f + tw * 0.65f);
                    g.FillEllipse(sb, s.X - size, s.Y - size, size * 2f, size * 2f);
                }
            }

            // Slow ghost scan, intentionally almost invisible.
            float sy = ((t * 12f) % (H + 140f)) - 70f;
            using (LinearGradientBrush scan = new LinearGradientBrush(
                new RectangleF(0, sy - 12f, W, 24f),
                Color.FromArgb(0, Pal.Accent), Color.FromArgb(5, Pal.Accent), 90f))
            {
                ColorBlend blend = new ColorBlend(3);
                blend.Positions = new float[] { 0f, 0.5f, 1f };
                blend.Colors = new Color[]
                {
                    Color.FromArgb(0, Pal.Accent),
                    Color.FromArgb(7, Pal.Accent),
                    Color.FromArgb(0, Pal.Accent)
                };
                scan.InterpolationColors = blend;
                g.FillRectangle(scan, 0, sy - 12f, W, 24f);
            }

            if (mouseInside && ovT < 0.02f)
            {
                g.DrawImage(glowWhite, new Rectangle(
                    (int)(mouseX - 140f), (int)(mouseY - 140f), 280, 280));
            }

            using (LinearGradientBrush top = new LinearGradientBrush(
                new Rectangle(0, 0, W, 110), Color.FromArgb(90, 0, 0, 0), Color.Transparent, 90f))
                g.FillRectangle(top, 0, 0, W, 110);
            using (LinearGradientBrush bottom = new LinearGradientBrush(
                new Rectangle(0, H - 90, W, 90), Color.Transparent, Color.FromArgb(120, 0, 0, 0), 90f))
                g.FillRectangle(bottom, 0, H - 90, W, 90);
        }

        private void DrawMain(Graphics g)
        {
            float p = Intro(0.00f, 0.42f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 5f);
                DrawHeader(g, p);
                g.Restore(st);
            }

            p = Intro(0.10f, 0.42f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 7f);
                DrawSectionLabel(g, rCodeLabel, "КОД АВТОРИЗАЦИИ", p, code.Length > 0);
                DrawCodeField(g, p);
                g.Restore(st);
            }

            p = Intro(0.17f, 0.42f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 7f);
                DrawBotButton(g, p);
                g.Restore(st);
            }

            p = Intro(0.24f, 0.42f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 7f);
                DrawSectionLabel(g, rCmdLabel, "ОТПРАВЬТЕ КОМАНДУ БОТУ", p, code.Length > 0);
                DrawCmdField(g, p);
                g.Restore(st);
            }

            p = Intro(0.31f, 0.42f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 7f);
                DrawLicenseButton(g, p);
                g.Restore(st);
            }

            p = Intro(0.38f, 0.45f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 8f);
                DrawInjectButton(g, p);
                g.Restore(st);
            }

            p = Intro(0.46f, 0.4f);
            if (p > 0.001f)
            {
                GraphicsState st = g.Save();
                g.TranslateTransform(0f, (1f - p) * 5f);
                DrawStatus(g, p);
                g.Restore(st);
            }
        }

        private float Intro(float delay, float duration)
        {
            return Gfx.EaseOutCubic(Gfx.Clamp01((introT - delay) / duration));
        }

        // --------------------------------------------------------------- header

        private void DrawHeader(Graphics g, float a)
        {
            DrawLogo(g, a);

            float sp = Intro(0.28f, 0.34f) * a;
            if (sp > 0.001f)
            {
                Gfx.SpacedText(g, "DLC GHOST", Fonts.Sub, Gfx.A(Pal.Muted, sp),
                    Pad + 1f, 42f, 2);
            }

            float pp = Intro(0.30f, 0.34f) * a;
            if (pp > 0.001f)
            {
                RectangleF pr = new RectangleF(rPill.X, rPill.Y + (1f - pp) * 4f,
                    rPill.Width, rPill.Height);
                using (GraphicsPath path = Gfx.Round(pr, 6f))
                {
                    using (LinearGradientBrush b = new LinearGradientBrush(
                        pr, Gfx.A(Pal.PanelHi, 0.9f * pp), Gfx.A(Pal.PanelLow, 0.9f * pp), 90f))
                        g.FillPath(b, path);
                    using (Pen pen = new Pen(Gfx.A(Pal.Stroke, pp), 1f))
                        g.DrawPath(pen, path);
                }
                Gfx.SpacedCenter(g, "1.21.11", Fonts.Pill, Gfx.A(Pal.TextSoft, pp), pr, 0);
            }

            float cp = Intro(0.36f, 0.3f) * a;
            if (cp > 0.001f) DrawClose(g, cp);

            float rp = Intro(0.22f, 0.42f) * a;
            if (rp > 0.001f)
            {
                float width = Content * Gfx.EaseOutCubic(Gfx.Clamp01((introT - 0.22f) / 0.55f));
                using (LinearGradientBrush b = new LinearGradientBrush(
                    new RectangleF(Pad, 58f, Content, 2f),
                    Color.FromArgb(0, Pal.Stroke), Gfx.A(Pal.Stroke, rp), 0f))
                {
                    ColorBlend blend = new ColorBlend(3);
                    blend.Positions = new float[] { 0f, 0.45f, 1f };
                    blend.Colors = new Color[]
                    {
                        Color.FromArgb(0, Pal.Stroke),
                        Gfx.A(Pal.Stroke, rp),
                        Color.FromArgb(0, Pal.Stroke)
                    };
                    b.InterpolationColors = blend;
                    g.FillRectangle(b, Pad, 58.5f, width, 1f);
                }

                // moving glint along the separator
                float gx = -80f + ((t * 78f) % (W + 160f));
                RectangleF glint = new RectangleF(gx, 57.5f, 72f, 2f);
                using (LinearGradientBrush b = new LinearGradientBrush(
                    glint, Color.FromArgb(0, Pal.Accent), Color.FromArgb(0, Pal.Accent), 0f))
                {
                    ColorBlend blend = new ColorBlend(3);
                    blend.Positions = new float[] { 0f, 0.5f, 1f };
                    blend.Colors = new Color[]
                    {
                        Color.FromArgb(0, Pal.Accent),
                        Gfx.A(Pal.Accent, 0.24f * rp),
                        Color.FromArgb(0, Pal.Accent)
                    };
                    b.InterpolationColors = blend;
                    g.FillRectangle(b, glint);
                }
            }
        }

        private void DrawLogo(Graphics g, float a)
        {
            const string text = "ETHERIAL";
            float x = Pad;
            float baseY = 16.4f;
            float cycle = (t % 6.8f) / 6.8f;
            float band = -0.22f + cycle * 1.44f;

            for (int i = 0; i < text.Length; i++)
            {
                float cp = Gfx.EaseOutCubic(Gfx.Clamp01((introT - 0.03f - i * 0.033f) / 0.34f));
                float pos = i / (float)(text.Length - 1);
                float sheen = (float)Math.Exp(-Math.Pow((pos - band) / 0.11, 2.0)) * 0.62f;
                Color c = Gfx.Mix(Pal.Text, Color.White, sheen);
                c = Gfx.A(c, cp * a);
                if (cp > 0.001f)
                {
                    float y = baseY + (1f - cp) * 8f;
                    Gfx.Text(g, text[i].ToString(), Fonts.Logo, c, x, y);
                }
                x += Gfx.CharWidth(g, text[i], Fonts.Logo) + 1.35f;
            }

            float under = Intro(0.38f, 0.4f) * a;
            if (under > 0.001f)
                Gfx.Dot(g, Pad + 2.5f, 39.5f, 1.2f, Gfx.A(Pal.Accent, under * 0.8f));
        }

        private void DrawClose(Graphics g, float a)
        {
            Hit b = btns[IdClose];
            float ht = b.Hot;
            if (ht > 0.01f)
            {
                using (GraphicsPath p = Gfx.Round(b.R, 7f))
                using (SolidBrush br = new SolidBrush(Gfx.A(Color.FromArgb(0x2B, 0x15, 0x1B), ht * a)))
                    g.FillPath(br, p);
                using (GraphicsPath p = Gfx.Round(b.R, 7f))
                using (Pen pen = new Pen(Gfx.A(Color.FromArgb(0x5A, 0x2A, 0x35), ht * a), 1f))
                    g.DrawPath(pen, p);
            }

            Color c = Gfx.Mix(Pal.Dim, Pal.Bad, ht);
            using (Pen pen = new Pen(Gfx.A(c, a), 1.15f))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                float d = 7.2f;
                g.DrawLine(pen, b.R.X + d, b.R.Y + d, b.R.Right - d, b.R.Bottom - d);
                g.DrawLine(pen, b.R.Right - d, b.R.Y + d, b.R.X + d, b.R.Bottom - d);
            }
        }

        // ----------------------------------------------------------- sections

        private void DrawSectionLabel(Graphics g, Rectangle r, string text, float a, bool live)
        {
            float p = a;
            Gfx.SpacedText(g, text, Fonts.Label, Gfx.A(Pal.Dim, p), r.X + 1f, r.Y, 2);

            if (live)
            {
                float pulse = 0.4f + 0.6f * Gfx.Pulse(t, 2.1f);
                float w = Gfx.SpacedWidth(g, text, Fonts.Label, 2);
                Gfx.Dot(g, r.X + 11f + w, r.Y + 6f, 1.4f, Gfx.A(Pal.Accent, p * pulse));
            }
        }

        private void DrawCodeField(Graphics g, float a)
        {
            bool hot = mouseInside && rCodeField.Contains((int)mouseX, (int)mouseY);
            DrawFieldBase(g, rCodeField, a, hot, codeFlash);

            if (code.Length == 0)
            {
                if (licensed)
                {
                    string s = "ПРИВЯЗАНО";
                    float h = Gfx.LineHeight(g, Fonts.CodeSm);
                    Gfx.SpacedText(g, s, Fonts.CodeSm, Gfx.A(Pal.Good, a * 0.92f),
                        rCodeField.X + 18f, rCodeField.Y + (rCodeField.Height - h) * 0.5f - 1f, 2);
                }
                else
                {
                    float h = Gfx.LineHeight(g, Fonts.Code);
                    Gfx.Text(g, "—", Fonts.Code, Gfx.A(Pal.Faint, a),
                        rCodeField.X + 19f, rCodeField.Y + (rCodeField.Height - h) * 0.5f - 3f);
                }
            }
            else
            {
                DrawScrambledCode(g, a);
            }

            float copy = codeCheckAnim;
            DrawCopyChip(g, rCodeCopy, IdCodeCopy, a, copy, code.Length > 0);
        }

        private void DrawScrambledCode(Graphics g, float a)
        {
            float h = Gfx.LineHeight(g, Fonts.Code);
            float y = rCodeField.Y + (rCodeField.Height - h) * 0.5f - 3.5f;
            float x = rCodeField.X + 18f;
            float tracking = 2.9f;
            const string glyphs = "0123456789ABCDEF";
            int seed = (int)(t * 24f);

            for (int i = 0; i < code.Length; i++)
            {
                float cp = Gfx.Clamp01((codeReveal - i * 0.055f) / 0.28f);
                string ch = code[i].ToString();
                Color c = Pal.Text;

                if (cp <= 0f)
                {
                    ch = glyphs[(seed + i * 7) % glyphs.Length].ToString();
                    c = Pal.AccentDeep;
                    cp = 0.35f;
                }
                else if (cp < 1f)
                {
                    c = Gfx.Mix(Pal.Accent, Pal.Text, cp);
                }

                Gfx.Text(g, ch, Fonts.Code, Gfx.A(c, a * Gfx.Clamp01(cp + 0.2f)), x, y);
                x += Gfx.CharWidth(g, code[i], Fonts.Code) + tracking;
            }

            if (codeReveal < 1f)
            {
                float bx = rCodeField.X + 16f + (rCodeField.Width - 70f) * codeReveal;
                GraphicsState st = g.Save();
                using (GraphicsPath clip = Gfx.Round(rCodeField, Radius))
                    g.SetClip(clip, CombineMode.Intersect);
                using (LinearGradientBrush beam = new LinearGradientBrush(
                    new RectangleF(bx - 24f, rCodeField.Y, 48f, rCodeField.Height),
                    Color.FromArgb(0, Pal.Accent), Color.FromArgb(0, Pal.Accent), 0f))
                {
                    ColorBlend blend = new ColorBlend(3);
                    blend.Positions = new float[] { 0f, 0.5f, 1f };
                    blend.Colors = new Color[]
                    {
                        Color.FromArgb(0, Pal.Accent),
                        Gfx.A(Pal.Accent, 0.17f * a),
                        Color.FromArgb(0, Pal.Accent)
                    };
                    beam.InterpolationColors = blend;
                    g.FillRectangle(beam, bx - 24f, rCodeField.Y, 48f, rCodeField.Height);
                }
                g.Restore(st);
            }
        }

        private void DrawCmdField(Graphics g, float a)
        {
            bool hot = mouseInside && rCmdField.Contains((int)mouseX, (int)mouseY);
            DrawFieldBase(g, rCmdField, a, hot, 0f);

            string cmd = code.Length > 0 ? "/authorize " + code : "/authorize —";
            Color c = code.Length > 0 ? Pal.TextSoft : Pal.Faint;
            float h = Gfx.LineHeight(g, Fonts.Cmd);
            float y = rCmdField.Y + (rCmdField.Height - h) * 0.5f - 2.5f;
            Gfx.Text(g, cmd, Fonts.Cmd, Gfx.A(c, a), rCmdField.X + 18f, y);

            DrawCopyChip(g, rCmdCopy, IdCmdCopy, a, cmdCheckAnim, code.Length > 0);
        }

        private void DrawFieldBase(Graphics g, Rectangle r, float a, bool hot, float flash)
        {
            float hotF = hot ? 1f : 0f;
            Color border = Gfx.Mix(Pal.Stroke, Pal.StrokeHi, hotF * 0.85f);
            if (flash > 0.01f) border = Gfx.Mix(border, Pal.Accent, flash * 0.8f);

            if (hot || flash > 0.01f)
            {
                using (GraphicsPath p = Gfx.Round(r, Radius))
                using (Pen glow = new Pen(Gfx.A(Pal.Accent, (0.055f * hotF + 0.09f * flash) * a), 4.5f))
                    g.DrawPath(glow, p);
            }

            RectangleF rr = new RectangleF(r.X + 0.5f, r.Y + 0.5f, r.Width - 1f, r.Height - 1f);
            using (GraphicsPath p = Gfx.Round(rr, Radius))
            using (LinearGradientBrush b = new LinearGradientBrush(
                new RectangleF(rr.X, rr.Y - 1f, rr.Width, rr.Height + 2f),
                Gfx.A(Pal.PanelTop, a), Gfx.A(Pal.PanelLow, a), 90f))
                g.FillPath(b, p);

            using (GraphicsPath p = Gfx.Round(rr, Radius))
            using (Pen pen = new Pen(Gfx.A(border, a), 1f))
            {
                pen.LineJoin = LineJoin.Round;
                g.DrawPath(pen, p);
            }

            using (Pen shine = new Pen(Gfx.A(Color.White, 0.035f * a), 1f))
                g.DrawLine(shine, r.X + 14f, r.Y + 1.2f, r.Right - 14f, r.Y + 1.2f);

            if (flash > 0.01f)
            {
                using (Pen accent = new Pen(Gfx.A(Pal.Accent, 0.5f * flash * a), 1f))
                    g.DrawLine(accent, r.X + 18f, r.Bottom - 1.2f,
                        r.X + 18f + (r.Width - 36f) * flash, r.Bottom - 1.2f);
            }
        }

        private void DrawCopyChip(Graphics g, Rectangle r, int id, float a, float check, bool visible)
        {
            if (!visible) return;
            Hit b = btns[id];
            float ht = b.Hot;

            if (ht > 0.01f)
            {
                using (GraphicsPath p = Gfx.Round(r, 7f))
                using (SolidBrush br = new SolidBrush(Gfx.A(Pal.PanelHi, ht * 0.9f * a)))
                    g.FillPath(br, p);
                using (GraphicsPath p = Gfx.Round(r, 7f))
                using (Pen pen = new Pen(Gfx.A(Pal.Stroke, ht * a), 1f))
                    g.DrawPath(pen, p);
            }

            Color c = Gfx.Mix(Pal.Muted, Pal.Text, ht);
            if (check > 0f) c = Gfx.Mix(c, Pal.Good, check);

            GraphicsState st = g.Save();
            g.TranslateTransform(r.X + r.Width * 0.5f, r.Y + r.Height * 0.5f);
            float scale = 1f + check * 0.12f;
            g.ScaleTransform(scale, scale);

            if (check < 0.98f)
            {
                using (Pen pen = new Pen(Gfx.A(c, a * (1f - check)), 1.15f))
                {
                    pen.LineJoin = LineJoin.Round;
                    g.DrawRectangle(pen, -4.5f, -5.5f, 7.2f, 8.4f);
                    g.DrawRectangle(pen, -1.5f, -2.6f, 7.2f, 8.4f);
                }
            }
            if (check > 0.02f)
            {
                using (Pen pen = new Pen(Gfx.A(Pal.Good, a * check), 1.6f))
                {
                    pen.StartCap = LineCap.Round;
                    pen.EndCap = LineCap.Round;
                    pen.LineJoin = LineJoin.Round;
                    g.DrawLines(pen, new PointF[]
                    {
                        new PointF(-5.2f, 0.2f),
                        new PointF(-1.8f, 3.8f),
                        new PointF(5.6f, -4.6f)
                    });
                }
            }
            g.Restore(st);

            if (b.Ripple > 0f)
                Gfx.Ripple(g, r, 7f, 1f - b.Ripple, b.RippleAt, Pal.Accent);
        }

        private void DrawBotButton(Graphics g, float a)
        {
            Hit b = btns[IdBot];
            float ht = b.Hot;
            Rectangle rr = b.R;

            if (ht > 0.01f)
            {
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (Pen glow = new Pen(Gfx.A(Pal.Accent, ht * 0.055f * a), 5f))
                    g.DrawPath(glow, p);
            }

            using (GraphicsPath p = Gfx.Round(rr, Radius))
            using (LinearGradientBrush br = new LinearGradientBrush(
                new RectangleF(rr.X, rr.Y - 1f, rr.Width, rr.Height + 2f),
                Gfx.A(Gfx.Mix(Pal.PanelTop, Pal.PanelHi, ht * 0.7f), a),
                Gfx.A(Pal.PanelLow, a), 90f))
                g.FillPath(br, p);

            using (GraphicsPath p = Gfx.Round(rr, Radius))
            using (Pen pen = new Pen(Gfx.A(Gfx.Mix(Pal.Stroke, Pal.StrokeHi, ht), a), 1f))
                g.DrawPath(pen, p);

            if (ht > 0.01f)
                Gfx.Shine(g, rr, Radius, (t * 0.62f) % 1f, Pal.Accent, 0.045f * ht * a);

            float bob = (float)Math.Sin(t * 2.15f) * 0.7f;
            float cxp = rr.X + 28f + ht * 2.4f;
            float cyp = rr.Y + rr.Height * 0.5f - ht * 1.8f + bob;

            using (GraphicsPath plane = new GraphicsPath())
            {
                plane.AddPolygon(new PointF[]
                {
                    new PointF(cxp - 8.5f, cyp - 5.6f),
                    new PointF(cxp + 9.5f, cyp - 7.8f),
                    new PointF(cxp + 2.8f, cyp + 7.6f),
                    new PointF(cxp - 1.3f, cyp + 0.8f)
                });
                plane.CloseFigure();
                using (SolidBrush fill = new SolidBrush(Gfx.A(Gfx.Mix(Pal.PanelLow, Pal.Text, 0.1f + ht * 0.18f), a)))
                    g.FillPath(fill, plane);
                using (Pen pen = new Pen(Gfx.A(Gfx.Mix(Pal.Muted, Pal.Text, ht), a), 1.05f))
                {
                    pen.LineJoin = LineJoin.Round;
                    g.DrawPath(pen, plane);
                }
            }
            using (Pen fold = new Pen(Gfx.A(Gfx.Mix(Pal.Muted, Pal.Text, ht), a), 0.9f))
                g.DrawLine(fold, cxp - 1.3f, cyp + 0.8f, cxp + 9.5f, cyp - 7.8f);

            if (ht > 0.01f)
            {
                using (Pen speed = new Pen(Gfx.A(Pal.Accent, ht * 0.32f * a), 0.9f))
                {
                    speed.StartCap = LineCap.Round;
                    speed.EndCap = LineCap.Round;
                    g.DrawLine(speed, cxp - 15f, cyp - 3.2f, cxp - 11f, cyp - 3.2f);
                    g.DrawLine(speed, cxp - 17f, cyp + 1.6f, cxp - 12f, cyp + 1.6f);
                }
            }

            string handle = "@EtherialDlcGostbot";
            float h = Gfx.LineHeight(g, Fonts.Button);
            Gfx.Text(g, handle, Fonts.Button, Gfx.A(Gfx.Mix(Pal.TextSoft, Pal.Text, ht), a),
                rr.X + 48f, rr.Y + (rr.Height - h) * 0.5f);

            float aa = 0.12f + ht * 0.55f;
            using (Pen arrow = new Pen(Gfx.A(Pal.Accent, aa * a), 1f))
            {
                arrow.StartCap = LineCap.Round;
                arrow.EndCap = LineCap.Round;
                float ax = rr.Right - 24f;
                float ay = rr.Y + rr.Height * 0.5f;
                g.DrawLine(arrow, ax - 3f, ay + 2f, ax + 3f, ay - 4f);
                g.DrawLine(arrow, ax + 3f, ay - 4f, ax - 1.5f, ay - 4.4f);
                g.DrawLine(arrow, ax + 3f, ay - 4f, ax + 3.4f, ay + 0.5f);
            }

            if (b.Ripple > 0f)
                Gfx.Ripple(g, rr, Radius, 1f - b.Ripple, b.RippleAt, Pal.Accent);
        }

        // ------------------------------------------------------------- licence

        private void DrawLicenseButton(Graphics g, float a)
        {
            Hit b = btns[IdLicense];
            float ht = b.Hot;
            Rectangle rr = b.R;
            bool waiting = code.Length > 0 && !licensing && !licensed;

            if (licensed)
            {
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (LinearGradientBrush br = new LinearGradientBrush(
                    new RectangleF(rr.X, rr.Y - 1f, rr.Width, rr.Height + 2f),
                    Gfx.A(Color.FromArgb(0x0D, 0x1A, 0x16), a),
                    Gfx.A(Color.FromArgb(0x08, 0x0F, 0x0C), a), 90f))
                    g.FillPath(br, p);
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (Pen pen = new Pen(Gfx.A(Color.FromArgb(0x27, 0x4A, 0x3E), a), 1f))
                    g.DrawPath(pen, p);
            }
            else
            {
                if (ht > 0.01f || waiting)
                {
                    float glow = Math.Max(ht * 0.07f, waiting ? 0.025f + 0.025f * Gfx.Pulse(t, 2.4f) : 0f);
                    using (GraphicsPath p = Gfx.Round(rr, Radius))
                    using (Pen pen = new Pen(Gfx.A(Pal.Accent, glow * a), 4.5f))
                        g.DrawPath(pen, p);
                }

                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (LinearGradientBrush br = new LinearGradientBrush(
                    new RectangleF(rr.X, rr.Y - 1f, rr.Width, rr.Height + 2f),
                    Gfx.A(Gfx.Mix(Pal.PanelTop, Pal.PanelHi, ht), a),
                    Gfx.A(Pal.PanelLow, a), 90f))
                    g.FillPath(br, p);

                Color line = Gfx.Mix(Pal.Stroke, Pal.StrokeHi, ht);
                if (waiting) line = Gfx.Mix(line, Pal.AccentDim, 0.35f + 0.2f * Gfx.Pulse(t, 2.4f));
                if (licenseError > 0f) line = Gfx.Mix(line, Pal.Bad, licenseError * 0.65f);
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (Pen pen = new Pen(Gfx.A(line, a), 1f))
                    g.DrawPath(pen, p);
            }

            string label;
            Color textColor;
            if (licensed)
            {
                label = "ЛИЦЕНЗИЯ АКТИВНА";
                textColor = Gfx.Mix(Pal.Good, Pal.Text, 0.16f);
            }
            else if (licensing)
            {
                label = "ПРОВЕРКА ЛИЦЕНЗИИ";
                textColor = Pal.TextSoft;
            }
            else
            {
                label = "ПРОВЕРИТЬ ЛИЦЕНЗИЮ";
                textColor = Gfx.Mix(Pal.Muted, Pal.Text, ht);
            }

            float tw = Gfx.SpacedWidth(g, label, Fonts.Button, 2);
            float th = Gfx.LineHeight(g, Fonts.Button);
            float textY = rr.Y + (rr.Height - th) * 0.5f;
            float textX = rr.X + (rr.Width - tw) * 0.5f;

            if (licensed)
            {
                DrawCheck(g, textX - 15f, rr.Y + rr.Height * 0.5f, 7.2f,
                    Gfx.EaseOutCubic(licenseSuccess), Gfx.A(Pal.Good, a), 1.4f);
                textX += 1f;
            }
            else if (licensing)
            {
                DrawSpinner(g, textX - 14f, rr.Y + rr.Height * 0.5f, 5.2f,
                    Gfx.A(Pal.Accent, a), t, 1f);
                textX += 1f;
            }
            else if (waiting)
            {
                float p = 0.4f + 0.6f * Gfx.Pulse(t, 2.4f);
                Gfx.Dot(g, textX - 13f, rr.Y + rr.Height * 0.5f, 1.6f,
                    Gfx.A(Pal.Accent, a * p));
            }

            Gfx.SpacedText(g, label, Fonts.Button, Gfx.A(textColor, a), textX, textY, 2);

            if (licensing)
            {
                GraphicsState st = g.Save();
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                    g.SetClip(p, CombineMode.Intersect);
                float sweep = (t * 0.7f) % 1f;
                float x = rr.X - 90f + (rr.Width + 180f) * sweep;
                using (LinearGradientBrush br = new LinearGradientBrush(
                    new RectangleF(x, rr.Bottom - 2f, 90f, 2f),
                    Color.FromArgb(0, Pal.Accent), Color.FromArgb(0, Pal.Accent), 0f))
                {
                    ColorBlend blend = new ColorBlend(3);
                    blend.Positions = new float[] { 0f, 0.5f, 1f };
                    blend.Colors = new Color[]
                    {
                        Color.FromArgb(0, Pal.Accent),
                        Gfx.A(Pal.Accent, 0.7f * a),
                        Color.FromArgb(0, Pal.Accent)
                    };
                    br.InterpolationColors = blend;
                    g.FillRectangle(br, x, rr.Bottom - 2f, 90f, 1f);
                }
                g.Restore(st);
            }

            if (waiting)
            {
                float p = 0.5f + 0.5f * Gfx.Pulse(t, 2.4f);
                Gfx.Dot(g, rr.Right - 18f, rr.Y + rr.Height * 0.5f, 1.5f,
                    Gfx.A(Pal.Accent, a * 0.55f * p));
            }

            if (b.Ripple > 0f)
                Gfx.Ripple(g, rr, Radius, 1f - b.Ripple, b.RippleAt, Pal.Accent);
        }

        // -------------------------------------------------------------- inject

        private void DrawInjectButton(Graphics g, float a)
        {
            Hit b = btns[IdInject];
            float ht = b.Hot;
            bool ready = licensed && !busy && !injected;
            bool live = injected;

            float lift = ht * 1.1f - b.Press * 2.1f;
            float shake = injectShake > 0f
                ? (float)Math.Sin(t * 55f) * injectShake * 4.2f
                : 0f;

            GraphicsState st = g.Save();
            g.TranslateTransform(shake, -lift);
            Rectangle rr = b.R;

            if ((ready && ht > 0.01f) || live || successPulse > 0f)
            {
                float glow = Math.Max(ht * 0.10f, live ? 0.075f : 0f);
                glow = Math.Max(glow, successPulse * 0.12f);
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (Pen pen = new Pen(Gfx.A(live ? Pal.Good : Pal.Accent, glow * a), 7f))
                    g.DrawPath(pen, p);
            }

            if (ready || live)
            {
                using (GraphicsPath p = Gfx.Round(new RectangleF(rr.X + 1, rr.Y + 3, rr.Width - 2, rr.Height),
                    Radius + 1))
                using (SolidBrush shadow = new SolidBrush(Color.FromArgb((int)(70 * ht * a), 0, 0, 0)))
                    g.FillPath(shadow, p);
            }

            Color top;
            Color bottom;
            if (live)
            {
                top = Color.FromArgb(0x0E, 0x1B, 0x17);
                bottom = Color.FromArgb(0x08, 0x0F, 0x0D);
            }
            else if (ready)
            {
                top = Gfx.Mix(Color.FromArgb(0x0F, 0x15, 0x1C), Color.FromArgb(0x12, 0x1A, 0x23), ht);
                bottom = Color.FromArgb(0x0A, 0x0D, 0x12);
            }
            else
            {
                top = Color.FromArgb(0x0B, 0x0D, 0x11);
                bottom = Color.FromArgb(0x08, 0x09, 0x0D);
            }

            using (GraphicsPath p = Gfx.Round(rr, Radius))
            using (LinearGradientBrush br = new LinearGradientBrush(
                new RectangleF(rr.X, rr.Y - 1f, rr.Width, rr.Height + 2f),
                Gfx.A(top, a), Gfx.A(bottom, a), 90f))
                g.FillPath(br, p);

            if (ready)
            {
                // animated border gradient
                float phase = (t * 0.13f) % 1f;
                RectangleF box = new RectangleF(rr.X, rr.Y - 1f, rr.Width, rr.Height + 2f);
                using (LinearGradientBrush lb = new LinearGradientBrush(box,
                    Gfx.A(Pal.AccentDim, a), Gfx.A(Pal.StrokeHi, a), 0f))
                {
                    ColorBlend blend = new ColorBlend(5);
                    blend.Positions = new float[]
                    {
                        0f, Math.Max(0.01f, phase), Math.Min(0.99f, phase + 0.18f), 0.82f, 1f
                    };
                    blend.Colors = new Color[]
                    {
                        Gfx.A(Pal.AccentDim, a),
                        Gfx.A(Pal.Accent, a * 0.75f),
                        Gfx.A(Pal.StrokeHi, a),
                        Gfx.A(Pal.AccentDim, a),
                        Gfx.A(Pal.AccentDim, a)
                    };
                    lb.InterpolationColors = blend;
                    using (GraphicsPath p = Gfx.Round(rr, Radius))
                    using (Pen pen = new Pen(lb, 1.1f))
                        g.DrawPath(pen, p);
                }

                // a single light travelling the perimeter
                for (int i = 0; i < 3; i++)
                {
                    float pt = phase - i * 0.004f;
                    PointF dot = Gfx.RoundPoint(new RectangleF(rr.X, rr.Y, rr.Width, rr.Height), Radius, pt);
                    float al = (0.7f - i * 0.2f) * a;
                    Gfx.Dot(g, dot.X, dot.Y, 1.35f - i * 0.25f, Gfx.A(Pal.Accent, al));
                }
            }
            else
            {
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (Pen pen = new Pen(Gfx.A(live ? Color.FromArgb(0x27, 0x4A, 0x3E) : Pal.Stroke, a), 1f))
                    g.DrawPath(pen, p);
            }

            if (live)
            {
                using (GraphicsPath p = Gfx.Round(rr, Radius))
                using (Pen pen = new Pen(Gfx.A(Color.FromArgb(0x26, 0x4A, 0x3D), a), 1f))
                    g.DrawPath(pen, p);
            }

            if (ready && ht > 0.01f)
                Gfx.Shine(g, rr, Radius, (t * 0.5f) % 1f, Pal.Accent, 0.055f * ht * a);

            string label = live ? "ВЫГРУЗИТЬ" : "INJECT";
            int gaps = 2;
            float tw = Gfx.SpacedWidth(g, label, Fonts.Inject, gaps);
            float th = Gfx.LineHeight(g, Fonts.Inject);
            float textX = rr.X + (rr.Width - tw) * 0.5f;
            float textY = rr.Y + (rr.Height - th) * 0.5f;

            Color labelColor;
            if (live) labelColor = Gfx.Mix(Pal.Good, Pal.Text, ht * 0.25f);
            else if (ready) labelColor = Gfx.Mix(Pal.TextSoft, Pal.Text, ht);
            else labelColor = Pal.Dim;

            float iconX = textX - 18.5f;
            float iconY = rr.Y + rr.Height * 0.5f;
            if (!licensed)
            {
                DrawLock(g, iconX, iconY, Gfx.A(Pal.Dim, a));
            }
            else if (live)
            {
                DrawPower(g, iconX, iconY, Gfx.A(Gfx.Mix(Pal.Good, Pal.Text, ht * 0.4f), a));
            }
            else
            {
                DrawDownArrow(g, iconX, iconY + (float)Math.Sin(t * 2.8f) * 0.6f,
                    Gfx.A(Gfx.Mix(Pal.Muted, Pal.Text, ht), a));
            }

            Gfx.SpacedText(g, label, Fonts.Inject, Gfx.A(labelColor, a), textX, textY, gaps);

            // right-hand key cap / status
            string hint = live ? "LIVE" : "ENTER";
            float hintAlpha = live ? 0.9f : (ready ? 0.28f + ht * 0.45f : 0.12f);
            Color hintColor = live ? Pal.Good : Pal.Muted;
            RectangleF key = new RectangleF(rr.Right - 54f, rr.Y + rr.Height * 0.5f - 8.5f, 40f, 17f);
            using (GraphicsPath p = Gfx.Round(key, 5f))
            using (SolidBrush br = new SolidBrush(Gfx.A(Pal.PanelHi, a * (live ? 0.55f : 0.5f))))
                g.FillPath(br, p);
            using (GraphicsPath p = Gfx.Round(key, 5f))
            using (Pen pen = new Pen(Gfx.A(live ? Color.FromArgb(0x27, 0x4A, 0x3E) : Pal.Stroke, a * hintAlpha), 1f))
                g.DrawPath(pen, p);
            Gfx.SpacedCenter(g, hint, Fonts.Micro,
                Gfx.A(hintColor, a * (0.45f + hintAlpha * 0.55f)), key, 1);

            if (b.Ripple > 0f)
                Gfx.Ripple(g, rr, Radius, 1f - b.Ripple, b.RippleAt, live ? Pal.Good : Pal.Accent);

            g.Restore(st);
        }

        private static void DrawDownArrow(Graphics g, float cx, float cy, Color c)
        {
            using (Pen pen = new Pen(c, 1.25f))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                g.DrawLine(pen, cx, cy - 7f, cx, cy + 4.2f);
                g.DrawLine(pen, cx - 3.6f, cy + 0.6f, cx, cy + 4.2f);
                g.DrawLine(pen, cx + 3.6f, cy + 0.6f, cx, cy + 4.2f);
                g.DrawLine(pen, cx - 5.2f, cy + 7.2f, cx + 5.2f, cy + 7.2f);
            }
        }

        private static void DrawLock(Graphics g, float cx, float cy, Color c)
        {
            using (Pen pen = new Pen(c, 1.15f))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                g.DrawArc(pen, cx - 3.5f, cy - 6.8f, 7f, 7f, 180f, 180f);
                g.DrawRectangle(pen, cx - 4.5f, cy - 0.8f, 9f, 7.2f);
            }
        }

        private static void DrawPower(Graphics g, float cx, float cy, Color c)
        {
            using (Pen pen = new Pen(c, 1.3f))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                g.DrawArc(pen, cx - 5.2f, cy - 5.2f, 10.4f, 10.4f, -55f, 290f);
                g.DrawLine(pen, cx, cy - 6.5f, cx, cy - 0.5f);
            }
        }

        private void DrawSpinner(Graphics g, float cx, float cy, float radius, Color color,
                                 float time, float alpha)
        {
            for (int i = 0; i < 8; i++)
            {
                float ang = time * 2.6f + i * (float)Math.PI / 4f;
                float f = (i + 1) / 8f;
                float px = cx + (float)Math.Cos(ang) * radius;
                float py = cy + (float)Math.Sin(ang) * radius;
                Gfx.Dot(g, px, py, 0.9f + f * 0.45f,
                    Gfx.A(color, alpha * (0.12f + f * 0.88f)));
            }
        }

        private static void DrawCheck(Graphics g, float cx, float cy, float size,
                                      float progress, Color color, float width)
        {
            progress = Gfx.Clamp01(progress);
            if (progress <= 0f) return;
            PointF a = new PointF(cx - size * 0.62f, cy + size * 0.02f);
            PointF b = new PointF(cx - size * 0.12f, cy + size * 0.5f);
            PointF d = new PointF(cx + size * 0.72f, cy - size * 0.55f);

            using (Pen pen = new Pen(color, width))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                pen.LineJoin = LineJoin.Round;

                float len1 = Distance(a, b);
                float len2 = Distance(b, d);
                float total = len1 + len2;
                float draw = total * Gfx.EaseOutCubic(progress);

                if (draw <= len1)
                {
                    PointF p = Lerp(a, b, draw / len1);
                    g.DrawLine(pen, a, p);
                }
                else
                {
                    g.DrawLine(pen, a, b);
                    PointF p = Lerp(b, d, (draw - len1) / len2);
                    g.DrawLine(pen, b, p);
                }
            }
        }

        private static void DrawCross(Graphics g, float cx, float cy, float size,
                                      float progress, Color color, float width)
        {
            progress = Gfx.Clamp01(progress);
            if (progress <= 0f) return;
            using (Pen pen = new Pen(color, width))
            {
                pen.StartCap = LineCap.Round;
                pen.EndCap = LineCap.Round;
                float d = size * Gfx.EaseOutCubic(progress);
                g.DrawLine(pen, cx - d, cy - d, cx + d, cy + d);
                g.DrawLine(pen, cx + d, cy - d, cx - d, cy + d);
            }
        }

        private static float Distance(PointF a, PointF b)
        {
            float dx = a.X - b.X;
            float dy = a.Y - b.Y;
            return (float)Math.Sqrt(dx * dx + dy * dy);
        }

        private static PointF Lerp(PointF a, PointF b, float t)
        {
            return new PointF(a.X + (b.X - a.X) * t, a.Y + (b.Y - a.Y) * t);
        }

        // --------------------------------------------------------------- status

        private void DrawStatus(Graphics g, float a)
        {
            Color c = statusColor;
            float pulse = 0.45f + 0.55f * Gfx.Pulse(statusPulse, 2.2f);
            bool active = busy || licensing;
            float dotA = active ? pulse : 0.82f;
            Gfx.Dot(g, rStatus.X + 2.5f, rStatus.Y + 6.5f, 2.0f, Gfx.A(c, a * dotA));
            if (active || injected)
            {
                float ring = active ? (0.5f + 0.5f * Gfx.Pulse(t * 1.9f, 2f)) : 0.35f;
                using (Pen pen = new Pen(Gfx.A(c, a * (0.18f + ring * 0.22f)), 0.9f))
                    g.DrawEllipse(pen, rStatus.X - 1.5f, rStatus.Y + 2.5f, 8f, 8f);
            }

            string text = statusText;
            float th = Gfx.LineHeight(g, Fonts.Status);
            float ty = rStatus.Y + (rStatus.Height - th) * 0.5f;
            if (statusMix < 0.999f && statusPrev.Length > 0)
            {
                Gfx.SpacedText(g, statusPrev, Fonts.Status, Gfx.A(c, a * (1f - statusMix)),
                    rStatus.X + 10f, ty - 4.5f * statusMix, 1);
            }
            Gfx.SpacedText(g, text, Fonts.Status, Gfx.A(c, a * statusMix),
                rStatus.X + 10f, ty + 4.5f * (1f - statusMix), 1);

            string right = injected ? "MOD ACTIVE" : lastPid > 0 ? "PID " + lastPid : "LOCAL";
            Color rc = injected ? Pal.Good : Pal.Dim;
            Gfx.SpacedRight(g, right, Fonts.Micro, Gfx.A(rc, a * 0.8f),
                rStatus.Right - 1f, rStatus.Y + 3.5f, 1);
        }

        private void SetStatus(string text, Color color)
        {
            if (text == null) text = "";
            text = text.ToUpperInvariant();
            if (text == statusText)
            {
                statusColor = color;
                return;
            }
            statusPrev = statusText;
            statusText = text;
            statusColor = color;
            statusMix = 0f;
            statusPulse = 0f;
        }

        // ----------------------------------------------------------------- frame

        private void DrawFrame(Graphics g)
        {
            Color line = Pal.Stroke;
            if (successPulse > 0f) line = Gfx.Mix(line, Pal.Good, successPulse * 0.5f);
            using (GraphicsPath p = Gfx.Round(new RectangleF(0.5f, 0.5f, W - 1f, H - 1f), 12f))
            using (Pen pen = new Pen(Gfx.A(line, 0.95f), 1f))
                g.DrawPath(pen, p);

            if (successPulse > 0f)
            {
                using (GraphicsPath p = Gfx.Round(new RectangleF(1f, 1f, W - 2f, H - 2f), 12f))
                using (Pen pen = new Pen(Gfx.A(Pal.Good, successPulse * 0.22f), 4f))
                    g.DrawPath(pen, p);
            }

            // tiny corner brackets
            float al = 0.22f;
            using (Pen pen = new Pen(Gfx.A(Pal.Accent, al), 1f))
            {
                g.DrawLine(pen, 12f, 1.6f, 28f, 1.6f);
                g.DrawLine(pen, 1.6f, 12f, 1.6f, 28f);
                g.DrawLine(pen, W - 28f, H - 1.6f, W - 12f, H - 1.6f);
                g.DrawLine(pen, W - 1.6f, H - 28f, W - 1.6f, H - 12f);
            }
        }

        private static void DrawGlow(Graphics g, Image img, RectangleF dest, float alpha)
        {
            if (alpha <= 0.005f) return;
            using (ImageAttributes ia = new ImageAttributes())
            {
                ColorMatrix cm = new ColorMatrix();
                cm.Matrix33 = Gfx.Clamp01(alpha);
                ia.SetColorMatrix(cm, ColorMatrixFlag.Default, ColorAdjustType.Bitmap);
                g.DrawImage(img, Rectangle.Round(dest), 0, 0, img.Width, img.Height,
                    GraphicsUnit.Pixel, ia);
            }
        }

        // ----------------------------------------------------------------- input

        private int HitTest(Point p)
        {
            if (ovT > 0.62f)
            {
                if (ovMode == OvError && ovT > 0.9f)
                {
                    if (btns[IdRetry].R.Contains(p)) return IdRetry;
                    if (btns[IdDismiss].R.Contains(p)) return IdDismiss;
                }
                return IdNone;
            }

            if (btns[IdClose].R.Contains(p)) return IdClose;
            if (code.Length > 0 && btns[IdCodeCopy].R.Contains(p)) return IdCodeCopy;
            if (btns[IdBot].R.Contains(p)) return IdBot;
            if (code.Length > 0 && btns[IdCmdCopy].R.Contains(p)) return IdCmdCopy;
            if (btns[IdLicense].Enabled && btns[IdLicense].R.Contains(p)) return IdLicense;
            if (!busy && btns[IdInject].R.Contains(p)) return IdInject;
            return IdNone;
        }

        private void SetHover(int id)
        {
            if (id == hoverId) return;
            hoverId = id;
            Cursor = id == IdNone ? Cursors.Default : Cursors.Hand;
            Anim.Wake();
        }

        private void OnMove(object sender, MouseEventArgs e)
        {
            mouseInside = true;
            mouseX = e.X;
            mouseY = e.Y;
            SetHover(HitTest(e.Location));
            Anim.Wake();
        }

        private void OnLeave(object sender, EventArgs e)
        {
            mouseInside = false;
            SetHover(IdNone);
            Anim.Wake();
        }

        private void OnDown(object sender, MouseEventArgs e)
        {
            if (e.Button != MouseButtons.Left) return;

            int id = HitTest(e.Location);
            pressed = id;
            if (id != IdNone)
            {
                Hit b = btns[id];
                b.Down = true;
                b.RippleAt = e.Location;
                b.Ripple = 1f;
                Anim.Wake();
                return;
            }

            if (ovT > 0.02f) return;
            if (e.Y < 62)
            {
                ReleaseCapture();
                SendMessage(Handle, 0xA1, (IntPtr)2, IntPtr.Zero);
            }
        }

        private void OnUp(object sender, MouseEventArgs e)
        {
            int id = HitTest(e.Location);
            int was = pressed;
            pressed = IdNone;
            for (int i = 1; i < btns.Length; i++) btns[i].Down = false;

            if (was != IdNone && was == id) Activate(was);
            Anim.Wake();
        }

        private void Activate(int id)
        {
            switch (id)
            {
                case IdClose:
                    BeginClose();
                    break;
                case IdCodeCopy:
                    if (code.Length > 0)
                    {
                        PutClipboard(code);
                        codeCheckAnim = 1f;
                        SetStatus("КОД СКОПИРОВАН В БУФЕР", Pal.TextSoft);
                    }
                    break;
                case IdCmdCopy:
                    if (code.Length > 0)
                    {
                        PutClipboard("/authorize " + code);
                        cmdCheckAnim = 1f;
                        SetStatus("КОМАНДА СКОПИРОВАНА В БУФЕР", Pal.TextSoft);
                    }
                    break;
                case IdBot:
                    OpenBot();
                    break;
                case IdLicense:
                    StartLicense();
                    break;
                case IdInject:
                    if (injected)
                    {
                        BeginUnloadOverlay();
                    }
                    else if (!licensed)
                    {
                        injectShake = 1f;
                        SetStatus("СНАЧАЛА ПОДТВЕРДИТЕ ЛИЦЕНЗИЮ", Pal.Bad);
                        Anim.Wake();
                    }
                    else
                    {
                        BeginInjection(false);
                    }
                    break;
                case IdRetry:
                    BeginInjection(true);
                    break;
                case IdDismiss:
                    DismissErrorOverlay();
                    break;
            }
        }

        private void PutClipboard(string text)
        {
            try { Clipboard.SetText(text); }
            catch { }
        }

        private void OpenBot()
        {
            try
            {
                Process.Start(new ProcessStartInfo("https://t.me/EtherialDlcGostbot")
                { UseShellExecute = true });
            }
            catch { }
        }

        private void BeginClose()
        {
            if (closing) return;
            closing = true;
            Anim.Wake();
        }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
        {
            if (keyData == Keys.Escape)
            {
                if (ovMode == OvError) { DismissErrorOverlay(); return true; }
                if (ovMode == OvSuccess && ovT > 0.8f) { CloseSuccessOverlay(); return true; }
                if (ovT > 0.02f) return true;
                BeginClose();
                return true;
            }
            if (keyData == Keys.Enter)
            {
                if (ovMode == OvError) { BeginInjection(true); return true; }
                if (ovT > 0.02f) return true;
                if (!busy && licensed && !injected) BeginInjection(false);
                else if (!busy && injected) BeginUnloadOverlay();
                return true;
            }
            if (keyData == (Keys.Control | Keys.C) && code.Length > 0 && ovT < 0.02f)
            {
                PutClipboard(code);
                codeCheckAnim = 1f;
                SetStatus("КОД СКОПИРОВАН В БУФЕР", Pal.TextSoft);
                return true;
            }
            return base.ProcessCmdKey(ref msg, keyData);
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (!allowClose && e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true;
                BeginClose();
                return;
            }
            base.OnFormClosing(e);
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            if (WindowState == FormWindowState.Minimized) return;
            Region old = Region;
            using (GraphicsPath p = Gfx.Round(new RectangleF(0, 0, ClientSize.Width, ClientSize.Height), 12f))
                Region = new Region(p);
            if (old != null) old.Dispose();
        }

        // --------------------------------------------------------------- state

        private void Post(Action action)
        {
            try
            {
                if (IsHandleCreated && !IsDisposed) BeginInvoke(action);
            }
            catch { }
        }

        private bool CanCopyCode()
        {
            return code.Length > 0;
        }

        private void SetEnabled()
        {
            btns[IdInject].Enabled = !busy;
            btns[IdLicense].Enabled = !busy && !licensing && !licensed;
            btns[IdCodeCopy].Enabled = CanCopyCode();
            btns[IdCmdCopy].Enabled = CanCopyCode();
            btns[IdClose].Enabled = true;
            btns[IdRetry].Enabled = ovMode == OvError;
            btns[IdDismiss].Enabled = ovMode == OvError;
        }

        // ------------------------------------------------------------- licence

        private void StartLicense()
        {
            if (licensing || licensed) return;

            licensing = true;
            licensed = false;
            licenseSuccess = 0f;
            code = "";
            codeReveal = 1f;
            plan = "";
            SetStatus("ПРОВЕРКА ЛИЦЕНЗИИ...", Pal.AccentDeep);
            SetEnabled();
            Anim.Wake();

            lic = new LicenseClient();
            lic.CodeShown = delegate(string c) { Post(delegate { OnCode(c); }); };
            lic.Progress = delegate(string m)
            {
                Post(delegate
                {
                    if (m != null) SetStatus(m, Pal.AccentDeep);
                });
            };
            lic.Finished = delegate(bool ok, string m)
            {
                Post(delegate { OnLicenseDone(ok, m); });
            };

            Thread th = new Thread(delegate()
            {
                try { lic.Check(); }
                catch (Exception ex)
                {
                    Post(delegate { OnLicenseDone(false, "ОШИБКА ПРОВЕРКИ: " + ex.Message); });
                }
            });
            th.IsBackground = true;
            th.Name = "etherial-license";
            th.Start();
        }

        private void OnCode(string c)
        {
            if (string.IsNullOrEmpty(c))
            {
                code = "";
                codeReveal = 1f;
                SetEnabled();
                return;
            }

            code = c;
            codeStarted = t;
            codeReveal = 0f;
            codeFlash = 1f;
            SetStatus("КОД ПОЛУЧЕН · ОТПРАВЬТЕ ЕГО БОТУ", Pal.Accent);
            SetEnabled();
            Anim.Wake();
        }

        private void OnLicenseDone(bool ok, string message)
        {
            licensing = false;
            licensed = ok;

            if (ok)
            {
                plan = lic != null ? lic.Plan : "";
                licenseSuccess = 0f;
                string s = "ЛИЦЕНЗИЯ АКТИВНА";
                if (!string.IsNullOrEmpty(plan)) s += " · " + plan.ToUpperInvariant();
                SetStatus(s, Pal.Good);
                if (string.IsNullOrEmpty(code)) codeReveal = 1f;
            }
            else
            {
                code = "";
                codeReveal = 1f;
                licenseError = 1f;
                SetStatus(string.IsNullOrEmpty(message) ? "ЛИЦЕНЗИЯ НЕ ПОДТВЕРЖДЕНА" : message, Pal.Bad);
            }

            SetEnabled();
            Anim.Wake();
        }

        // --------------------------------------------------------------- probe

        private void Probe()
        {
            if (previewMode || probing || busy) return;
            probing = true;

            bool wasLicensing = licensing;
            Thread th = new Thread(delegate()
            {
                int pid = 0;
                try { pid = Etherial.Stage1.FindMinecraftPid(); }
                catch { }

                Post(delegate()
                {
                    probing = false;
                    lastPid = pid;
                    if (busy) return;
                    if (licensing)
                    {
                        // Keep the licence message on screen while it works.
                        return;
                    }

                    if (injected)
                    {
                        SetStatus("ПОДКЛЮЧЕНО · МОД АКТИВЕН", Pal.Good);
                    }
                    else if (pid != 0)
                    {
                        SetStatus("ГОТОВ · JAVAW PID " + pid, licensed ? Pal.Accent : Pal.Muted);
                    }
                    else
                    {
                        SetStatus("MINECRAFT НЕ НАЙДЕН", Pal.Muted);
                    }
                });
            });
            th.IsBackground = true;
            th.Name = "etherial-probe";
            th.Start();

            if (wasLicensing) { /* licence thread owns the status line */ }
        }

        // -------------------------------------------------------------- preview

        private void StartPreview()
        {
            if (previewStarted) return;
            previewStarted = true;
            lastPid = 1337;
            licensing = true;
            SetStatus("ДЕМО-РЕЖИМ · ПРОВЕРКА ЛИЦЕНЗИИ", Pal.AccentDeep);
            SetEnabled();

            System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer();
            timer.Interval = 1150;
            timer.Tick += delegate
            {
                timer.Stop();
                timer.Dispose();
                licensing = false;
                licensed = true;
                plan = "PREVIEW";
                licenseSuccess = 0f;
                code = "248ESS9C";
                codeStarted = t;
                codeReveal = 0f;
                codeFlash = 1f;
                SetStatus("ГОТОВ · JAVAW PID 1337", Pal.Accent);
                SetEnabled();
                Anim.Wake();
            };
            timer.Start();
        }
    }
}
