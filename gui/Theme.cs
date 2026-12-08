// Etherial injector — shared visual language.
//
// Everything here is deliberately dependency-free: GDI+ paths, cached glow
// sprites and a tiny frame clock. The UI is painted as one surface, so the
// theme owns text measurement, rounded geometry and easing as well.
//
// C# 5 / .NET Framework 4.x (in-box csc.exe).

using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Drawing.Text;
using System.Text;
using System.Windows.Forms;

namespace Etherial.Gui
{
    // ------------------------------------------------------------------ palette

    internal static class Pal
    {
        public static readonly Color BgTop     = Color.FromArgb(0x0A, 0x0C, 0x11);
        public static readonly Color BgBottom  = Color.FromArgb(0x06, 0x07, 0x0A);
        public static readonly Color Bg        = Color.FromArgb(0x07, 0x08, 0x0C);
        public static readonly Color PanelTop  = Color.FromArgb(0x0D, 0x10, 0x16);
        public static readonly Color PanelLow  = Color.FromArgb(0x0A, 0x0B, 0x10);
        public static readonly Color PanelHi   = Color.FromArgb(0x11, 0x15, 0x1D);
        public static readonly Color Stroke    = Color.FromArgb(0x23, 0x27, 0x32);
        public static readonly Color StrokeDim = Color.FromArgb(0x1A, 0x1D, 0x25);
        public static readonly Color StrokeHi  = Color.FromArgb(0x45, 0x4C, 0x5D);

        public static readonly Color Text      = Color.FromArgb(0xEF, 0xF3, 0xF9);
        public static readonly Color TextSoft  = Color.FromArgb(0xC8, 0xCE, 0xDA);
        public static readonly Color Muted     = Color.FromArgb(0x72, 0x79, 0x88);
        public static readonly Color Dim       = Color.FromArgb(0x4B, 0x51, 0x5E);
        public static readonly Color Faint     = Color.FromArgb(0x31, 0x35, 0x40);

        // The interface is nearly monochrome; the accent only wakes up while
        // something is happening. That keeps it close to the reference while
        // still giving the inject sequence a signature colour.
        public static readonly Color Accent    = Color.FromArgb(0x9F, 0xE8, 0xFF);
        public static readonly Color AccentDeep= Color.FromArgb(0x38, 0xC7, 0xE8);
        public static readonly Color AccentDim = Color.FromArgb(0x22, 0x5E, 0x70);
        public static readonly Color Good      = Color.FromArgb(0x7C, 0xEB, 0xC0);
        public static readonly Color GoodDeep  = Color.FromArgb(0x2C, 0xA9, 0x7C);
        public static readonly Color Bad       = Color.FromArgb(0xFF, 0x83, 0x94);
        public static readonly Color BadDeep   = Color.FromArgb(0x9E, 0x38, 0x4A);
        public static readonly Color Warn      = Color.FromArgb(0xFF, 0xC1, 0x6B);
    }

    // -------------------------------------------------------------------- fonts

    internal static class Fonts
    {
        public static readonly Font Logo    = Semi("Segoe UI Semibold", 16.4f);
        public static readonly Font Sub     = Semi("Segoe UI Semibold", 6.8f);
        public static readonly Font Label   = Semi("Segoe UI Semibold", 7.0f);
        public static readonly Font Pill    = Semi("Segoe UI Semibold", 8.2f);
        public static readonly Font Code    = Mono("Cascadia Mono", 18.4f);
        public static readonly Font CodeSm  = Semi("Segoe UI Semibold", 13.0f);
        public static readonly Font Cmd     = Mono("Cascadia Mono", 11.4f);
        public static readonly Font Button  = Semi("Segoe UI Semibold", 8.2f);
        public static readonly Font Inject  = Semi("Segoe UI Semibold", 9.0f);
        public static readonly Font Status  = Semi("Segoe UI Semibold", 6.7f);
        public static readonly Font Micro   = Semi("Segoe UI Semibold", 5.8f);
        public static readonly Font OverTtl = Semi("Segoe UI Semibold", 10.0f);
        public static readonly Font OverSub = Regular("Segoe UI", 7.2f);
        public static readonly Font Step    = Semi("Segoe UI Semibold", 7.2f);
        public static readonly Font StepNo  = Mono("Consolas", 6.3f);
        public static readonly Font Huge    = Mono("Consolas", 17.0f);
        public static readonly Font Percent = Mono("Consolas", 8.4f);
        public static readonly Font Log     = Mono("Consolas", 6.2f);

