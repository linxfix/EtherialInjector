// License client for the EtherialGost license API.
//
// C# 5 port of injector/src/license.rs (which itself ports the original
// Java LicenseClient). Same protocol, same on-disk state format, so a
// session created by any of the clients keeps working with the others.
//
// Flow:
//   1. If a refresh token is saved in %LOCALAPPDATA%\EtherialGost\task.txt,
//      refresh it silently and validate the session.
//   2. Otherwise run the Telegram device-authorization flow:
//        POST /auth/device/start -> device_code + user_code
//        show user_code, poll /auth/device/poll until "approved"
//   3. Validate the session:
//        POST /auth/challenge    -> challenge string
//        sign it with ECDSA P-256 / SHA-256 (raw r||s)
//        POST /auth/verify
//        POST /licenses/validate -> { valid, plan }
//
// NOTE: not a single network call happens during construction; Check() is
// blocking and meant to run on a worker thread.

using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

namespace Etherial.Lic
{
    public sealed class LicenseClient
    {
        public const string ApiBase = "https://etherialgost-license-api.etherial-dlc.workers.dev/api/v1";
        public const string BotName = "@EtherialDlcGostbot";
        public const string BotUrl = "https://t.me/EtherialDlcGostbot";

        private const string StoreMagic = "ETG1";
        private const int ConnectTimeoutMs = 8000;
        private const int ReadTimeoutMs = 20000;
        private const int Attempts = 3;

        // BCRYPT_ECDSA_PRIVATE_P256_MAGIC, little endian in the CNG blob
        // (verified against CngKey.Export(CngKeyBlobFormat.EccPrivateBlob)).
        private const uint EccPrivateBlobMagic = 0x32534345;

        // ---- user facing text (kept as \uXXXX so this file stays ASCII) -----

        private const string MsgActivateFirst =
            "\u0412 \u0431\u043E\u0442\u0435 \u0441\u043D\u0430\u0447\u0430\u043B\u0430 \u0430\u043A\u0442\u0438\u0432\u0438\u0440\u0443\u0439\u0442\u0435 \u043A\u043B\u044E\u0447, \u0437\u0430\u0442\u0435\u043C \u043D\u0430\u0436\u043C\u0438\u0442\u0435 \u00AB\u041F\u0440\u043E\u0432\u0435\u0440\u0438\u0442\u044C \u043B\u0438\u0446\u0435\u043D\u0437\u0438\u044E\u00BB \u0435\u0449\u0451 \u0440\u0430\u0437.";
        private const string MsgRejected = "Telegram-\u043F\u043E\u0434\u0442\u0432\u0435\u0440\u0436\u0434\u0435\u043D\u0438\u0435 \u043E\u0442\u043A\u043B\u043E\u043D\u0435\u043D\u043E.";
        private const string MsgExpired = "\u041A\u043E\u0434 \u043F\u043E\u0434\u0442\u0432\u0435\u0440\u0436\u0434\u0435\u043D\u0438\u044F \u0438\u0441\u0442\u0451\u043A. \u041D\u0430\u0447\u043D\u0438\u0442\u0435 \u0432\u0445\u043E\u0434 \u0435\u0449\u0451 \u0440\u0430\u0437.";
        private const string MsgNotActive = "\u041B\u0438\u0446\u0435\u043D\u0437\u0438\u044F \u043D\u0435 \u0430\u043A\u0442\u0438\u0432\u043D\u0430. \u0410\u043A\u0442\u0438\u0432\u0438\u0440\u0443\u0439\u0442\u0435 \u043A\u043B\u044E\u0447 \u0432 Telegram-\u0431\u043E\u0442\u0435.";
        private const string MsgServerDown = "\u0421\u0435\u0440\u0432\u0435\u0440 \u043B\u0438\u0446\u0435\u043D\u0437\u0438\u0439 \u043D\u0435\u0434\u043E\u0441\u0442\u0443\u043F\u0435\u043D.";
        private const string MsgBadKey = "\u041D\u0435 \u0443\u0434\u0430\u043B\u043E\u0441\u044C \u0437\u0430\u0433\u0440\u0443\u0437\u0438\u0442\u044C \u043A\u043B\u044E\u0447 \u0443\u0441\u0442\u0440\u043E\u0439\u0441\u0442\u0432\u0430.";
        private const string MsgActivePrefix = "\u041B\u0438\u0446\u0435\u043D\u0437\u0438\u044F \u0430\u043A\u0442\u0438\u0432\u043D\u0430 \u00B7 ";

