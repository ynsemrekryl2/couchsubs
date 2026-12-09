// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// Oturumda bilinen konuşan adlarıyla bozuk okunan konuşan etiketinin onarımı. GTA 6'da renkli ad her karede başka
/// okunuyor, <see cref="OcrNoise"/> kısa kırıntıları atıyordu ama uzun bozuk okunuşlar ("ancic;co:" = Francisco, "Cecal:" =
/// Local, "acai:"; g1257: "Dre Quan:", "IDI VQ)uan:" = Dre'Quan) cümleyle birlikte DeepL'e ve TV'ye yanlış ad olarak
/// gidiyordu (GitHub #1735, Windows beta.125). Etiket en çok üç parçadır; harfleri bilinen adla aynıysa o ada düzeltilir.
/// Altyazı hattı çeviriye giden satırların temiz konuşan adlarını öğrenir (<see cref="Learn"/>). Okunan etiket
/// (<see cref="Repair"/>): bilinen adsa dokunulmaz; temiz büyük harfli adsa (en az 4 harf) ve en az iki satırda geçmiş bir
/// bilinen ada benzerliği en az %60 ise o ada düzeltilir (aynı etiket iki ayrı cümlede okunduysa gerçek addır); harf dışı
/// im taşıyan ya da küçük harfle başlayan etiket bilinen bir ada ya da kenardan kesik parçasına %60 benziyorsa o ada
/// düzeltilir, benzemiyorsa (yalnız tek parçalı etiket) atılır (cümle kalır). Kısa gerçek adlar ("Cal", "Iao") dokunulmaz. Mac/iPhone
/// (SpeakerLabels.swift) ve Android (SpeakerLabels.kt) aynı; ortak deneme dosyası speaker-labels.json.
/// </summary>
public sealed class SpeakerLabels
{
    public const double MinSimilarity = 0.6;
    internal const int Capacity = 64;

    private readonly Dictionary<string, int> known = new(StringComparer.Ordinal);
    private readonly List<string> order = [];
    private readonly Dictionary<string, (string Key, int Sentences)> raw = new(StringComparer.Ordinal);

    public sealed record Fix(string Label, string? Name);

    /// <summary>Çeviriye giden satırın temiz konuşan adı öğrenilir.</summary>
    public void Learn(string source)
    {
        var name = SpeakerPrefix.Parse(source)?.Name;
        if (name is null || !IsClean(name) || name.Count(char.IsLetter) < 3
            || OcrNoise.CommonWords.Contains(name.ToLowerInvariant())) return;
        if (!known.ContainsKey(name))
        {
            order.Add(name);
            if (order.Count > Capacity)
            {
                known.Remove(order[0]);
                order.RemoveAt(0);
            }
        }
        known[name] = known.GetValueOrDefault(name) + 1;
    }

    /// <summary>Etiketi onarılmış satır ve yapılan iş (atıldıysa ad null); değişmediyse fix null.</summary>
    public (string Text, Fix? Fix) Repair(string line)
    {
        var tokens = line.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        // Etiket en çok üç parça ("Dre Quan:", "IDI VQ)uan:"); ilk iki noktayla biten parçada biter.
        var end = Array.FindIndex(tokens, 0, Math.Min(3, tokens.Length), t => t.EndsWith(':') || t.EndsWith('：'));
        if (end < 0 || end + 1 >= tokens.Length) return (line, null);
        var label = string.Join(' ', tokens[..(end + 1)])[..^1];
        if (label.Length == 0 || label.Length > OcrNoise.GarbledLabelChars || !label.Any(char.IsLetter) || known.ContainsKey(label))
            return (line, null);
        var body = string.Join(' ', tokens[(end + 1)..]);
        if (!StartsSentence(body)) return (line, null);
        var letters = Letters(label);
        // Harfleri bilinen bir adla birebir aynı ("Dre Quan" = "Dre'Quan"): yalnız boşluk/im farkı.
        if (letters.Length >= 3 && known.Keys.FirstOrDefault(name => Letters(name) == letters) is { } same)
            return ($"{same}: {body}", new Fix(label, same));
        if (IsClean(label))
        {
            var lower = label.ToLowerInvariant();
            if (letters.Length < 4 || OcrNoise.CommonWords.Contains(lower) || SpeakerPrefix.NotNames.Contains(lower)) return (line, null);
            if (Sentences(label, body) >= 2 || Nearest(label, cut: false, minCount: 2) is not { } fixedName) return (line, null);
            return ($"{fixedName}: {body}", new Fix(label, fixedName));
        }
        if (letters.Length < 3) return (line, null);
        if (Nearest(label, cut: true, minCount: 1) is { } name) return ($"{name}: {body}", new Fix(label, name));
        var marked = label.Any(c => !char.IsLetter(c) && !"'’- ".Contains(c));
        var lowerStart = char.IsLower(label[0]) && !OcrNoise.CommonWords.Contains(label.ToLowerInvariant());
        // Atma yalnız tek parçalı etikette: çok parçalı olan ("you know what:", "Wait, listen:") cümlenin kendisi olabilir.
        if (end != 0 || (!marked && !lowerStart)) return (line, null);
        return (body, new Fix(label, null));
    }