        private static Font Semi(string family, float size)
        {
            Font f = new Font(family, size, FontStyle.Regular);
            if (string.Equals(f.FontFamily.Name, family, StringComparison.OrdinalIgnoreCase))
                return f;
            f.Dispose();
            return new Font("Segoe UI", size, FontStyle.Bold);
        }

        private static Font Regular(string family, float size)
        {
            Font f = new Font(family, size, FontStyle.Regular);
            if (string.Equals(f.FontFamily.Name, family, StringComparison.OrdinalIgnoreCase))
                return f;
            f.Dispose();
            return new Font("Segoe UI", size, FontStyle.Regular);
        }

        private static Font Mono(string family, float size)
        {
            Font f = new Font(family, size, FontStyle.Regular);
            if (string.Equals(f.FontFamily.Name, family, StringComparison.OrdinalIgnoreCase))
                return f;
            f.Dispose();
            return new Font("Consolas", size, FontStyle.Regular);
        }
    }

    // ------------------------------------------------------------------ drawing

    internal static class Gfx
    {
        private static readonly StringFormat Typo = MakeTypo();
        private static readonly StringFormat Center = MakeCenter();

        private static StringFormat MakeTypo()
        {
            StringFormat f = (StringFormat)StringFormat.GenericTypographic.Clone();
            f.FormatFlags |= StringFormatFlags.NoWrap | StringFormatFlags.NoClip |
                             StringFormatFlags.MeasureTrailingSpaces;
            return f;
        }

        private static StringFormat MakeCenter()
        {
            StringFormat f = (StringFormat)StringFormat.GenericTypographic.Clone();
            f.Alignment = StringAlignment.Center;
            f.LineAlignment = StringAlignment.Center;
            f.FormatFlags |= StringFormatFlags.NoWrap | StringFormatFlags.NoClip;
            return f;
        }