        private const string MsgProgressSession = "\u041F\u0440\u043E\u0432\u0435\u0440\u043A\u0430 \u0441\u043E\u0445\u0440\u0430\u043D\u0451\u043D\u043D\u043E\u0439 \u043B\u0438\u0446\u0435\u043D\u0437\u0438\u0438...";
        private const string MsgProgressRefresh = "\u041E\u0431\u043D\u043E\u0432\u043B\u0435\u043D\u0438\u0435 \u0441\u0435\u0441\u0441\u0438\u0438...";
        private const string MsgProgressStart = "\u0417\u0430\u043F\u0440\u043E\u0441 \u043A\u043E\u0434\u0430 \u043F\u043E\u0434\u0442\u0432\u0435\u0440\u0436\u0434\u0435\u043D\u0438\u044F...";
        private const string MsgProgressBot = "\u041E\u0442\u043F\u0440\u0430\u0432\u044C\u0442\u0435 \u043A\u043E\u0434 \u0431\u043E\u0442\u0443 @EtherialDlcGostbot \u0432 Telegram.";
        private const string MsgProgressWait = "\u041E\u0436\u0438\u0434\u0430\u043D\u0438\u0435 \u043F\u043E\u0434\u0442\u0432\u0435\u0440\u0436\u0434\u0435\u043D\u0438\u044F \u0432 Telegram...";
        private const string MsgProgressSign = "\u041F\u0440\u043E\u0432\u0435\u0440\u043A\u0430 \u043F\u043E\u0434\u043F\u0438\u0441\u0438 \u0443\u0441\u0442\u0440\u043E\u0439\u0441\u0442\u0432\u0430...";
        private const string MsgProgressLicense = "\u041F\u0440\u043E\u0432\u0435\u0440\u043A\u0430 \u043B\u0438\u0446\u0435\u043D\u0437\u0438\u0438...";

        private State _state;
        private string _plan = "";

        public Action<string> CodeShown;
        public Action<string> Progress;
        public Action<bool, string> Finished;

        /// <summary>Loads the saved session from disk (no network access).</summary>
        public LicenseClient()
        {
            _state = Load();
        }

        public bool HasSavedSession
        {
            get { return _state.RefreshToken.Length > 0; }
        }

        /// <summary>Plan from the last successful check, or "".</summary>
        public string Plan
        {
            get { return _plan; }
        }

        // ---- entry point -----------------------------------------------------

        /// <summary>Blocking license check; run it on a worker thread.</summary>
        public void Check()
        {
            try
            {
                // A legacy/incompatible stored key (e.g. PKCS8 from the old Java
                // client, or garbage) cannot be used: reset and re-authorize.
                if (_state.PrivateKey.Length > 0 && !KeyOk())
                {
                    _state = new State();
                    Erase();
                }

                if (_state.RefreshToken.Length > 0)
                {
                    EmitProgress(MsgProgressSession);
                    try
                    {
                        string message = ValidateSession();
                        EmitFinished(true, message);
                        return;
                    }
                    catch (ApiError error)
                    {
                        if (error.Status == 403 && error.Code == "LICENSE_INVALID")
                        {
                            EmitFinished(false, MsgActivateFirst);
                            return;
                        }
                        if (error.Status != 401 && error.Status != 410)
                        {
                            EmitFinished(false, error.Message);
                            return;
                        }
                        _state.RefreshToken = "";
                        Erase();
                    }
                }

                string result = Authorize();
                EmitFinished(true, result);
            }
            catch (ApiError error)
            {
                EmitFinished(false, error.Message);
            }
            catch (Exception)
            {
                EmitFinished(false, MsgServerDown);
            }
        }

