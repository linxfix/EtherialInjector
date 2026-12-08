// Etherial injector — the injection scene.
//
// The INJECT button opens a circular reveal that covers the window and turns
// into a small "reactor": a progress ring, orbiting sparks, five protocol
// steps and a live telemetry line. The overlay is the only place where raw
// Stage1 telemetry is shown, and it ends in one of three states: success,
// failure (retry/dismiss) or unload.
//
// C# 5 / .NET Framework 4.x (in-box csc.exe).

using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Threading;

namespace Etherial.Gui
{
    internal sealed partial class InjectorForm
    {
        private const int OvNone = 0;
        private const int OvInject = 1;
        private const int OvSuccess = 2;
        private const int OvError = 3;
        private const int OvUnload = 4;
        private const int OvUnloaded = 5;

        private static readonly string[] StepNames =
        {
            "ПОИСК ПРОЦЕССА",
            "ПОДГОТОВКА КАНАЛА",
            "МАППИНГ ПЕЙЛОАДА",
            "ЗАПУСК ПОТОКА",
            "СИНХРОНИЗАЦИЯ"
        };

        private int ovMode = OvNone;
        private float ovT;
        private float ovTarget;
        private float ovElapsed;
        private float ovProgress;
        private float ovProgressTarget;
        private int ovSteps;
        private string ovPhase = "ПОИСК ПРОЦЕССА";
        private string ovLog = "";
        private string ovError = "";
        private string ovMapped = "";
        private float ovSuccessAnim;
        private float ovErrorAnim;
        private float ovBurst;

        private readonly List<OrbitSpark> ovSparks = new List<OrbitSpark>();

        private sealed class OrbitSpark
        {
            public float Angle;
            public float Radius;
            public float Speed;
            public float Size;
            public float Phase;
            public float Alpha;
        }

        private void InitOverlay()
        {
            Random rnd = new Random(0x51A2C);
            for (int i = 0; i < 26; i++)
            {
                OrbitSpark s = new OrbitSpark();
                s.Angle = (float)rnd.NextDouble() * 6.283f;
                s.Radius = 68f + (float)rnd.NextDouble() * 36f;
                s.Speed = ((float)rnd.NextDouble() - 0.42f) * 0.45f;
                s.Size = 0.45f + (float)rnd.NextDouble() * 0.9f;
                s.Phase = (float)rnd.NextDouble() * 6.283f;
                s.Alpha = 0.18f + (float)rnd.NextDouble() * 0.55f;
                ovSparks.Add(s);
            }
        }

        // --------------------------------------------------------------- start

        private void BeginInjection(bool retry)
        {
            if (!retry && busy) return;
            if (!licensed)
            {
                injectShake = 1f;
                SetStatus("СНАЧАЛА ПОДТВЕРДИТЕ ЛИЦЕНЗИЮ", Pal.Bad);
                return;
            }

            busy = true;
            injected = false;
            SetEnabled();

            ovMode = OvInject;
            ovTarget = 1f;
            if (!retry) ovT = 0f;
            else if (ovT < 0.55f) ovT = 0.55f;
            ovElapsed = 0f;
            ovProgress = 0f;
            ovProgressTarget = 0.075f;
            ovSteps = 0;
            ovPhase = "ПОИСК ПРОЦЕССА";
            ovLog = "";
            ovError = "";
            ovMapped = "";
            ovSuccessAnim = 0f;
            ovErrorAnim = 0f;
            ovBurst = 0f;
            SetStatus("ПОДКЛЮЧЕНИЕ...", Pal.Accent);
            Anim.Wake();

            Thread th = new Thread(delegate()
            {
                try
                {
                    if (previewMode)
                    {
                        RunPreviewInjection();
                        return;
                    }

                    bool ok = false;
                    try { ok = Etherial.Stage1.Run(); }
                    catch (Exception ex)
                    {
                        Post(delegate { OnStageLog("[fatal] " + ex.Message); });
                    }
                    Post(delegate { OnInjectionFinished(ok); });
                }
                catch (Exception ex)
                {
                    Post(delegate { OnInjectionFinished(false); });
                    Post(delegate { OnStageLog("[fatal] " + ex.Message); });
                }
            });
            th.IsBackground = true;
            th.Name = "etherial-inject";
            th.Start();
        }

        private void BeginUnloadOverlay()
        {
            if (busy || !injected) return;

            busy = true;
            ovMode = OvUnload;
            ovTarget = 1f;
            if (ovT < 0.4f) ovT = 0f;
            ovElapsed = 0f;
            ovProgress = 0f;
            ovProgressTarget = 0.12f;
            ovSteps = 0;
            ovPhase = "СНЯТИЕ ХУКОВ";
            ovLog = "";
            ovError = "";
            ovMapped = "";
            ovSuccessAnim = 0f;
            ovErrorAnim = 0f;
            ovBurst = 0f;
            SetStatus("ВЫГРУЗКА...", Pal.Muted);
            SetEnabled();
            Anim.Wake();

            Thread th = new Thread(delegate()
            {
                try
                {
                    if (previewMode) Thread.Sleep(900);
                    else Etherial.Stage1.Unload();
                }
                catch (Exception ex)
                {
                    Post(delegate { OnStageLog("[fatal] " + ex.Message); });
                }
                Post(delegate { OnUnloadFinished(); });
            });
            th.IsBackground = true;
            th.Name = "etherial-unload";
            th.Start();
        }