    private static string Letters(string text) => new string(text.Where(char.IsLetter).ToArray()).ToLowerInvariant();

    /// <summary>En çok üç sözcük, her sözcük büyük harfle başlıyor, harf ve kesme/tireden başka im yok.</summary>
    internal static bool IsClean(string label)
    {
        var words = label.Split(' ', StringSplitOptions.RemoveEmptyEntries);
        return words.Length > 0 && words.All(word => char.IsUpper(word[0]) && word.All(c => char.IsLetter(c) || "'’-".Contains(c)));
    }

    private static bool StartsSentence(string body)
    {
        var start = body.TrimStart('"', '\'', '“', '‘', '¿', '¡');
        return start.Length > 0 && char.IsUpper(start[0]) && body.Any(char.IsLower);
    }

    /// <summary>Temiz bilinmeyen etiketin okunduğu ayrı cümle sayısı (bu okuma dahil).</summary>
    private int Sentences(string label, string body)
    {
        var letters = new string(body.Where(char.IsLetter).ToArray()).ToLowerInvariant();
        var key = letters.Length > 12 ? letters[..12] : letters;
        if (raw.Count > Capacity) raw.Clear();
        if (!raw.TryGetValue(label, out var entry))
        {
            raw[label] = (key, 1);
            return 1;
        }
        if (entry.Key != key)
        {
            entry = (key, entry.Sentences + 1);
            raw[label] = entry;
        }
        return entry.Sentences;
    }

    /// <summary>
    /// Etikete en çok benzeyen bilinen ad (benzerlik ≥ <see cref="MinSimilarity"/>); iki ayrı ad aynı benzerlikteyse null.
    /// cut: adın kenardan kesik parçası da (en az 3 harf) karşılaştırılır.
    /// </summary>
    private string? Nearest(string label, bool cut, int minCount)
    {
        var core = new string(label.Where(char.IsLetter).ToArray()).ToLowerInvariant();
        string? best = null;
        var bestScore = 0.0;
        var tie = false;
        foreach (var (name, count) in known)
        {
            if (count < minCount) continue;
            var full = new string(name.Where(char.IsLetter).ToArray()).ToLowerInvariant();
            var score = Similarity(core, full);
            if (cut)
            {
                var shortest = Math.Max(3, core.Length - 1);
                for (var length = shortest; length < full.Length; length++)
                {
                    score = Math.Max(score, Similarity(core, full[..length]));
                    score = Math.Max(score, Similarity(core, full[^length..]));
                }
            }
            if (score < MinSimilarity - 1e-9) continue;
            if (best is null || score > bestScore + 1e-9)
            {
                best = name;
                bestScore = score;
                tie = false;
            }
            else if (Math.Abs(score - bestScore) <= 1e-9) tie = true;
        }
        return tie ? null : best;
    }

    /// <summary>1 - düzenleme uzaklığı / uzun olanın uzunluğu.</summary>
    internal static double Similarity(string a, string b)
    {
        var longest = Math.Max(a.Length, b.Length);
        if (longest == 0) return 1;
        var previous = Enumerable.Range(0, b.Length + 1).ToArray();
        for (var i = 1; i <= a.Length; i++)
        {
            var current = new int[b.Length + 1];
            current[0] = i;
            for (var j = 1; j <= b.Length; j++)
                current[j] = Math.Min(Math.Min(previous[j] + 1, current[j - 1] + 1), previous[j - 1] + (a[i - 1] == b[j - 1] ? 0 : 1));
            previous = current;
        }
        return 1 - (double)previous[b.Length] / longest;
    }
}