        // ---- device authorization -------------------------------------------

        private string Authorize()
        {
            EnsureKeyPair();

            EmitProgress(MsgProgressStart);
            string jwk = "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":" + Json.Q(_state.X) +
                         ",\"y\":" + Json.Q(_state.Y) + ",\"ext\":true,\"key_ops\":[\"verify\"]}";
            string startBody = "{\"device_name\":" + Json.Q(DeviceName()) + ",\"public_jwk\":" + jwk + "}";
            IDictionary<string, object> started = Json.Obj(Post("/auth/device/start", startBody, null));

            string deviceCode = Json.Str(Json.Get(started, "device_code"));
            string userCode = Json.Str(Json.Get(started, "user_code"));
            EmitCode(userCode);
            EmitProgress(MsgProgressBot);

            DateTime deadline = DeadlineOf(Json.Str(Json.Get(started, "expires_at")));
            object intervalValue = Json.Get(started, "interval");
            int pollInterval = intervalValue is double ? (int)(double)intervalValue : 5;
            if (pollInterval < 3) pollInterval = 3;

            int delay = pollInterval;
            IDictionary<string, object> tokens = null;

            try
            {
                while (DateTime.UtcNow < deadline)
                {
                    double remaining = (deadline - DateTime.UtcNow).TotalSeconds;
                    if (remaining <= delay) break;
                    Thread.Sleep(delay * 1000);

                    IDictionary<string, object> polled;
                    try
                    {
                        string pollBody = "{\"device_code\":" + Json.Q(deviceCode) + "}";
                        polled = Json.Obj(Post("/auth/device/poll", pollBody, null));
                    }
                    catch (ApiError error)
                    {
                        if (error.Status == 410 && error.Code == "AUTHORIZATION_EXPIRED") break;
                        if (error.Status != 429) throw;
                        delay = pollInterval < 5 ? 5 : pollInterval;
                        continue;
                    }

                    delay = pollInterval;
                    string status = Json.Str(Json.Get(polled, "status"));
                    if (status == "approved")
                    {
                        tokens = polled;
                        break;
                    }
                    if (status != "authorization_pending")
                    {
                        throw new ApiError(0, "REJECTED", MsgRejected);
                    }
                    EmitProgress(MsgProgressWait);
                }
            }
            finally
            {
                EmitCode("");
            }

            if (tokens == null) throw new ApiError(0, "TIMEOUT", MsgExpired);

            _state.RefreshToken = Json.Str(Json.Get(tokens, "refresh_token"));
            Save(_state);
            return ValidateSessionWith(Json.Str(Json.Get(tokens, "access_token")));
        }

        // ---- session validation ---------------------------------------------

        private string ValidateSession()
        {
            EmitProgress(MsgProgressRefresh);
            string body = "{\"refresh_token\":" + Json.Q(_state.RefreshToken) + "}";
            IDictionary<string, object> refreshed = Json.Obj(Post("/sessions/refresh", body, null));

            _state.RefreshToken = Json.Str(Json.Get(refreshed, "refresh_token"));
            Save(_state);
            return ValidateSessionWith(Json.Str(Json.Get(refreshed, "access_token")));
        }