        private void DismissErrorOverlay()
        {
            if (ovMode != OvError) return;
            ovTarget = 0f;
            SetEnabled();
            Anim.Wake();
        }

        private void CloseSuccessOverlay()
        {
            if (ovMode != OvSuccess && ovMode != OvUnloaded) return;
            ovTarget = 0f;
            Anim.Wake();
        }

        // --------------------------------------------------------------- callbacks

        private void OnInjectionFinished(bool ok)
        {
            if (ovMode == OvError) return;
            if (ovMode != OvInject && ovMode != OvSuccess) return;

            if (ok)
            {
                ovMode = OvSuccess;
                ovElapsed = 0f;
                ovProgressTarget = 1f;
                ovSteps = 5;
                ovPhase = "КАНАЛ УСТАНОВЛЕН";
                ovSuccessAnim = 0f;
                ovBurst = 0f;
                injected = true;
                successPulse = 1f;
                SetStatus("ПОДКЛЮЧЕНО · МОД АКТИВЕН", Pal.Good);
                SetEnabled();
            }
            else
            {
                FailOverlay(FriendlyFailure(ovLog));
            }
        }

        private void OnUnloadFinished()
        {
            if (ovMode != OvUnload) return;
            ovMode = OvUnloaded;
            ovElapsed = 0f;
            ovProgressTarget = 1f;
            ovSuccessAnim = 0f;
            ovPhase = "МОД ОТКЛЮЧЁН";
            SetStatus("ВЫГРУЖЕНО · ХУКИ СНЯТЫ", Pal.Muted);
        }

        private void FailOverlay(string message)
        {
            if (ovMode == OvError) return;
            ovMode = OvError;
            ovElapsed = 0f;
            ovError = message;
            ovErrorAnim = 0f;
            ovPhase = "СБОЙ ПРОТОКОЛА";
            ovProgressTarget = ovProgress;
            SetStatus("ОШИБКА ИНЖЕКЦИИ", Pal.Bad);
            SetEnabled();
            Anim.Wake();
        }

