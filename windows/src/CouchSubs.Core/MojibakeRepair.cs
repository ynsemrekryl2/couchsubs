// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// Bozuk kodlamalı çeviri onarımı (#1551). Yapay zekâ motoru bazen Türkçe harflerin UTF-8 baytlarını Mac Roman ya da
/// Windows-1252/Latin-1 harfleri olarak yazıyor: "Sağ ol" → "Saƒü ol" (ğ = C4 9F; Mac Roman'da C4 = ƒ, 9F = ü),
/// "yapıyor" → "yapƒ±yor" (ı = C4 B1), "gördün" → "g√∂rd√ºn" (ö = C3 B6), Windows'ta "SaÄŸ ol". Onarım baytları geri
/// çevirir: bayt dizisi geçerli bir UTF-8 harfi (U+00A0–U+017F, U+2010–U+203A, €) veriyorsa yerine o yazılır. Gerçek
/// Türkçe metin bozulmaz. Mac/iPhone (MojibakeRepair.swift) ve Android (MojibakeRepair.kt) ile aynı; ortak deneme
/// dosyası core/Tests/CouchSubsCoreTests/Fixtures/mojibake-repair.json.
/// </summary>
public static class MojibakeRepair
{
    /// <summary>Mac Roman'ın 0x80–0xFF harfleri.</summary>
    private static readonly int[] MacRomanHigh =
    [
        0x00C4, 0x00C5, 0x00C7, 0x00C9, 0x00D1, 0x00D6, 0x00DC, 0x00E1, 0x00E0, 0x00E2, 0x00E4, 0x00E3, 0x00E5, 0x00E7, 0x00E9, 0x00E8,
        0x00EA, 0x00EB, 0x00ED, 0x00EC, 0x00EE, 0x00EF, 0x00F1, 0x00F3, 0x00F2, 0x00F4, 0x00F6, 0x00F5, 0x00FA, 0x00F9, 0x00FB, 0x00FC,
        0x2020, 0x00B0, 0x00A2, 0x00A3, 0x00A7, 0x2022, 0x00B6, 0x00DF, 0x00AE, 0x00A9, 0x2122, 0x00B4, 0x00A8, 0x2260, 0x00C6, 0x00D8,
        0x221E, 0x00B1, 0x2264, 0x2265, 0x00A5, 0x00B5, 0x2202, 0x2211, 0x220F, 0x03C0, 0x222B, 0x00AA, 0x00BA, 0x03A9, 0x00E6, 0x00F8,
        0x00BF, 0x00A1, 0x00AC, 0x221A, 0x0192, 0x2248, 0x2206, 0x00AB, 0x00BB, 0x2026, 0x00A0, 0x00C0, 0x00C3, 0x00D5, 0x0152, 0x0153,
        0x2013, 0x2014, 0x201C, 0x201D, 0x2018, 0x2019, 0x00F7, 0x25CA, 0x00FF, 0x0178, 0x2044, 0x20AC, 0x2039, 0x203A, 0xFB01, 0xFB02,
        0x2021, 0x00B7, 0x201A, 0x201E, 0x2030, 0x00C2, 0x00CA, 0x00C1, 0x00CB, 0x00C8, 0x00CD, 0x00CE, 0x00CF, 0x00CC, 0x00D3, 0x00D4,
        0xF8FF, 0x00D2, 0x00DA, 0x00DB, 0x00D9, 0x0131, 0x02C6, 0x02DC, 0x00AF, 0x02D8, 0x02D9, 0x02DA, 0x00B8, 0x02DD, 0x02DB, 0x02C7,
    ];

    /// <summary>Windows-1252'nin 0x80–0x9F harfleri; tanımsız beşi (81 8D 8F 90 9D) Latin-1 gibi denetim karakteri kalır.</summary>
    private static readonly int[] Windows1252Low =
    [
        0x20AC, 0x0081, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x008D, 0x017D, 0x008F,
        0x0090, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x009D, 0x017E, 0x0178,
    ];

    /// <summary>Harf → bayt tabloları: önce Mac Roman, sonra Windows-1252 (Latin-1'in 0x80–0x9F denetim karakterleri dahil).</summary>
    private static readonly Dictionary<int, int>[] Tables = BuildTables();

    private static Dictionary<int, int>[] BuildTables()
    {
        var mac = new Dictionary<int, int>();
        for (var i = 0; i < MacRomanHigh.Length; i++) mac[MacRomanHigh[i]] = 0x80 + i;
        var windows = new Dictionary<int, int>();
        for (var i = 0; i < Windows1252Low.Length; i++) windows[Windows1252Low[i]] = 0x80 + i;
        for (var b = 0xA0; b <= 0xFF; b++) windows[b] = b;
        for (var b = 0x80; b <= 0x9F; b++) windows.TryAdd(b, b);
        return [mac, windows];
    }

    /// <summary>Başlangıç baytından sonra gelmesi gereken devam baytı sayısı (C2–C5: Latin harfleri, E2: tire/tırnak/üç nokta).</summary>
    private static int Continuations(int lead) => lead is >= 0xC2 and <= 0xC5 ? 1 : lead == 0xE2 ? 2 : 0;

    private static bool Acceptable(int value) => value is >= 0xA0 and <= 0x17F or >= 0x2010 and <= 0x203A or 0x20AC;

    private static int[] CodePoints(string text)
    {
        var points = new List<int>(text.Length);
        for (var i = 0; i < text.Length; i++)
        {
            if (char.IsHighSurrogate(text[i]) && i + 1 < text.Length && char.IsLowSurrogate(text[i + 1]))
            {
                points.Add(char.ConvertToUtf32(text[i], text[i + 1]));
                i++;
            }
            else points.Add(text[i]);
        }
        return [.. points];
    }