        private string ValidateSessionWith(string access)
        {
            EmitProgress(MsgProgressSign);
            IDictionary<string, object> challengeData = Json.Obj(Post("/auth/challenge", "{}", access));
            string challenge = Json.Str(Json.Get(challengeData, "challenge"));

            byte[] signature = Sign(Encoding.UTF8.GetBytes(challenge));
            string verifyBody = "{\"challenge\":" + Json.Q(challenge) +
                                ",\"signature\":" + Json.Q(EncodeBase64Url(signature)) + "}";
            Post("/auth/verify", verifyBody, access);

            EmitProgress(MsgProgressLicense);
            IDictionary<string, object> license = Json.Obj(Post("/licenses/validate", "{}", access));
            if (!Json.Bool(Json.Get(license, "valid")))
            {
                throw new ApiError(0, "LICENSE_INVALID", MsgNotActive);
            }

            string plan = Json.Str(Json.Get(license, "plan"));
            _plan = plan;
            return MsgActivePrefix + plan;
        }

        // ---- device key (ECDSA P-256) ---------------------------------------

        private void EnsureKeyPair()
        {
            if (_state.PrivateKey.Length > 0 && _state.X.Length > 0 && _state.Y.Length > 0) return;

            CngKeyCreationParameters parameters = new CngKeyCreationParameters();
            parameters.Provider = CngProvider.MicrosoftSoftwareKeyStorageProvider;
            parameters.ExportPolicy = CngExportPolicies.AllowPlaintextExport;
            parameters.KeyUsage = CngKeyUsages.Signing;

            using (CngKey key = CngKey.Create(CngAlgorithm.ECDsaP256, null, parameters))
            {
                // BCRYPT_ECCKEY_BLOB: magic(4) cbKey(4) X(cb) Y(cb) d(cb), cb = 32.
                byte[] blob = key.Export(CngKeyBlobFormat.EccPrivateBlob);
                if (blob.Length != 104) throw new ApiError(0, "KEY", MsgBadKey);

                byte[] x = new byte[32];
                byte[] y = new byte[32];
                byte[] d = new byte[32];
                Array.Copy(blob, 8, x, 0, 32);
                Array.Copy(blob, 40, y, 0, 32);
                Array.Copy(blob, 72, d, 0, 32);

                // privateKey: standard base64 of the raw scalar (Rust/Java agree).
                _state.PrivateKey = Convert.ToBase64String(d);
                _state.X = EncodeBase64Url(x);
                _state.Y = EncodeBase64Url(y);
            }

            Save(_state);
        }

        /// <summary>Signs with ECDSA P-256 / SHA-256, returning raw r||s (64 bytes).</summary>
        private byte[] Sign(byte[] data)
        {
            byte[] d = DecodeBase64(_state.PrivateKey);
            byte[] x = DecodeBase64Url(_state.X);
            byte[] y = DecodeBase64Url(_state.Y);
            if (d == null || d.Length != 32 || x == null || x.Length != 32 || y == null || y.Length != 32)
            {
                throw new ApiError(0, "KEY", MsgBadKey);
            }

            byte[] blob = new byte[104];
            WriteUInt32(blob, 0, EccPrivateBlobMagic);
            WriteUInt32(blob, 4, 32);
            Array.Copy(x, 0, blob, 8, 32);
            Array.Copy(y, 0, blob, 40, 32);
            Array.Copy(d, 0, blob, 72, 32);

            CngKey key = null;
            try
            {
                key = CngKey.Import(blob, CngKeyBlobFormat.EccPrivateBlob);
                using (ECDsaCng ecdsa = new ECDsaCng(key))
                {
                    return ecdsa.SignData(data);
                }
            }
            catch (CryptographicException)
            {
                throw new ApiError(0, "KEY", MsgBadKey);
            }
            catch (ArgumentException)
            {
                throw new ApiError(0, "KEY", MsgBadKey);
            }
            finally
            {
                if (key != null) key.Dispose();
            }
        }

        private bool KeyOk()
        {
            byte[] raw = DecodeBase64(_state.PrivateKey);
            return raw != null && raw.Length == 32;
        }

        // ---- HTTP ------------------------------------------------------------