        public static GraphicsPath Round(RectangleF r, float radius)
        {
            GraphicsPath p = new GraphicsPath();
            float d = radius * 2f;
            if (d <= 1f || r.Width <= d || r.Height <= d)
            {
                p.AddRectangle(r);
                return p;
            }
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        public static GraphicsPath Round(Rectangle r, float radius)
        {
            return Round(new RectangleF(r.X, r.Y, r.Width, r.Height), radius);
        }

        public static Color A(Color c, float alpha)
        {
            int v = (int)(alpha * 255f);
            if (v < 0) v = 0;
            if (v > 255) v = 255;
            return Color.FromArgb(v, c);
        }

        public static Color Mix(Color a, Color b, float t)
        {
            if (t <= 0f) return a;
            if (t >= 1f) return b;
            return Color.FromArgb(
                (int)(a.A + (b.A - a.A) * t),
                (int)(a.R + (b.R - a.R) * t),
                (int)(a.G + (b.G - a.G) * t),
                (int)(a.B + (b.B - a.B) * t));
        }

        public static float Clamp01(float v)
        {
            if (v < 0f) return 0f;
            if (v > 1f) return 1f;
            return v;
        }

        public static float EaseOutCubic(float t)
        {
            t = Clamp01(t);
            float u = 1f - t;
            return 1f - u * u * u;
        }

        public static float EaseOutQuint(float t)
        {
            t = Clamp01(t);
            float u = 1f - t;
            return 1f - u * u * u * u * u;
        }

        public static float EaseInOut(float t)
        {
            t = Clamp01(t);
            return t < 0.5f ? 2f * t * t : 1f - (float)Math.Pow(-2f * t + 2f, 2f) * 0.5f;
        }

        // Frame-rate independent exponential approach.
        public static float Damp(float current, float target, float speed, float dt)
        {
            float k = 1f - (float)Math.Exp(-speed * dt);
            return current + (target - current) * k;
        }

        public static float Pulse(float time, float speed)
        {
            return 0.5f + 0.5f * (float)Math.Sin(time * speed);
        }

        public static int I(float v)
        {
            return (int)Math.Round(v);
        }

        // --------------------------------------------------------------- text

        public static void Text(Graphics g, string text, Font font, Color color, float x, float y)
        {
            if (string.IsNullOrEmpty(text)) return;
            using (SolidBrush b = new SolidBrush(color))
                g.DrawString(text, font, b, (float)Math.Round(x), (float)Math.Round(y), Typo);
        }

        // GDI+ has no letter-spacing property. Drawing each glyph separately
        // puts every character on its own subpixel origin and makes small text
        // look uneven. Insert hair spaces into one string instead: the whole
        // run is shaped and rasterised in one go, so the baseline stays true.
        public static string Spaced(string text, int gaps)
        {
            if (string.IsNullOrEmpty(text) || gaps <= 0) return text ?? "";
            StringBuilder sb = new StringBuilder(text.Length * (gaps + 1));
            for (int i = 0; i < text.Length; i++)
            {
                if (i > 0)
                {
                    for (int k = 0; k < gaps; k++) sb.Append('\u200A');
                }
                sb.Append(text[i]);
            }
            return sb.ToString();
        }

        public static void SpacedText(Graphics g, string text, Font font, Color color,
                                      float x, float y, int gaps)
        {
            Text(g, Spaced(text, gaps), font, color, x, y);
        }

        public static float SpacedWidth(Graphics g, string text, Font font, int gaps)
        {
            return Measure(g, Spaced(text, gaps), font);
        }

        public static void SpacedCenter(Graphics g, string text, Font font, Color color,
                                        RectangleF r, int gaps)
        {
            string s = Spaced(text, gaps);
            float w = Measure(g, s, font);
            float h = LineHeight(g, font);
            float x = r.X + (r.Width - w) * 0.5f;
            float y = r.Y + (r.Height - h) * 0.5f;
            Text(g, s, font, color, x, y);
        }

        public static void SpacedRight(Graphics g, string text, Font font, Color color,
                                       float right, float y, int gaps)
        {
            string s = Spaced(text, gaps);
            float w = Measure(g, s, font);
            Text(g, s, font, color, right - w, y);
        }

        public static void TextCenter(Graphics g, string text, Font font, Color color, RectangleF r)
        {
            if (string.IsNullOrEmpty(text)) return;
            using (SolidBrush b = new SolidBrush(color))
                g.DrawString(text, font, b, r, Center);
        }

        public static float Measure(Graphics g, string text, Font font)
        {
            if (string.IsNullOrEmpty(text)) return 0f;
            return g.MeasureString(text, font, PointF.Empty, Typo).Width;
        }

        public static float LineHeight(Graphics g, Font font)
        {
            return g.MeasureString("Ag", font, PointF.Empty, Typo).Height;
        }

        public static float CharWidth(Graphics g, char ch, Font font)
        {
            return g.MeasureString(ch.ToString(), font, PointF.Empty, Typo).Width;
        }

        public static float TrackedWidth(Graphics g, string text, Font font, float tracking)
        {
            if (string.IsNullOrEmpty(text)) return 0f;
            float w = 0f;
            for (int i = 0; i < text.Length; i++)
            {
                w += CharWidth(g, text[i], font);
                if (i < text.Length - 1) w += tracking;
            }
            return w;
        }

        public static void Tracked(Graphics g, string text, Font font, Color color,
                                   float x, float y, float tracking)
        {
            if (string.IsNullOrEmpty(text)) return;
            using (SolidBrush b = new SolidBrush(color))
            {
                float cx = x;
                for (int i = 0; i < text.Length; i++)
                {
                    string s = text[i].ToString();
                    g.DrawString(s, font, b, cx, y, Typo);
                    cx += g.MeasureString(s, font, PointF.Empty, Typo).Width + tracking;
                }
            }
        }

        public static void TrackedCenter(Graphics g, string text, Font font, Color color,
                                         RectangleF r, float tracking)
        {
            if (string.IsNullOrEmpty(text)) return;
            float w = TrackedWidth(g, text, font, tracking);
            float h = LineHeight(g, font);
            float x = r.X + (r.Width - w) * 0.5f;
            float y = r.Y + (r.Height - h) * 0.5f;
            Tracked(g, text, font, color, x, y, tracking);
        }

        public static void TrackedRight(Graphics g, string text, Font font, Color color,
                                        float right, float y, float tracking)
        {
            if (string.IsNullOrEmpty(text)) return;
            float w = TrackedWidth(g, text, font, tracking);
            Tracked(g, text, font, color, right - w, y, tracking);
        }

        // ------------------------------------------------------------ geometry

        public static void FillRound(Graphics g, RectangleF r, float radius, Color color)
        {
            using (GraphicsPath p = Round(r, radius))
            using (SolidBrush b = new SolidBrush(color))
                g.FillPath(b, p);
        }

        public static void FillRound(Graphics g, RectangleF r, float radius,
                                     Color top, Color bottom)
        {
            using (GraphicsPath p = Round(r, radius))
            using (LinearGradientBrush b = new LinearGradientBrush(
                new RectangleF(r.X, r.Y - 1f, r.Width, r.Height + 2f), top, bottom, 90f))
                g.FillPath(b, p);
        }

        public static void StrokeRound(Graphics g, RectangleF r, float radius, Color color, float width)
        {
            using (GraphicsPath p = Round(r, radius))
            using (Pen pen = new Pen(color, width))
            {
                pen.LineJoin = LineJoin.Round;
                g.DrawPath(pen, p);
            }
        }

        public static void GlowRound(Graphics g, RectangleF r, float radius, Color color, float spread, float alpha)
        {
            for (int i = 3; i >= 1; i--)
            {
                float grow = spread * i / 3f;
                RectangleF rr = RectangleF.Inflate(r, grow, grow);
                using (GraphicsPath p = Round(rr, radius + grow))
                using (Pen pen = new Pen(A(color, alpha / i), 1.2f + grow * 0.6f))
                    g.DrawPath(pen, p);
            }
        }

        public static PointF RoundPoint(RectangleF r, float radius, float t)
        {
            t = t - (float)Math.Floor(t);
            float rad = Math.Min(radius, Math.Min(r.Width, r.Height) * 0.5f);
            float straightW = Math.Max(0f, r.Width - rad * 2f);
            float straightH = Math.Max(0f, r.Height - rad * 2f);
            float arc = (float)Math.PI * rad * 0.5f;
            float total = 2f * straightW + 2f * straightH + 4f * arc;
            float d = t * total;

            if (d < straightW)
                return new PointF(r.X + rad + d, r.Y);
            d -= straightW;
            if (d < arc)
            {
                float a = -90f + (d / arc) * 90f;
                return new PointF(r.Right - rad + rad * (float)Math.Cos(a * Math.PI / 180f),
                                  r.Y + rad + rad * (float)Math.Sin(a * Math.PI / 180f));
            }
            d -= arc;
            if (d < straightH)
                return new PointF(r.Right, r.Y + rad + d);
            d -= straightH;
            if (d < arc)
            {
                float a = (d / arc) * 90f;
                return new PointF(r.Right - rad + rad * (float)Math.Cos(a * Math.PI / 180f),
                                  r.Bottom - rad + rad * (float)Math.Sin(a * Math.PI / 180f));
            }
            d -= arc;
            if (d < straightW)
                return new PointF(r.Right - rad - d, r.Bottom);
            d -= straightW;
            if (d < arc)
            {
                float a = 90f + (d / arc) * 90f;
                return new PointF(r.X + rad + rad * (float)Math.Cos(a * Math.PI / 180f),
                                  r.Bottom - rad + rad * (float)Math.Sin(a * Math.PI / 180f));
            }
            d -= arc;
            if (d < straightH)
                return new PointF(r.X, r.Bottom - rad - d);
            d -= straightH;
            float aa = 180f + (d / Math.Max(0.0001f, arc)) * 90f;
            return new PointF(r.X + rad + rad * (float)Math.Cos(aa * Math.PI / 180f),
                              r.Y + rad + rad * (float)Math.Sin(aa * Math.PI / 180f));
        }

        // ------------------------------------------------------------- effects

        public static void Shine(Graphics g, RectangleF clip, float radius, float phase,
                                 Color color, float alpha)
        {
            GraphicsState state = g.Save();
            using (GraphicsPath p = Round(clip, radius))
                g.SetClip(p, CombineMode.Intersect);

            float w = 92f;
            float x = clip.X - w + (clip.Width + w * 2f) * phase;
            RectangleF band = new RectangleF(x, clip.Y - 8f, w, clip.Height + 16f);
            using (LinearGradientBrush b = new LinearGradientBrush(
                band, Color.FromArgb(0, color), A(color, alpha), 0f))
            {
                ColorBlend blend = new ColorBlend(3);
                blend.Positions = new float[] { 0f, 0.5f, 1f };
                blend.Colors = new Color[]
                {
                    Color.FromArgb(0, color),
                    A(color, alpha),
                    Color.FromArgb(0, color)
                };
                b.InterpolationColors = blend;
                g.FillRectangle(b, band);
            }
            g.Restore(state);
        }

        public static void Ripple(Graphics g, RectangleF clip, float radius, float progress,
                                  Point origin, Color color)
        {
            if (progress <= 0f || progress >= 1f) return;
            GraphicsState state = g.Save();
            using (GraphicsPath p = Round(clip, radius))
                g.SetClip(p, CombineMode.Intersect);
            float max = (float)Math.Sqrt(clip.Width * clip.Width + clip.Height * clip.Height);
            float rr = max * Gfx.EaseOutCubic(progress) * 0.75f;
            float a = (1f - progress) * 0.28f;
            using (SolidBrush b = new SolidBrush(A(color, a)))
                g.FillEllipse(b, origin.X - rr, origin.Y - rr, rr * 2f, rr * 2f);
            g.Restore(state);
        }

        public static void Dot(Graphics g, float x, float y, float r, Color color)
        {
            using (SolidBrush b = new SolidBrush(color))
                g.FillEllipse(b, x - r, y - r, r * 2f, r * 2f);
        }
    }