        private void OnStageLog(string line)
        {
            if (line == null) return;
            ovLog = line;

            if (ovMode != OvInject && ovMode != OvUnload) return;

            if (line.IndexOf("mapped payload at", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                ovSteps = 3;
                ovPhase = "ЗАПУСК ПОТОКА";
                ovProgressTarget = Math.Max(ovProgressTarget, 0.68f);
                int at = line.IndexOf("at ", StringComparison.OrdinalIgnoreCase);
                int inPid = line.IndexOf(" in ", StringComparison.OrdinalIgnoreCase);
                if (at >= 0)
                {
                    int start = at + 3;
                    int end = inPid > start ? inPid : line.Length;
                    ovMapped = line.Substring(start, end - start).Trim();
                }
            }
            else if (line.IndexOf("payload ready", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                ovSteps = 5;
                ovPhase = "СИНХРОНИЗАЦИЯ";
                ovProgressTarget = 1f;
            }
            else if (line.IndexOf("unload signalled", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                ovPhase = "ОСТАНОВКА МОДА";
                ovProgressTarget = Math.Max(ovProgressTarget, 0.92f);
            }
            else if (line.IndexOf("no running Minecraft", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                FailOverlay("MINECRAFT НЕ НАЙДЕН. ЗАПУСТИ ИГРУ И ПОВТОРИ.");
            }
            else if (line.IndexOf("OpenProcess", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                FailOverlay("НЕТ ДОСТУПА К ПРОЦЕССУ. ЗАПУСТИ ИНЖЕКТОР ОТ ИМЕНИ АДМИНИСТРАТОРА.");
            }
            else if (line.IndexOf("manual map failed", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                FailOverlay("НЕ УДАЛОСЬ ЗАМАПИТЬ ПЕЙЛОАД В ПРОЦЕСС ИГРЫ.");
            }
            else if (line.IndexOf("payload failed", StringComparison.OrdinalIgnoreCase) >= 0 ||
                     line.IndexOf("did not become ready", StringComparison.OrdinalIgnoreCase) >= 0 ||
                     line.IndexOf("events never appeared", StringComparison.OrdinalIgnoreCase) >= 0 ||
                     line.IndexOf("[fatal]", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                FailOverlay("ПЕЙЛОАД НЕ ОТВЕТИЛ. ПРОВЕРЬ, ЧТО ЭТО FABRIC 1.21.11.");
            }
        }

        private string FriendlyFailure(string raw)
        {
            if (raw != null)
            {
                if (raw.IndexOf("no running Minecraft", StringComparison.OrdinalIgnoreCase) >= 0)
                    return "MINECRAFT НЕ НАЙДЕН. ЗАПУСТИ ИГРУ И ПОВТОРИ.";
                if (raw.IndexOf("OpenProcess", StringComparison.OrdinalIgnoreCase) >= 0)
                    return "НЕТ ДОСТУПА К ПРОЦЕССУ. ЗАПУСТИ ИНЖЕКТОР ОТ ИМЕНИ АДМИНИСТРАТОРА.";
                if (raw.IndexOf("payload", StringComparison.OrdinalIgnoreCase) >= 0)
                    return "ПЕЙЛОАД НЕ ОТВЕТИЛ. ПРОВЕРЬ ВЕРСИЮ FABRIC И ПОВТОРИ.";
            }
            return "ИНЖЕКЦИЯ НЕ ЗАВЕРШЕНА. ПРОВЕРЬ, ЧТО ИГРА ЗАПУЩЕНА, И ПОВТОРИ.";
        }

        // ---------------------------------------------------------------- frame

        private void UpdateOverlay(float dt)
        {
            if (ovMode == OvNone && ovT <= 0f) return;

            if (ovT < ovTarget) ovT = Math.Min(ovTarget, ovT + dt / 0.44f);
            else if (ovT > ovTarget) ovT = Math.Max(ovTarget, ovT - dt / 0.36f);

            if (ovMode != OvNone)
            {
                ovElapsed += dt;
                if (ovMode == OvInject)
                {
                    float baseline = 0.075f + Math.Min(0.73f, ovElapsed * 0.105f);
                    if (ovElapsed > 1.0f && ovSteps < 1)
                    {
                        ovSteps = 1;
                        ovPhase = "ПОДГОТОВКА КАНАЛА";
                    }
                    if (ovElapsed > 2.1f && ovSteps < 2)
                    {
                        ovSteps = 2;
                        ovPhase = "ПОИСК ПРОЦЕССА";
                    }
                    ovProgressTarget = Math.Max(ovProgressTarget, baseline);
                }
                else if (ovMode == OvUnload)
                {
                    float baseline = 0.12f + Math.Min(0.72f, ovElapsed * 0.26f);
                    ovProgressTarget = Math.Max(ovProgressTarget, baseline);
                }
                else if (ovMode == OvSuccess)
                {
                    ovSuccessAnim = Math.Min(1f, ovSuccessAnim + dt / 0.58f);
                    ovBurst = Math.Min(1f, ovBurst + dt / 0.95f);
                    ovProgressTarget = 1f;
                    if (ovSuccessAnim > 0.999f && ovElapsed > 1.95f) ovTarget = 0f;
                }
                else if (ovMode == OvError)
                {
                    ovErrorAnim = Math.Min(1f, ovErrorAnim + dt / 0.42f);
                }
                else if (ovMode == OvUnloaded)
                {
                    ovSuccessAnim = Math.Min(1f, ovSuccessAnim + dt / 0.48f);
                    ovBurst = Math.Min(1f, ovBurst + dt / 0.8f);
                    ovProgressTarget = 1f;
                    if (ovElapsed > 0.95f) ovTarget = 0f;
                }
            }

            ovProgress = Gfx.Damp(ovProgress, ovProgressTarget, 7.5f, dt);
            if (ovProgress < 0f) ovProgress = 0f;
            if (ovProgress > 1f) ovProgress = 1f;

            if (ovTarget <= 0.0001f && ovT <= 0.001f) FinalizeOverlay();
        }

        private void FinalizeOverlay()
        {
            int mode = ovMode;
            ovMode = OvNone;
            ovT = 0f;
            ovTarget = 0f;
            ovProgress = 0f;
            busy = false;

            if (mode == OvSuccess)
            {
                injected = true;
                successPulse = Math.Max(successPulse, 0.9f);
                SetStatus("ПОДКЛЮЧЕНО · МОД АКТИВЕН", Pal.Good);
            }
            else if (mode == OvUnloaded)
            {
                injected = false;
                successPulse = 0.55f;
                SetStatus("ВЫГРУЖЕНО · КЛАССЫ ОСТАЮТСЯ ДО ПЕРЕЗАПУСКА", Pal.Muted);
            }
            else if (mode == OvError)
            {
                SetStatus("ОШИБКА ИНЖЕКЦИИ", Pal.Bad);
            }

            SetEnabled();
            Anim.Wake();
            if (!previewMode) Probe();
        }

        // ---------------------------------------------------------------- paint

        private void DrawOverlay(Graphics g)
        {
            if (ovT <= 0.001f) return;

            float open = Gfx.EaseOutQuint(Gfx.Clamp01(ovT));
            float cx = W * 0.5f;
            float cy = rInject.Y + rInject.Height * 0.5f;
            float radius = 470f * open;

            using (GraphicsPath circle = new GraphicsPath())
            {
                circle.AddEllipse(cx - radius, cy - radius, radius * 2f, radius * 2f);
                GraphicsState st = g.Save();
                g.SetClip(circle, CombineMode.Replace);
                DrawOverlayCanvas(g, open);
                g.Restore(st);
            }

            if (open < 0.998f)
            {
                Color edge = ovMode == OvError ? Pal.Bad
                    : ovMode == OvSuccess || ovMode == OvUnloaded ? Pal.Good
                    : Pal.Accent;
                float a = (float)Math.Sin(Math.PI * Gfx.Clamp01(open)) * 0.6f;
                using (Pen glow = new Pen(Gfx.A(edge, a * 0.16f), 7f))
                    g.DrawEllipse(glow, cx - radius, cy - radius, radius * 2f, radius * 2f);
                using (Pen line = new Pen(Gfx.A(edge, a * 0.5f), 1f))
                    g.DrawEllipse(line, cx - radius, cy - radius, radius * 2f, radius * 2f);
            }
        }

        private void DrawOverlayCanvas(Graphics g, float open)
        {
            float ca = Gfx.Clamp01((ovT - 0.28f) / 0.44f);
            bool err = ovMode == OvError;
            bool ok = ovMode == OvSuccess || ovMode == OvUnloaded;
            Color accent = err ? Pal.Bad : ok ? Pal.Good : Pal.Accent;

            // Minimal injection backdrop: the same slow shader, muted almost
            // to black, plus one very soft halo behind the reactor.
            InterpolationMode old = g.InterpolationMode;
            g.InterpolationMode = InterpolationMode.HighQualityBilinear;
            g.DrawImage(shader.Bitmap, new Rectangle(0, 0, W, H));
            g.InterpolationMode = old;

            using (SolidBrush mute = new SolidBrush(Color.FromArgb(214, 5, 6, 9)))
                g.FillRectangle(mute, 0, 0, W, H);

            if (err) DrawGlow(g, glowBad, new RectangleF(W * 0.5f - 190f, 10f, 380, 340), 0.25f * ca);
            else if (ok) DrawGlow(g, glowGood, new RectangleF(W * 0.5f - 190f, 10f, 380, 340), 0.22f * ca);
            else DrawGlow(g, glowAccent, new RectangleF(W * 0.5f - 200f, 20f, 400, 330), 0.18f * ca);

            g.TranslateTransform(0f, (1f - open) * 17f);
            DrawOverlayHeader(g, ca, accent, err, ok);

            float cx = W * 0.5f;
            float cy = err ? 128f : 143f;
            DrawReactor(g, cx, cy, ca, accent, err, ok);

            string title;
            string subtitle;
            if (err)
            {
                title = "СБОЙ ИНЖЕКЦИИ";
                subtitle = ovPhase;
            }
            else if (ovMode == OvSuccess)
            {
                title = "КАНАЛ УСТАНОВЛЕН";
                subtitle = "MOD ACTIVE · PID " + (lastPid > 0 ? lastPid.ToString() : "—");
            }
            else if (ovMode == OvUnload)
            {
                title = "ВЫГРУЗКА";
                subtitle = ovPhase;
            }
            else if (ovMode == OvUnloaded)
            {
                title = "МОД ОТКЛЮЧЁН";
                subtitle = "ХУКИ СНЯТЫ · СЕССИЯ ЗАВЕРШЕНА";
            }
            else
            {
                title = "ИНЖЕКЦИЯ";
                subtitle = ovPhase;
            }

            float titleY = err ? 196f : 219f;
            Gfx.SpacedCenter(g, title, Fonts.OverTtl, Gfx.A(Pal.Text, ca),
                new RectangleF(0, titleY, W, 17f), 3);
            Gfx.SpacedCenter(g, subtitle, Fonts.OverSub, Gfx.A(Pal.Muted, ca),
                new RectangleF(0, titleY + 18f, W, 15f), 1);

            if (err)
            {
                DrawOverlayError(g, ca);
            }
            else if (ovMode == OvUnload || ovMode == OvUnloaded)
            {
                DrawOverlayUnloadInfo(g, ca);
            }
            else
            {
                DrawSteps(g, ca, accent);
                DrawTelemetry(g, ca, accent);
            }

            DrawProgressBar(g, ca, accent, err, ok);
            DrawOverlayFooter(g, ca, accent, err, ok);
            g.TranslateTransform(0f, -(1f - open) * 17f);

            // soft vignette for depth
            using (LinearGradientBrush top = new LinearGradientBrush(
                new Rectangle(0, 0, W, 90), Color.FromArgb(120, 0, 0, 0), Color.Transparent, 90f))
                g.FillRectangle(top, 0, 0, W, 90);
            using (LinearGradientBrush bottom = new LinearGradientBrush(
                new Rectangle(0, H - 80, W, 80), Color.Transparent, Color.FromArgb(150, 0, 0, 0), 90f))
                g.FillRectangle(bottom, 0, H - 80, W, 80);
        }

        private void DrawOverlayHeader(Graphics g, float ca, Color accent, bool err, bool ok)
        {
            if (ca <= 0.001f) return;

            Gfx.SpacedText(g, "ETHERIAL", Fonts.Label, Gfx.A(Pal.TextSoft, ca),
                20f, 16f, 2);
            Gfx.SpacedText(g, "INJECTION PROTOCOL", Fonts.Micro, Gfx.A(Pal.Dim, ca),
                20f, 29f, 2);

            string right = err ? "FAULT" : ok ? "ONLINE" : "SECURE";
            Color rc = err ? Pal.Bad : ok ? Pal.Good : Pal.Accent;
            float rw = Gfx.SpacedWidth(g, right, Fonts.Micro, 1);
            Gfx.SpacedText(g, right, Fonts.Micro, Gfx.A(rc, ca),
                W - 20f - rw - 9f, 19f, 1);
            Gfx.Dot(g, W - 24f, 23.5f, 1.7f, Gfx.A(rc, ca * 0.85f));

            using (LinearGradientBrush rule = new LinearGradientBrush(
                new RectangleF(20, 43f, Content, 2f),
                Color.FromArgb(0, Pal.Stroke), Color.FromArgb(0, Pal.Stroke), 0f))
            {
                ColorBlend blend = new ColorBlend(3);
                blend.Positions = new float[] { 0f, 0.5f, 1f };
                blend.Colors = new Color[]
                {
                    Color.FromArgb(0, Pal.Stroke),
                    Gfx.A(Pal.Stroke, ca),
                    Color.FromArgb(0, Pal.Stroke)
                };
                rule.InterpolationColors = blend;
                g.FillRectangle(rule, 20f, 43f, Content, 1f);
            }
        }

        private void DrawReactor(Graphics g, float cx, float cy, float ca,
                                 Color accent, bool err, bool ok)
        {
            float pulse = 0.55f + 0.45f * Gfx.Pulse(t, 2f);
            DrawGlow(g, err ? glowBad : ok ? glowGood : glowAccent,
                new RectangleF(cx - 140f, cy - 140f, 280, 280),
                (0.24f + (1f - ovProgress) * 0.10f) * ca);

            // outer tick ring
            using (Pen minor = new Pen(Gfx.A(Pal.StrokeHi, 0.25f * ca), 0.8f))
            using (Pen major = new Pen(Gfx.A(Pal.TextSoft, 0.36f * ca), 1.1f))
            {
                for (int i = 0; i < 48; i++)
                {
                    float ang = (i * 7.5f + t * 4.5f) * (float)Math.PI / 180f;
                    bool big = i % 4 == 0;
                    float r1 = big ? 71f : 73.5f;
                    float r2 = 77f;
                    float x1 = cx + (float)Math.Cos(ang) * r1;
                    float y1 = cy + (float)Math.Sin(ang) * r1;
                    float x2 = cx + (float)Math.Cos(ang) * r2;
                    float y2 = cy + (float)Math.Sin(ang) * r2;
                    g.DrawLine(big ? major : minor, x1, y1, x2, y2);
                }
            }

            // two very slow orbital arcs
            for (int i = 0; i < 2; i++)
            {
                float start = t * (11f + i * 9f) + i * 150f;
                float len = 48f + i * 38f;
                using (Pen arc = new Pen(Gfx.A(i == 0 ? accent : Pal.Muted,
                    (0.16f + i * 0.06f) * ca), i == 0 ? 1.0f : 0.8f))
                {
                    arc.StartCap = LineCap.Round;
                    arc.EndCap = LineCap.Round;
                    g.DrawArc(arc, cx - 66f, cy - 66f, 132f, 132f, start, len);
                }
            }

            // progress ring
            RectangleF ring = new RectangleF(cx - 55f, cy - 55f, 110f, 110f);
            using (Pen track = new Pen(Gfx.A(Pal.Stroke, ca * 0.8f), 2f))
                g.DrawEllipse(track, ring);

            if (ovProgress > 0.001f)
            {
                using (Pen glow = new Pen(Gfx.A(accent, 0.16f * ca), 7f))
                {
                    glow.StartCap = LineCap.Round;
                    glow.EndCap = LineCap.Round;
                    g.DrawArc(glow, ring, -90f, 360f * ovProgress);
                }
                using (Pen line = new Pen(accent, 2.4f))
                {
                    line.StartCap = LineCap.Round;
                    line.EndCap = LineCap.Round;
                    g.DrawArc(line, ring, -90f, 360f * ovProgress);
                }
            }

            // inner disc
            using (SolidBrush disc = new SolidBrush(Color.FromArgb(240, 8, 10, 14)))
                g.FillEllipse(disc, cx - 40f, cy - 40f, 80f, 80f);
            using (Pen inner = new Pen(Gfx.A(Pal.Stroke, ca * 0.75f), 1f))
                g.DrawEllipse(inner, cx - 40f, cy - 40f, 80f, 80f);
            using (Pen inner2 = new Pen(Gfx.A(accent, 0.12f * ca), 1f))
                g.DrawEllipse(inner2, cx - 30f, cy - 30f, 60f, 60f);

            // step nodes on the progress track
            for (int i = 0; i < 5; i++)
            {
                float ang = (-90f + i * 72f) * (float)Math.PI / 180f;
                float nx = cx + (float)Math.Cos(ang) * 55f;
                float ny = cy + (float)Math.Sin(ang) * 55f;
                bool done = i < ovSteps;
                bool active = i == ovSteps && ovMode == OvInject;
                Color c = done ? accent : active ? Pal.Text : Pal.Dim;
                float r = done ? 2.2f : active ? 1.8f + pulse * 0.9f : 1.2f;
                Gfx.Dot(g, nx, ny, r, Gfx.A(c, ca * (done ? 0.9f : 0.55f)));
                if (active)
                {
                    using (Pen ring2 = new Pen(Gfx.A(accent, 0.4f * ca), 0.8f))
                        g.DrawEllipse(ring2, nx - 4f, ny - 4f, 8f, 8f);
                }
            }

            // orbiting sparks
            for (int i = 0; i < ovSparks.Count; i++)
            {
                OrbitSpark s = ovSparks[i];
                float ang = s.Angle + t * s.Speed;
                float radius = s.Radius;
                if (ovMode == OvInject) radius -= ovProgress * 10f;
                if (ok) radius += ovBurst * 34f;
                float jitter = (float)Math.Sin(t * 1.4f + s.Phase) * 4f;
                float px = cx + (float)Math.Cos(ang) * (radius + jitter);
                float py = cy + (float)Math.Sin(ang) * (radius + jitter);
                float alpha = s.Alpha * ca * (ok ? Math.Max(0f, 1f - ovBurst) : 1f);
                if (alpha <= 0.01f) continue;
                Color sc = i % 5 == 0 ? Pal.Text : accent;
                Gfx.Dot(g, px, py, s.Size, Gfx.A(sc, alpha * 0.65f));
                if (s.Size > 1.2f)
                    Gfx.Dot(g, px, py, s.Size * 2.4f, Gfx.A(sc, alpha * 0.06f));
            }

            // success burst
            if (ok && ovBurst > 0f)
            {
                for (int i = 0; i < 16; i++)
                {
                    float ang = i * 0.392f + 0.3f;
                    float dist = 30f + ovBurst * (66f + (i % 5) * 9f);
                    float px = cx + (float)Math.Cos(ang) * dist;
                    float py = cy + (float)Math.Sin(ang) * dist;
                    Gfx.Dot(g, px, py, 1.1f, Gfx.A(Pal.Good, (1f - ovBurst) * 0.75f * ca));
                }
            }

            // centre glyph
            if (err)
            {
                DrawCross(g, cx, cy, 11f, ovErrorAnim, Gfx.A(Pal.Bad, ca), 2f);
                Gfx.SpacedCenter(g, "FAILED", Fonts.Micro, Gfx.A(Pal.Bad, ca * 0.8f),
                    new RectangleF(cx - 30, cy + 20f, 60, 10f), 1);
            }
            else if (ok)
            {
                DrawCheck(g, cx, cy, 15f, ovSuccessAnim, Gfx.A(Pal.Good, ca), 2f);
                Gfx.SpacedCenter(g, ovMode == OvUnloaded ? "OFFLINE" : "ONLINE",
                    Fonts.Micro, Gfx.A(Pal.Good, ca * 0.8f),
                    new RectangleF(cx - 30, cy + 20f, 60, 10f), 1);
            }
            else
            {
                string pct = ((int)Math.Round(ovProgress * 100f)).ToString();
                float pw = Gfx.Measure(g, pct, Fonts.Huge);
                float ph = Gfx.LineHeight(g, Fonts.Huge);
                Gfx.Text(g, pct, Fonts.Huge, Gfx.A(Pal.Text, ca),
                    cx - pw * 0.5f, cy - ph * 0.5f - 4f);
                Gfx.SpacedCenter(g, "INJECT", Fonts.Micro, Gfx.A(Pal.Muted, ca),
                    new RectangleF(cx - 30, cy + 19f, 60, 10f), 2);
            }
        }

        private void DrawSteps(Graphics g, float ca, Color accent)
        {
            float top = 258f;
            float rowH = 16.5f;
            int active = Math.Min(ovSteps, 4);
            bool doneAll = ovSteps >= 5;

            for (int i = 0; i < StepNames.Length; i++)
            {
                float y = top + i * rowH;
                bool done = i < ovSteps;
                bool current = !doneAll && i == active;
                Color label = done ? Pal.Muted : current ? Pal.Text : Pal.Dim;

                if (current)
                {
                    using (GraphicsPath hp = Gfx.Round(new RectangleF(92f, y - 1.5f, 258f, rowH), 5f))
                    using (SolidBrush hb = new SolidBrush(Gfx.A(Pal.Accent, 0.045f * ca)))
                        g.FillPath(hb, hp);
                    using (Pen edge = new Pen(Gfx.A(accent, 0.55f * ca), 1f))
                        g.DrawLine(edge, 92f, y + 1f, 92f, y + rowH - 2.5f);

                    float sh = (t * 0.42f) % 1f;
                    Gfx.Shine(g, new RectangleF(92f, y - 1.5f, 258f, rowH), 5f,
                        sh, Pal.Accent, 0.035f * ca);
                }

                string no = (i + 1).ToString("00");
                Gfx.SpacedRight(g, no, Fonts.StepNo, Gfx.A(Pal.Faint, ca),
                    86f, y + 3.4f, 0);
                Gfx.SpacedText(g, StepNames[i], Fonts.Step, Gfx.A(label, ca),
                    108f, y + 2.4f, 1);

                float dotX = 100f;
                float dotY = y + rowH * 0.5f - 1f;
                if (done)
                {
                    Gfx.Dot(g, dotX, dotY, 4.2f, Gfx.A(Pal.GoodDeep, 0.18f * ca));
                    DrawCheck(g, dotX, dotY, 4.2f, 1f, Gfx.A(Pal.Good, ca * 0.9f), 1.1f);
                }
                else if (current)
                {
                    float p = 0.5f + 0.5f * Gfx.Pulse(t, 3.2f);
                    Gfx.Dot(g, dotX, dotY, 2.1f, Gfx.A(accent, ca * p));
                    using (Pen r = new Pen(Gfx.A(accent, 0.25f * ca), 0.8f))
                        g.DrawEllipse(r, dotX - 4f, dotY - 4f, 8f, 8f);
                }
                else
                {
                    using (Pen r = new Pen(Gfx.A(Pal.Faint, ca), 0.9f))
                        g.DrawEllipse(r, dotX - 2.2f, dotY - 2.2f, 4.4f, 4.4f);
                }

                if (i < StepNames.Length - 1)
                {
                    Color lc = i < ovSteps ? Pal.GoodDeep : Pal.Stroke;
                    using (Pen link = new Pen(Gfx.A(lc, ca * (i < ovSteps ? 0.45f : 0.6f)), 0.8f))
                        g.DrawLine(link, dotX, dotY + 5.5f, dotX, y + rowH + 4.5f);
                }
            }
        }

        private void DrawTelemetry(Graphics g, float ca, Color accent)
        {
            if (string.IsNullOrEmpty(ovLog) && string.IsNullOrEmpty(ovMapped)) return;

            string text = ovLog;
            if (string.IsNullOrEmpty(text) && ovMapped.Length > 0) text = "mapped at " + ovMapped;
            if (string.IsNullOrEmpty(text)) return;

            text = Ellipsize(g, text, Fonts.Log, 342f);
            float y = 354f;
            using (SolidBrush tick = new SolidBrush(Gfx.A(accent, 0.55f * ca)))
                g.FillRectangle(tick, 40f, y + 1f, 2f, 7f);
            Gfx.Text(g, text, Fonts.Log, Gfx.A(Pal.Dim, ca * 0.9f), 48f, y);

            if (ovMapped.Length > 0)
            {
                string addr = "ATTACH " + ovMapped;
                float aw = Gfx.Measure(g, addr, Fonts.Log);
                Gfx.Text(g, addr, Fonts.Log, Gfx.A(accent, 0.55f * ca),
                    W - 40f - aw, y);
            }
        }

        private void DrawOverlayError(Graphics g, float ca)
        {
            string message = string.IsNullOrEmpty(ovError)
                ? "ИНЖЕКЦИЯ НЕ ЗАВЕРШЕНА. ПРОВЕРЬ, ЧТО ИГРА ЗАПУЩЕНА."
                : ovError;

            RectangleF box = new RectangleF(64f, 225f, W - 128f, 58f);
            using (SolidBrush b = new SolidBrush(Gfx.A(Pal.TextSoft, ca)))
            using (StringFormat f = new StringFormat())
            {
                f.Alignment = StringAlignment.Center;
                f.LineAlignment = StringAlignment.Center;
                f.Trimming = StringTrimming.EllipsisWord;
                f.FormatFlags = StringFormatFlags.LineLimit;
                g.DrawString(message, Fonts.OverSub, b, box, f);
            }

            DrawOverlayAction(g, btns[IdRetry], rRetry, "ПОВТОРИТЬ", true, ca, Pal.Accent);
            DrawOverlayAction(g, btns[IdDismiss], rDismiss, "ЗАКРЫТЬ", false, ca, Pal.Muted);

            Gfx.SpacedCenter(g, "ENTER — ПОВТОРИТЬ   ·   ESC — ЗАКРЫТЬ",
                Fonts.Micro, Gfx.A(Pal.Faint, ca), new RectangleF(0, 345f, W, 12f), 1);
        }

        private void DrawOverlayUnloadInfo(Graphics g, float ca)
        {
            string line1 = ovMode == OvUnloaded
                ? "ХУКИ СНЯТЫ, МОД ОСТАНОВЛЕН"
                : "СНИМАЮ ХУКИ И ОСТАНАВЛИВАЮ МОД";
            string line2 = ovMode == OvUnloaded
                ? "КЛАССЫ ОСТАНУТСЯ В ПАМЯТИ ДО ПЕРЕЗАПУСКА"
                : "ЭТО МОЖЕТ ЗАНЯТЬ НЕСКОЛЬКО СЕКУНД";

            Gfx.SpacedCenter(g, line1, Fonts.Step, Gfx.A(Pal.TextSoft, ca),
                new RectangleF(0, 258f, W, 14f), 1);
            Gfx.SpacedCenter(g, line2, Fonts.OverSub, Gfx.A(Pal.Muted, ca),
                new RectangleF(0, 277f, W, 14f), 1);
        }

        private void DrawOverlayAction(Graphics g, Hit b, Rectangle r, string text,
                                       bool primary, float ca, Color accent)
        {
            float ht = b.Hot;
            float lift = ht * 0.8f - b.Press * 1.4f;
            RectangleF rr = new RectangleF(r.X, r.Y - lift, r.Width, r.Height);

            if (primary)
            {
                using (GraphicsPath p = Gfx.Round(rr, 7f))
                using (LinearGradientBrush br = new LinearGradientBrush(
                    rr, Gfx.A(Color.FromArgb(0x12, 0x22, 0x28), ca),
                    Gfx.A(Color.FromArgb(0x0B, 0x12, 0x16), ca), 90f))
                    g.FillPath(br, p);
                using (GraphicsPath p = Gfx.Round(rr, 7f))
                using (Pen pen = new Pen(Gfx.A(Gfx.Mix(Pal.AccentDim, Pal.Accent, ht), ca), 1f))
                    g.DrawPath(pen, p);
                if (ht > 0.01f)
                {
                    using (GraphicsPath p = Gfx.Round(rr, 7f))
                    using (Pen glow = new Pen(Gfx.A(Pal.Accent, 0.08f * ht * ca), 4f))
                        g.DrawPath(glow, p);
                }
            }
            else
            {
                using (GraphicsPath p = Gfx.Round(rr, 7f))
                using (SolidBrush br = new SolidBrush(Gfx.A(Pal.PanelTop, ca)))
                    g.FillPath(br, p);
                using (GraphicsPath p = Gfx.Round(rr, 7f))
                using (Pen pen = new Pen(Gfx.A(Gfx.Mix(Pal.Stroke, Pal.StrokeHi, ht), ca), 1f))
                    g.DrawPath(pen, p);
            }

            Color tc = primary ? Gfx.Mix(Pal.TextSoft, Pal.Text, ht) : Gfx.Mix(Pal.Muted, Pal.Text, ht);
            Gfx.SpacedCenter(g, text, Fonts.Button, Gfx.A(tc, ca), rr, 1);

            if (b.Ripple > 0f)
                Gfx.Ripple(g, rr, 7f, 1f - b.Ripple, b.RippleAt, primary ? Pal.Accent : Pal.Muted);
        }

        private void DrawProgressBar(Graphics g, float ca, Color accent, bool err, bool ok)
        {
            float y = 398f;
            RectangleF track = new RectangleF(Pad, y, Content, 2f);
            Gfx.FillRound(g, track, 1f, Gfx.A(Pal.StrokeDim, ca));

            float w = Content * Gfx.Clamp01(ovProgress);
            if (w > 0.5f)
            {
                Color c1 = err ? Pal.BadDeep : ok ? Pal.GoodDeep : Pal.AccentDeep;
                Color c2 = err ? Pal.Bad : ok ? Pal.Good : Pal.Accent;
                RectangleF fill = new RectangleF(Pad, y, w, 2f);
                using (LinearGradientBrush b = new LinearGradientBrush(
                    new RectangleF(Pad - 1f, y, Content + 2f, 2f), c1, c2, 0f))
                    g.FillRectangle(b, fill);
                Gfx.Dot(g, Pad + w, y + 1f, 1.8f, Gfx.A(c2, ca));
            }
            else
            {
                Gfx.Dot(g, Pad, y + 1f, 1.3f, Gfx.A(accent, ca * 0.6f));
            }

            string left = ovMode == OvError ? "ABORTED" :
                ovMode == OvSuccess || ovMode == OvUnloaded ? "COMPLETE" : "CHANNEL";
            string right = ovMode == OvError ? "RETRY REQUIRED" :
                ((int)Math.Round(ovProgress * 100f)).ToString("00") + " / 100";

            Gfx.SpacedText(g, left, Fonts.Micro, Gfx.A(Pal.Faint, ca), Pad, y - 11f, 1);
            Gfx.SpacedRight(g, right, Fonts.Micro, Gfx.A(Pal.Faint, ca),
                Pad + Content, y - 11f, 1);
        }

        private void DrawOverlayFooter(Graphics g, float ca, Color accent, bool err, bool ok)
        {
            string left = "AES-256 · MEMORY ONLY";
            string right;
            if (err) right = "NO ACTIVE SESSION";
            else if (ok) right = "MOD ACTIVE";
            else right = lastPid > 0 ? "PID " + lastPid : "LOCAL CHANNEL";

            Gfx.SpacedText(g, left, Fonts.Micro, Gfx.A(Pal.Faint, ca), 20f, H - 18f, 1);
            Gfx.SpacedRight(g, right, Fonts.Micro, Gfx.A(err ? Pal.Bad : accent, ca * 0.65f),
                W - 20f, H - 18f, 1);
        }

        // -------------------------------------------------------------- telemetry

        private void RunPreviewInjection()
        {
            try
            {
                Thread.Sleep(420);
                Post(delegate { OnStageLog("found javaw.exe pid " + lastPid); });
                Thread.Sleep(560);
                Post(delegate { OnStageLog("mapped payload at 0x7FF6A1C40000 in pid " + lastPid); });
                Thread.Sleep(820);
                if (previewError)
                {
                    Post(delegate { OnStageLog("OpenProcess(1337) failed: 5"); });
                    Thread.Sleep(120);
                    Post(delegate { OnInjectionFinished(false); });
                    return;
                }
                Post(delegate { OnStageLog("payload ready — mod is live"); });
                Thread.Sleep(260);
                Post(delegate { OnInjectionFinished(true); });
            }
            catch { }
        }

        private static string Ellipsize(Graphics g, string text, Font font, float max)
        {
            if (string.IsNullOrEmpty(text)) return "";
            if (Gfx.Measure(g, text, font) <= max) return text;
            string dots = "...";
            int lo = 0;
            int hi = text.Length;
            while (lo < hi)
            {
                int mid = (lo + hi + 1) / 2;
                if (Gfx.Measure(g, text.Substring(0, mid) + dots, font) <= max) lo = mid;
                else hi = mid - 1;
            }
            return text.Substring(0, lo) + dots;
        }
    }
}