        private static object Post(string path, string body, string bearer)
        {
            for (int attempt = 0; attempt < Attempts; attempt++)
            {
                if (attempt > 0) Thread.Sleep(300 * attempt);
                try
                {
                    return PostOnce(path, body, bearer);
                }
                catch (TransportError)
                {
                    // Retry only transport failures; API errors are final.
                }
            }
            throw new ApiError(0, "NETWORK", MsgServerDown);
        }

        private static object PostOnce(string path, string body, string bearer)
        {
            EnableTls();

            string url = ApiBase + path;
            byte[] payload = Encoding.UTF8.GetBytes(body);

            HttpWebRequest request = (HttpWebRequest)WebRequest.Create(url);
            request.Method = "POST";
            request.ContentType = "application/json";
            request.Accept = "application/json";
            request.UserAgent = "EtherialInjector";
            request.Timeout = ConnectTimeoutMs;      // connect + response headers
            request.ReadWriteTimeout = ReadTimeoutMs; // body transfer
            request.AllowAutoRedirect = true;
            if (bearer != null && bearer.Length > 0)
            {
                request.Headers["Authorization"] = "Bearer " + bearer;
            }
            request.ContentLength = payload.Length;

            try
            {
                using (Stream stream = request.GetRequestStream())
                {
                    stream.Write(payload, 0, payload.Length);
                }
            }
            catch (WebException error)
            {
                throw new TransportError("license request failed", error);
            }
            catch (IOException error)
            {
                throw new TransportError("license request failed", error);
            }

            HttpWebResponse response = null;
            int status;
            string text;
            try
            {
                try
                {
                    response = (HttpWebResponse)request.GetResponse();
                }
                catch (WebException error)
                {
                    response = error.Response as HttpWebResponse;
                    if (response == null) throw new TransportError("license request failed", error);
                }

                status = (int)response.StatusCode;
                text = ReadBody(response);
            }
            catch (TransportError)
            {
                throw;
            }
            catch (Exception error)
            {
                throw new TransportError("license response failed", error);
            }
            finally
            {
                if (response != null) response.Close();
            }

            object root = null;
            try
            {
                root = Json.Parse(text);
            }
            catch (FormatException)
            {
                root = null;
            }

            if (status < 200 || status >= 300 || !Json.Bool(Json.Get(root, "success")))
            {
                object error = Json.Get(root, "error");
                string code = Json.Str(Json.Get(error, "code"));
                string message = Json.Str(Json.Get(error, "message"));
                if (code.Length == 0) code = "API_ERROR";
                if (message.Length == 0) message = MsgServerDown;
                throw new ApiError(status, code, message);
            }

            return Json.Get(root, "data");
        }

        private static string ReadBody(HttpWebResponse response)
        {
            try
            {
                using (Stream stream = response.GetResponseStream())
                {
                    if (stream == null) return "";
                    using (StreamReader reader = new StreamReader(stream, Encoding.UTF8))
                    {
                        return reader.ReadToEnd();
                    }
                }
            }
            catch (Exception)
            {
                return "";
            }
        }

        private static void EnableTls()
        {
            try
            {
                ServicePointManager.SecurityProtocol =
                    ServicePointManager.SecurityProtocol | SecurityProtocolType.Tls12;
            }
            catch (Exception)
            {
                // Older runtimes: leave the default protocol stack alone.
            }
        }

        // ---- storage ---------------------------------------------------------

        private static string StorePath()
        {
            string baseDir = Environment.GetEnvironmentVariable("LOCALAPPDATA");
            if (string.IsNullOrEmpty(baseDir)) baseDir = Environment.GetEnvironmentVariable("USERPROFILE");
            if (string.IsNullOrEmpty(baseDir)) baseDir = ".";
            return Path.Combine(Path.Combine(baseDir, "EtherialGost"), "task.txt");
        }