    // ---------------------------------------------------------------- frame clock

    internal interface IFrame
    {
        bool Frame(float dt);
    }

    internal static class Anim
    {
        [System.Runtime.InteropServices.DllImport("winmm.dll")]
        private static extern uint timeBeginPeriod(uint period);

        [System.Runtime.InteropServices.DllImport("winmm.dll")]
        private static extern uint timeEndPeriod(uint period);

        private static readonly List<IFrame> items = new List<IFrame>();
        private static readonly Stopwatch clock = Stopwatch.StartNew();
        private static readonly Timer timer = new Timer();
        private static long last;
        private static bool running;

        static Anim()
        {
            try
            {
                timeBeginPeriod(1);
                AppDomain.CurrentDomain.ProcessExit += delegate
                {
                    try { timeEndPeriod(1); }
                    catch { }
                };
            }
            catch { }

            timer.Interval = 16;
            timer.Tick += delegate { Pulse(); };
            last = clock.ElapsedMilliseconds;
        }

        public static void Add(IFrame f)
        {
            if (!items.Contains(f)) items.Add(f);
        }

        public static void Wake()
        {
            if (running) return;
            running = true;
            last = clock.ElapsedMilliseconds;
            timer.Start();
        }

        private static void Pulse()
        {
            long now = clock.ElapsedMilliseconds;
            float dt = (now - last) / 1000f;
            last = now;
            if (dt > 0.08f) dt = 0.08f;
            if (dt < 0.001f) dt = 0.001f;

            bool need = false;
            for (int i = items.Count - 1; i >= 0; i--)
            {
                Control c = items[i] as Control;
                if (c != null && c.IsDisposed)
                {
                    items.RemoveAt(i);
                    continue;
                }

                bool want = false;
                try { want = items[i].Frame(dt); }
                catch { }

                if (want && c != null)
                {
                    if (c.IsHandleCreated) c.Invalidate();
                    need = true;
                }
            }

            if (!need)
            {
                timer.Stop();
                running = false;
            }
        }
    }

