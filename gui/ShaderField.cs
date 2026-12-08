// Etherial injector — tiny software "shader" for the background.
//
// A real GPU shader would mean dragging a D3D/OpenGL surface into the middle
// of a GDI+ window. For a 438x430 shell that is overkill (and slower than the
// rest of the UI). Instead we evaluate a small domain-warped field at ~120x118
// and let GDI+ bilinear-upscale it. It costs very little and gives the same
// slow, liquid aurora the rest of the design is built around.
//
// C# 5 / .NET Framework 4.x (in-box csc.exe).

using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;

namespace Etherial.Gui
{
    internal sealed class ShaderField : IDisposable
    {
        private const int SW = 120;
        private const int SH = 118;

        private readonly Bitmap bitmap;
        private readonly byte[] pixels = new byte[SW * SH * 4];

        public ShaderField()
        {
            bitmap = new Bitmap(SW, SH, PixelFormat.Format32bppArgb);
        }

        public Bitmap Bitmap
        {
            get { return bitmap; }
        }

        public void Render(float time)
        {
            float cx1 = 0.16f + 0.10f * (float)Math.Sin(time * 0.11f);
            float cy1 = 0.02f + 0.06f * (float)Math.Cos(time * 0.09f);
            float cx2 = 0.91f + 0.07f * (float)Math.Cos(time * 0.07f + 1.4f);
            float cy2 = 0.72f + 0.08f * (float)Math.Sin(time * 0.08f + 0.7f);
            float drift = time * 0.14f;

            for (int y = 0; y < SH; y++)
            {
                float v = y / (float)(SH - 1);
                for (int x = 0; x < SW; x++)
                {
                    float u = x / (float)(SW - 1);
                    float nx = (u - 0.5f) * 1.8f;
                    float ny = (v - 0.5f) * 1.8f;

                    // domain-warped sin field: cheap, but smooth enough to read
                    // as a liquid ribbon once it is upscaled.
                    float w1 = (float)Math.Sin(nx * 2.5f + drift + 1.10f *
                        (float)Math.Sin(ny * 1.9f - drift * 0.8f));
                    float w2 = (float)Math.Cos(ny * 3.2f - drift * 0.85f + 0.85f *
                        (float)Math.Cos(nx * 1.7f + drift * 0.55f));
                    float warp = w1 * 0.5f + w2 * 0.5f;

                    float ribbon = (float)Math.Exp(-Math.Pow(
                        (v - 0.36f - 0.13f * (float)Math.Sin(u * 3.0f + drift * 0.7f)
                         + 0.06f * warp) / 0.19f, 2.0));
                    float ribbon2 = (float)Math.Exp(-Math.Pow(
                        (v - 0.78f - 0.08f * (float)Math.Sin(u * 2.3f - drift * 0.55f)
                         + 0.04f * warp) / 0.13f, 2.0));

                    float flow = 0.5f + 0.5f * warp;
                    float g1 = (float)Math.Exp(-(
                        (u - cx1) * (u - cx1) * 7.0f +
                        (v - cy1) * (v - cy1) * 5.2f));
                    float g2 = (float)Math.Exp(-(
                        (u - cx2) * (u - cx2) * 5.4f +
                        (v - cy2) * (v - cy2) * 7.5f));

                    float energy = 0.065f + ribbon * (0.25f + 0.14f * flow)
                                 + ribbon2 * 0.10f + g1 * 0.34f + g2 * 0.18f;

                    float r = 5.0f + energy * 16.0f + g2 * 4.0f + ribbon2 * 2.0f;
                    float g = 7.0f + energy * 46.0f + ribbon * 5.0f + ribbon2 * 6.0f;
                    float b = 10.0f + energy * 60.0f + ribbon * 10.0f + ribbon2 * 12.0f + g2 * 9.0f;

                    // Keep the corners almost black; the ribbon owns the middle.
                    float vignette = 1.0f - 0.55f * (nx * nx + ny * ny);
                    if (vignette < 0.2f) vignette = 0.2f;
                    r *= vignette;
                    g *= vignette;
                    b *= vignette;

                    int o = (y * SW + x) * 4;
                    pixels[o] = Clamp(b);
                    pixels[o + 1] = Clamp(g);
                    pixels[o + 2] = Clamp(r);
                    pixels[o + 3] = 255;
                }
            }

            BitmapData data = bitmap.LockBits(new Rectangle(0, 0, SW, SH),
                ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            try
            {
                Marshal.Copy(pixels, 0, data.Scan0, pixels.Length);
            }
            finally
            {
                bitmap.UnlockBits(data);
            }
        }

        private static byte Clamp(float v)
        {
            int i = (int)v;
            if (i < 0) i = 0;
            if (i > 255) i = 255;
            return (byte)i;
        }

        public void Dispose()
        {
            bitmap.Dispose();
        }
    }
}