        // "ETG1.<b64url privateKey>.<b64url x>.<b64url y>.<b64url refreshToken>"
        private static string EncodeState(State state)
        {
            return StoreMagic +
                   "." + EncodeBase64Url(Encoding.UTF8.GetBytes(state.PrivateKey)) +
                   "." + EncodeBase64Url(Encoding.UTF8.GetBytes(state.X)) +
                   "." + EncodeBase64Url(Encoding.UTF8.GetBytes(state.Y)) +
                   "." + EncodeBase64Url(Encoding.UTF8.GetBytes(state.RefreshToken));
        }

        private static State DecodeState(string text)
        {
            if (text == null) return null;
            string trimmed = text.Trim();
            if (trimmed.Length == 0) return null;

            if (trimmed.StartsWith(StoreMagic + ".", StringComparison.Ordinal))
            {
                string rest = trimmed.Substring(StoreMagic.Length + 1);
                string[] parts = rest.Split('.');
                if (parts.Length != 4) return null;

                string[] decoded = new string[4];
                for (int i = 0; i < 4; i++)
                {
                    byte[] bytes = DecodeBase64Url(parts[i]);
                    if (bytes == null) return null;
                    try
                    {
                        decoded[i] = new UTF8Encoding(false, true).GetString(bytes);
                    }
                    catch (Exception)
                    {
                        return null;
                    }
                }

                State state = new State();
                state.PrivateKey = decoded[0];
                state.X = decoded[1];
                state.Y = decoded[2];
                state.RefreshToken = decoded[3];
                return state;
            }

            // Legacy JSON (the old license.json) migrates transparently.
            try
            {
                object root = Json.Parse(trimmed);
                IDictionary<string, object> obj = Json.Obj(root);
                if (obj.Count == 0) return null;

                State state = new State();
                state.PrivateKey = Json.Str(Json.Get(obj, "privateKey"));
                state.X = Json.Str(Json.Get(obj, "x"));
                state.Y = Json.Str(Json.Get(obj, "y"));
                state.RefreshToken = Json.Str(Json.Get(obj, "refreshToken"));
                return state;
            }
            catch (FormatException)
            {
                return null;
            }
        }

        private static State Load()
        {
            try
            {
                string path = StorePath();
                if (!File.Exists(path)) return new State();
                string text = File.ReadAllText(path, Encoding.UTF8);
                State state = DecodeState(text);
                return state == null ? new State() : state;
            }
            catch (Exception)
            {
                return new State();
            }
        }

        private static void Save(State state)
        {
            string path = StorePath();
            string directory = Path.GetDirectoryName(path);
            try
            {
                if (!string.IsNullOrEmpty(directory)) Directory.CreateDirectory(directory);
            }
            catch (Exception)
            {
            }

            string temporary = path + ".tmp";
            try
            {
                File.WriteAllText(temporary, EncodeState(state), new UTF8Encoding(false));
                if (File.Exists(path)) File.Replace(temporary, path, null);
                else File.Move(temporary, path);
            }
            catch (Exception)
            {
                try
                {
                    if (File.Exists(temporary)) File.Delete(temporary);
                }
                catch (Exception)
                {
                }
            }

            // One-time cleanup: drop a legacy license.json sitting next to it.
            try
            {
                if (!string.IsNullOrEmpty(directory))
                {
                    string legacy = Path.Combine(directory, "license.json");
                    if (File.Exists(legacy)) File.Delete(legacy);
                }
            }
            catch (Exception)
            {
            }
        }

        private static void Erase()
        {
            try
            {
                string path = StorePath();
                if (File.Exists(path)) File.Delete(path);
            }
            catch (Exception)
            {
            }
        }

        // ---- helpers ---------------------------------------------------------

        private static string DeviceName()
        {
            string name = Environment.GetEnvironmentVariable("COMPUTERNAME");
            return string.IsNullOrEmpty(name) ? "Windows device" : name;
        }

