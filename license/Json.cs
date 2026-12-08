// Minimal, dependency-free JSON reader for the license client.
//
// Values map to:
//   object            -> Dictionary<string, object> (ordinal keys)
//   array             -> List<object>
//   string            -> string (UTF-16, \uXXXX escapes and surrogate pairs resolved)
//   number            -> double (invariant culture)
//   true / false      -> bool
//   null              -> null
//
// Parse() never returns a "half parsed" value: malformed input throws
// FormatException, which callers treat as "no usable response".

using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;

namespace Etherial.Lic
{
    public static class Json
    {
        // ---- parsing ---------------------------------------------------------

        public static object Parse(string text)
        {
            if (text == null) throw new FormatException("json: null input");
            Reader reader = new Reader(text);
            reader.SkipWhite();
            object value = reader.ReadValue();
            reader.SkipWhite();
            if (!reader.AtEnd) throw new FormatException("json: trailing characters");
            return value;
        }

        /// <summary>Parses UTF-8 bytes (an optional UTF-8 BOM is skipped).</summary>
        public static object Parse(byte[] utf8)
        {
            if (utf8 == null) throw new FormatException("json: null input");
            int offset = 0;
            if (utf8.Length >= 3 && utf8[0] == 0xEF && utf8[1] == 0xBB && utf8[2] == 0xBF) offset = 3;
            string text;
            try
            {
                text = new UTF8Encoding(false, true).GetString(utf8, offset, utf8.Length - offset);
            }
            catch (DecoderFallbackException error)
            {
                throw new FormatException("json: invalid utf-8", error);
            }
            return Parse(text);
        }

        // ---- typed accessors (never throw, never return null references) -----

        public static string Str(object o)
        {
            string s = o as string;
            return s == null ? "" : s;
        }

        public static bool Bool(object o)
        {
            return o is bool && (bool)o;
        }

        public static double Num(object o)
        {
            if (o is double) return (double)o;
            if (o is int) return (double)(int)o;
            if (o is long) return (double)(long)o;
            if (o is string)
            {
                double parsed;
                if (double.TryParse((string)o, NumberStyles.Float, CultureInfo.InvariantCulture, out parsed)) return parsed;
            }
            return 0.0;
        }

        public static IDictionary<string, object> Obj(object o)
        {
            IDictionary<string, object> map = o as IDictionary<string, object>;
            if (map == null) map = new Dictionary<string, object>(StringComparer.Ordinal);
            return map;
        }

        public static IList<object> Arr(object o)
        {
            IList<object> list = o as IList<object>;
            if (list == null) list = new List<object>();
            return list;
        }

        /// <summary>Member lookup on an object value; null for anything else.</summary>
        public static object Get(object o, string key)
        {
            IDictionary<string, object> map = o as IDictionary<string, object>;
            if (map == null || key == null) return null;
            object found;
            if (map.TryGetValue(key, out found)) return found;
            return null;
        }

        // ---- writing ---------------------------------------------------------

        /// <summary>
        /// Escapes a string for embedding inside JSON quotes (no quotes added).
        /// Everything outside printable ASCII is written as \uXXXX, so request
        /// bodies stay pure ASCII whatever the source string holds.
        /// </summary>
        public static string Escape(string value)
        {
            if (value == null) return "";
            StringBuilder sb = new StringBuilder(value.Length + 8);
            for (int i = 0; i < value.Length; i++)
            {
                char c = value[i];
                switch (c)
                {
                    case '"': sb.Append("\\\""); break;
                    case '\\': sb.Append("\\\\"); break;
                    case '\b': sb.Append("\\b"); break;
                    case '\f': sb.Append("\\f"); break;
                    case '\n': sb.Append("\\n"); break;
                    case '\r': sb.Append("\\r"); break;
                    case '\t': sb.Append("\\t"); break;
                    default:
                        if (c < 0x20 || c > 0x7E)
                        {
                            sb.Append("\\u");
                            sb.Append(((int)c).ToString("x4", CultureInfo.InvariantCulture));
                        }
                        else
                        {
                            sb.Append(c);
                        }
                        break;
                }
            }
            return sb.ToString();
        }

        /// <summary>Escaped string including the surrounding quotes.</summary>
        public static string Q(string value)
        {
            return "\"" + Escape(value) + "\"";
        }

        // ---- reader ----------------------------------------------------------

        private sealed class Reader
        {
            private readonly string _s;
            private int _i;

            public Reader(string s)
            {
                _s = s;
                _i = 0;
            }

            public bool AtEnd
            {
                get { return _i >= _s.Length; }
            }

            public void SkipWhite()
            {
                while (_i < _s.Length)
                {
                    char c = _s[_i];
                    if (c == ' ' || c == '\t' || c == '\r' || c == '\n') _i++;
                    else break;
                }
            }

            public object ReadValue()
            {
                if (_i >= _s.Length) throw new FormatException("json: unexpected end");
                char c = _s[_i];
                if (c == '{') return ReadObject();
                if (c == '[') return ReadArray();
                if (c == '"') return ReadString();
                if (c == 't') { Expect("true"); return true; }
                if (c == 'f') { Expect("false"); return false; }
                if (c == 'n') { Expect("null"); return null; }
                return ReadNumber();
            }