    // ------------------------------------------------------------------ widgets

    internal sealed class Hit
    {
        public Rectangle R;
        public bool Down;
        public bool Enabled = true;
        public float Hot;
        public float Press;
        public float Ripple;
        public Point RippleAt;
        public float Shake;
    }

    // ------------------------------------------------------------------- sprites

    internal static class Fx
    {
        public static Bitmap Glow(int size, Color color, int alpha)
        {
            Bitmap bmp = new Bitmap(size, size, PixelFormat.Format32bppArgb);
            using (Graphics g = Graphics.FromImage(bmp))
            {
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.Clear(Color.Transparent);
                using (GraphicsPath p = new GraphicsPath())
                {
                    p.AddEllipse(1f, 1f, size - 2f, size - 2f);
                    using (PathGradientBrush b = new PathGradientBrush(p))
                    {
                        b.CenterColor = Color.FromArgb(alpha, color);
                        b.SurroundColors = new Color[] { Color.FromArgb(0, color) };
                        b.CenterPoint = new PointF(size * 0.5f, size * 0.5f);
                        b.FocusScales = new PointF(0.05f, 0.05f);
                        g.FillPath(b, p);
                    }
                }
            }
            return bmp;
        }

        public static TextureBrush Grid(int tile, int alpha)
        {
            Bitmap bmp = new Bitmap(tile, tile, PixelFormat.Format32bppArgb);
            using (Graphics g = Graphics.FromImage(bmp))
            {
                g.Clear(Color.Transparent);
                using (SolidBrush b = new SolidBrush(Color.FromArgb(alpha, 220, 236, 255)))
                    g.FillRectangle(b, tile / 2, tile / 2, 1, 1);
            }
            // TextureBrush references the bitmap; keep it alive for the
            // lifetime of the process (the tile is tiny).
            return new TextureBrush(bmp, WrapMode.Tile);
        }

        public static TextureBrush Noise(int size, int alpha)
        {
            Bitmap bmp = new Bitmap(size, size, PixelFormat.Format32bppArgb);
            BitmapData data = bmp.LockBits(new Rectangle(0, 0, size, size),
                ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            try
            {
                byte[] buf = new byte[size * size * 4];
                Random rnd = new Random(0xE7E21A1);
                for (int i = 0; i < size * size; i++)
                {
                    int o = i * 4;
                    buf[o] = 255;
                    buf[o + 1] = 255;
                    buf[o + 2] = 255;
                    buf[o + 3] = (byte)rnd.Next(0, alpha + 1);
                }
                System.Runtime.InteropServices.Marshal.Copy(buf, 0, data.Scan0, buf.Length);
            }
            finally
            {
                bmp.UnlockBits(data);
            }
            return new TextureBrush(bmp, WrapMode.Tile);
        }
    }
}