        private static DateTime DeadlineOf(string expiresAt)
        {
            if (!string.IsNullOrEmpty(expiresAt))
            {
                DateTime parsed;
                if (DateTime.TryParse(expiresAt, CultureInfo.InvariantCulture,
                        DateTimeStyles.AdjustToUniversal | DateTimeStyles.AssumeUniversal, out parsed))
                {
                    DateTime now = DateTime.UtcNow;
                    return parsed > now ? parsed : now;
                }

                double seconds;
                if (TryParseIsoDuration(expiresAt, out seconds))
                {
                    return DateTime.UtcNow.AddSeconds(seconds);
                }
            }
            return DateTime.UtcNow.AddSeconds(300);
        }

        // Minimal ISO-8601 duration parser for "PT#S" / "PT#M#S".
        private static bool TryParseIsoDuration(string text, out double seconds)
        {
            seconds = 0;
            if (text == null || !text.StartsWith("PT", StringComparison.Ordinal)) return false;
            double secs = 0;
            double mins = 0;
            string number = "";
            bool any = false;
            for (int i = 2; i < text.Length; i++)
            {
                char c = text[i];
                if ((c >= '0' && c <= '9') || c == '.')
                {
                    number += c;
                }
                else if (c == 'S')
                {
                    secs = ParseDouble(number);
                    number = "";
                    any = true;
                }
                else if (c == 'M')
                {
                    mins = ParseDouble(number);
                    number = "";
                    any = true;
                }
            }
            if (!any) return false;
            seconds = mins * 60.0 + secs;
            return true;
        }

        private static double ParseDouble(string text)
        {
            double value;
            if (double.TryParse(text, NumberStyles.Float, CultureInfo.InvariantCulture, out value)) return value;
            return 0.0;
        }

        private static void WriteUInt32(byte[] buffer, int offset, uint value)
        {
            buffer[offset] = (byte)(value & 0xFF);
            buffer[offset + 1] = (byte)((value >> 8) & 0xFF);
            buffer[offset + 2] = (byte)((value >> 16) & 0xFF);
            buffer[offset + 3] = (byte)((value >> 24) & 0xFF);
        }

        private static string EncodeBase64Url(byte[] value)
        {
            return Convert.ToBase64String(value).TrimEnd('=').Replace('+', '-').Replace('/', '_');
        }

        private static byte[] DecodeBase64Url(string value)
        {
            if (value == null) return null;
            string text = value.Trim().Replace('-', '+').Replace('_', '/');
            int remainder = text.Length % 4;
            if (remainder == 1) return null;
            if (remainder == 2) text += "==";
            else if (remainder == 3) text += "=";
            try
            {
                return Convert.FromBase64String(text);
            }
            catch (FormatException)
            {
                return null;
            }
        }

        private static byte[] DecodeBase64(string value)
        {
            if (value == null) return null;
            try
            {
                return Convert.FromBase64String(value.Trim());
            }
            catch (FormatException)
            {
                return null;
            }
        }

        private void EmitCode(string code)
        {
            Action<string> callback = CodeShown;
            if (callback == null) return;
            try
            {
                callback(code);
            }
            catch (Exception)
            {
            }
        }

        private void EmitProgress(string line)
        {
            Action<string> callback = Progress;
            if (callback == null) return;
            try
            {
                callback(line);
            }
            catch (Exception)
            {
            }
        }

        private void EmitFinished(bool valid, string message)
        {
            Action<bool, string> callback = Finished;
            if (callback == null) return;
            try
            {
                callback(valid, message);
            }
            catch (Exception)
            {
            }
        }

        // ---- internal types --------------------------------------------------

        private sealed class State
        {
            public string PrivateKey = "";
            public string X = "";
            public string Y = "";
            public string RefreshToken = "";
        }

        private sealed class ApiError : Exception
        {
            public readonly int Status;
            public readonly string Code;

            public ApiError(int status, string code, string message)
                : base(message)
            {
                Status = status;
                Code = code;
            }
        }

        private sealed class TransportError : Exception
        {
            public TransportError(string message, Exception inner)
                : base(message, inner)
            {
            }
        }
    }
}