    // Tek başına kalmış vekil karakter (bozuk metin) olduğu gibi geri yazılır.
    private static string FromCodePoints(IEnumerable<int> points) =>
        string.Concat(points.Select(p => p is >= 0xD800 and <= 0xDFFF ? ((char)p).ToString() : char.ConvertFromUtf32(p)));

    /// <summary>Metnin onarılmış hali; bozuk dizi yoksa metin aynen döner. İki kez bozulmuş metin için en çok üç tur.</summary>
    public static string Repair(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        text = Unescaped(text);
        if (!text.Any(c => c >= 0x80)) return text;
        var points = CodePoints(text);
        for (var round = 0; round < 3; round++)
        {
            var next = RepairOnce(points);
            if (next.SequenceEqual(points)) break;
            points = next;
        }
        return FromCodePoints(points);
    }

    /// <summary>
    /// Çözülmemiş JSON kaçışları (X @bbzzcc85, CS-ZKMCM6, Gemini ekran çevirisi): model Türkçe harfleri <c>\u0131</c> (ı),
    /// <c>\u00fc</c> (ü) diye yazıyor ya da kaçışı iki kez yapıyor (<c>\\u0131</c>); JSON çözümünden sonra metinde düz
    /// <c>\u0131</c> kalıyor, ekranda "f\u0131rsat" görünüyordu. Bir ya da iki ters bölüyle gelen <c>\uXXXX</c> harfine
    /// çevrilir; vekil çifti birleşir. Denetim karakterleri (U+0000–U+001F, U+007F) ve tek kalan vekil çözülmez.
    /// Mac/iPhone (MojibakeRepair.swift) ve Android (MojibakeRepair.kt) aynı.
    /// </summary>
    public static string Unescaped(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        if (!text.Contains("\\u", StringComparison.Ordinal)) return text;
        int? Hex(int start)
        {
            if (start + 4 > text.Length) return null;
            var value = 0;
            for (var i = start; i < start + 4; i++)
            {
                var digit = Uri.IsHexDigit(text[i]) ? Convert.ToInt32(text[i].ToString(), 16) : -1;
                if (digit < 0) return null;
                value = value << 4 | digit;
            }
            return value;
        }
        // \uXXXX ya da \\uXXXX: kaçışın uzunluğu ve değeri.
        (int Length, int Value)? Escape(int index)
        {
            var start = index;
            if (start >= text.Length || text[start] != '\\') return null;
            if (start + 1 < text.Length && text[start + 1] == '\\') start++;
            if (start + 1 >= text.Length || text[start + 1] != 'u') return null;
            var value = Hex(start + 2);
            return value is null ? null : (start + 6 - index, value.Value);
        }
        var output = new System.Text.StringBuilder(text.Length);
        var index = 0;
        while (index < text.Length)
        {
            if (Escape(index) is { } first)
            {
                var value = first.Value;
                if (value is >= 0xD800 and <= 0xDBFF && Escape(index + first.Length) is { } second && second.Value is >= 0xDC00 and <= 0xDFFF)
                {
                    output.Append((char)value).Append((char)second.Value);
                    index += first.Length + second.Length;
                    continue;
                }
                if (value >= 0x20 && value != 0x7F && value is not (>= 0xD800 and <= 0xDFFF))
                {
                    output.Append((char)value);
                    index += first.Length;
                    continue;
                }
            }
            output.Append(text[index]);
            index++;
        }
        return output.ToString();
    }

    private static int[] RepairOnce(int[] points)
    {
        var output = new List<int>(points.Length);
        var index = 0;
        while (index < points.Length)
        {
            var replaced = false;
            foreach (var table in Tables)
            {
                if (!table.TryGetValue(points[index], out var lead)) continue;
                var extra = Continuations(lead);
                if (extra == 0 || index + extra >= points.Length) continue;
                var value = lead & (extra == 1 ? 0x1F : 0x0F);
                var valid = true;
                for (var offset = 1; offset <= extra; offset++)
                {
                    if (!table.TryGetValue(points[index + offset], out var b) || b is < 0x80 or > 0xBF)
                    {
                        valid = false;
                        break;
                    }
                    value = (value << 6) | (b & 0x3F);
                }
                if (valid && Acceptable(value))
                {
                    output.Add(value);
                    index += extra + 1;
                    replaced = true;
                    break;
                }
            }
            if (!replaced)
            {
                output.Add(points[index]);
                index++;
            }
        }
        return [.. output];
    }

    /// <summary>
    /// Onarımdan sonra hâlâ bozuk kodlama izi var mı: yerine geçen karakter (U+FFFD), denetim karakteri (U+0080–U+009F)
    /// ya da ardından devam baytı gelen başlangıç harfi (ƒ√≈¬‚ÃÄÅ). Â ve â Türkçe harf olduğu için başlangıç sayılmaz.
    /// </summary>
    public static bool IsBroken(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        var points = CodePoints(text);
        if (points.Any(p => p == 0xFFFD || p is >= 0x80 and <= 0x9F)) return true;
        for (var index = 0; index < points.Length; index++)
        {
            var point = points[index];
            if (point < 0x80 || point == 0xC2 || point == 0xE2) continue;
            foreach (var table in Tables)
            {
                if (!table.TryGetValue(point, out var lead)) continue;
                var extra = Continuations(lead);
                if (extra == 0 || index + extra >= points.Length) continue;
                var all = true;
                for (var offset = 1; offset <= extra && all; offset++)
                    all = table.TryGetValue(points[index + offset], out var b) && b is >= 0x80 and <= 0xBF;
                if (all) return true;
            }
        }
        return false;
    }
}