            private object ReadObject()
            {
                Dictionary<string, object> map = new Dictionary<string, object>(StringComparer.Ordinal);
                _i++; // '{'
                SkipWhite();
                if (Peek() == '}') { _i++; return map; }
                while (true)
                {
                    SkipWhite();
                    if (Peek() != '"') throw new FormatException("json: expected key");
                    string key = ReadString();
                    SkipWhite();
                    if (Peek() != ':') throw new FormatException("json: expected ':'");
                    _i++;
                    SkipWhite();
                    map[key] = ReadValue();
                    SkipWhite();
                    char c = Peek();
                    if (c == ',') { _i++; continue; }
                    if (c == '}') { _i++; return map; }
                    throw new FormatException("json: expected ',' or '}'");
                }
            }

            private object ReadArray()
            {
                List<object> list = new List<object>();
                _i++; // '['
                SkipWhite();
                if (Peek() == ']') { _i++; return list; }
                while (true)
                {
                    SkipWhite();
                    list.Add(ReadValue());
                    SkipWhite();
                    char c = Peek();
                    if (c == ',') { _i++; continue; }
                    if (c == ']') { _i++; return list; }
                    throw new FormatException("json: expected ',' or ']'");
                }
            }

            private string ReadString()
            {
                _i++; // opening quote
                StringBuilder sb = null;
                int start = _i;
                while (true)
                {
                    if (_i >= _s.Length) throw new FormatException("json: unterminated string");
                    char c = _s[_i];
                    if (c == '"')
                    {
                        string tail = _s.Substring(start, _i - start);
                        _i++;
                        if (sb == null) return tail;
                        sb.Append(tail);
                        return sb.ToString();
                    }
                    if (c == '\\')
                    {
                        if (sb == null) sb = new StringBuilder();
                        sb.Append(_s, start, _i - start);
                        _i++;
                        if (_i >= _s.Length) throw new FormatException("json: bad escape");
                        char e = _s[_i];
                        _i++;
                        switch (e)
                        {
                            case '"': sb.Append('"'); break;
                            case '\\': sb.Append('\\'); break;
                            case '/': sb.Append('/'); break;
                            case 'b': sb.Append('\b'); break;
                            case 'f': sb.Append('\f'); break;
                            case 'n': sb.Append('\n'); break;
                            case 'r': sb.Append('\r'); break;
                            case 't': sb.Append('\t'); break;
                            case 'u': AppendUnicodeEscape(sb); break;
                            default: throw new FormatException("json: bad escape");
                        }
                        start = _i;
                        continue;
                    }
                    if (c < 0x20) throw new FormatException("json: control character in string");
                    _i++;
                }
            }

            /// <summary>
            /// Reads one \uXXXX escape. A high surrogate immediately followed by
            /// another \uXXXX low surrogate is kept as a proper UTF-16 pair.
            /// </summary>
            private void AppendUnicodeEscape(StringBuilder sb)
            {
                char high = ReadHex4();
                if (char.IsHighSurrogate(high) && _i + 1 < _s.Length && _s[_i] == '\\' && _s[_i + 1] == 'u')
                {
                    int save = _i;
                    _i += 2;
                    char low = ReadHex4();
                    if (char.IsLowSurrogate(low))
                    {
                        sb.Append(high);
                        sb.Append(low);
                        return;
                    }
                    _i = save;
                }
                sb.Append(high);
            }

            private char ReadHex4()
            {
                if (_i + 4 > _s.Length) throw new FormatException("json: short \\u escape");
                int value = 0;
                for (int n = 0; n < 4; n++)
                {
                    char c = _s[_i + n];
                    int digit;
                    if (c >= '0' && c <= '9') digit = c - '0';
                    else if (c >= 'a' && c <= 'f') digit = c - 'a' + 10;
                    else if (c >= 'A' && c <= 'F') digit = c - 'A' + 10;
                    else throw new FormatException("json: bad \\u escape");
                    value = (value << 4) | digit;
                }
                _i += 4;
                return (char)value;
            }

            private object ReadNumber()
            {
                int start = _i;
                if (_i < _s.Length && (_s[_i] == '-' || _s[_i] == '+')) _i++;
                bool digits = false;
                while (_i < _s.Length && IsDigit(_s[_i])) { _i++; digits = true; }
                if (_i < _s.Length && _s[_i] == '.')
                {
                    _i++;
                    while (_i < _s.Length && IsDigit(_s[_i])) { _i++; digits = true; }
                }
                if (digits && _i < _s.Length && (_s[_i] == 'e' || _s[_i] == 'E'))
                {
                    _i++;
                    if (_i < _s.Length && (_s[_i] == '+' || _s[_i] == '-')) _i++;
                    while (_i < _s.Length && IsDigit(_s[_i])) _i++;
                }
                if (!digits) throw new FormatException("json: bad number");
                string token = _s.Substring(start, _i - start);
                double value;
                if (!double.TryParse(token, NumberStyles.Float, CultureInfo.InvariantCulture, out value))
                    throw new FormatException("json: bad number");
                return value;
            }

            private static bool IsDigit(char c)
            {
                return c >= '0' && c <= '9';
            }

            private char Peek()
            {
                if (_i >= _s.Length) throw new FormatException("json: unexpected end");
                return _s[_i];
            }

            private void Expect(string literal)
            {
                if (_i + literal.Length > _s.Length) throw new FormatException("json: bad literal");
                if (string.CompareOrdinal(_s, _i, literal, 0, literal.Length) != 0)
                    throw new FormatException("json: bad literal");
                _i += literal.Length;
            }
        }
    }
}
