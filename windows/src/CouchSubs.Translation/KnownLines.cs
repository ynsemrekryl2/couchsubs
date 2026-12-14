// SPDX-License-Identifier: AGPL-3.0-only

using System.IO.Compression;
using System.Text;
using System.Text.Json;
using CouchSubs.Core;

namespace CouchSubs.Translation;

/// <summary>
/// Oyunun bilinen altyazı satırları (Mac: CouchSubsCore/KnownLines.swift; Android: KnownLines.kt; aynı kurallar ve
/// eşikler, ortak deneme verisi core/Tests/CouchSubsCoreTests/Fixtures/known-lines.json). Altyazı alanında okunan yazı
/// oyunun metin dökümünün diyalog satırlarında yoksa tabela, telefon mesajı ya da HUD yazısıdır ve gösterilmez. Küme
/// (tools/packs/knownlines.py) İngilizce metin taşımaz: yalnız <see cref="PackKey"/> anahtarları ve <see cref="PackFuzzy"/>
/// imzaları. Dosya: gzip'li JSON {"format":1,"kind":"known","id","title","count","keys","fuzzy"}; keys sıralı u64
/// anahtarların 8 baytlık little-endian dizisi (base64). Kimlik "-known" ile biter.
/// <para>
/// Satır kuralları: konuşan adı atılır. Adsız satır en çok <see cref="SpokenWords"/> sözcükse küçük harf ve cümle
/// noktalaması ister, her uzunlukta da tümü büyük harfli ve noktalamasız olamaz (tabela "OPEN", "NO PARKING" dökümde de
/// birinin cümlesi olarak geçiyor). En çok <see cref="ShortWords"/> sözcüklü satır yalnız tam anahtarla; daha uzunu tam
/// anahtarla, cümle cümle, tek OCR düzeltmesiyle ya da bulanık imzayla bulunur.
/// </para>
/// </summary>
public sealed class KnownLines
{
    public const int ShortWords = 3;
    public const int SpokenWords = 5;
    public const int MaxJoinedLines = 3;
    public const string IdSuffix = "-known";

    private readonly ulong[] keys;
    private readonly PackFuzzyIndex? fuzzy;

    public string Id { get; }
    public string Title { get; }
    public int Count => keys.Length;
    internal bool HasFuzzy => fuzzy is not null;

    private KnownLines(string id, string title, ulong[] keys, PackFuzzyIndex? fuzzy)
    {
        Id = id;
        Title = title;
        this.keys = keys;
        this.fuzzy = fuzzy;
    }

    /// <summary>Dosya adı küme dosyası mı ("gta-6-known.json.gz").</summary>
    public static bool IsKnownFile(string fileName) => GamePackLibrary.BaseName(fileName).EndsWith(IdSuffix, StringComparison.Ordinal);

    /// <exception cref="InvalidDataException">Dosya küme değil ya da bozuk.</exception>
    public static KnownLines Decode(byte[] data, string name)
    {
        byte[] json = data;
        if (data.Length >= 2 && data[0] == 0x1f && data[1] == 0x8b)
        {
            using var input = new GZipStream(new MemoryStream(data), CompressionMode.Decompress);
            using var output = new MemoryStream();
            input.CopyTo(output);
            json = output.ToArray();
        }
        try
        {
            using var document = JsonDocument.Parse(json);
            var root = document.RootElement;
            if (root.ValueKind != JsonValueKind.Object
                || !root.TryGetProperty("kind", out var kind) || kind.ValueKind != JsonValueKind.String || kind.GetString() != "known"
                || !root.TryGetProperty("format", out var format) || format.ValueKind != JsonValueKind.Number || format.GetInt32() != 1)
                throw new InvalidDataException("not a known-lines file");
            var raw = Convert.FromBase64String(root.GetProperty("keys").GetString() ?? "");
            if (raw.Length == 0 || raw.Length % 8 != 0) throw new InvalidDataException("bad keys");
            var keys = new ulong[raw.Length / 8];
            for (var index = 0; index < keys.Length; index++) keys[index] = BitConverter.ToUInt64(raw, index * 8);
            if (root.TryGetProperty("count", out var count) && count.ValueKind == JsonValueKind.Number && count.GetInt32() != keys.Length)
                throw new InvalidDataException("bad count");
            for (var index = 1; index < keys.Length; index++)
                if (keys[index - 1] >= keys[index]) throw new InvalidDataException("keys not sorted");
            var id = root.TryGetProperty("id", out var idValue) && idValue.GetString() is { Length: > 0 } i ? i : name;
            var title = root.TryGetProperty("title", out var titleValue) && titleValue.GetString() is { Length: > 0 } t ? t : id;
            var fuzzy = root.TryGetProperty("fuzzy", out var fuzzyValue) ? PackFuzzyIndex.Decode(fuzzyValue, keys) : null;
            return new KnownLines(id, title, keys, fuzzy);
        }
        catch (Exception error) when (error is JsonException or FormatException or KeyNotFoundException or InvalidOperationException)
        {
            throw new InvalidDataException("bad known-lines file", error);
        }
    }

    private bool Contains(ulong key) => Array.BinarySearch(keys, key) >= 0;

    private bool ContainsText(string text) => PackKey.Key(text) is { } key && PackKey.Number(key) is { } number && Contains(number);

    /// <summary>
    /// Okumanın bilinen kısmı; hiçbir satırı bilinmiyorsa null. Önce okumanın tamamı (satırlar boşlukla birleşik); bulanık
    /// eşleşme fazlalığı da kabul ettiği için çok satırlı okumada o zaman önce satır satır bakılır: her satırdan başlayarak
    /// alt alta en çok <see cref="MaxJoinedLines"/> satır birlikte, uzundan kısaya; bulunmayan satır atılır.
    /// </summary>
    public KnownVerdict? Check(string text)
    {
        var lines = text.Replace("\r\n", "\n").Split('\n').Select(line => line.Trim()).Where(line => line.Length > 0).ToList();
        if (lines.Count == 0) return null;
        var whole = Knows(string.Join(" ", lines));
        var all = whole is { } how
            ? new KnownVerdict(lines.Count == 1 ? Shown(lines[0], how) : string.Join("\n", lines), [], how)
            : null;
        // Bulanık ya da düzeltmeli eşleşme fazlalığı (köşe yazısı, tabela: "From the hook spot. / PATRIOT BEER") da kabul
        // eder: çok satırlı okumada önce satır satır bakılır, bir satır bile bulunamazsa bütün okumanın eşleşmesi kalır.
        if (lines.Count == 1 || whole is not null and < KnownHow.Corrected) return all;
        if (LineByLine(lines) is { } found) return found;
        if (whole is not null && WithoutCrumbs(lines) is { } trimmed) return new KnownVerdict(string.Join("\n", trimmed.Kept), trimmed.Dropped, trimmed.How);
        return all;
    }

    /// <summary>
    /// Düzeltmeyle ya da bulanık bulunan satır grubunun başındaki ve sonundaki küçük harfsiz kırıntı satırları (canlı GTA 6
    /// denemesi: "ALO 344 / Let's get some new clothes."): çöp kırpma grubu kırıntıyla birlikte kabul ediyordu, kırıntı
    /// çeviriye gidiyordu. Onlarsız grup da bulunuyorsa (kalan, atılan, bulunuş); değilse null (Mac ve Android aynı).
    /// </summary>
    private (List<string> Kept, List<string> Dropped, KnownHow How)? WithoutCrumbs(List<string> group)
    {
        int start = 0, end = group.Count;
        while (start < end && !HasLowercase(group[start])) start++;
        while (end > start && !HasLowercase(group[end - 1])) end--;
        if (start >= end || end - start >= group.Count || Knows(string.Join(" ", group.GetRange(start, end - start))) is not { } how) return null;
        List<string> kept = end - start == 1
            ? new List<string> { Shown(group[start], how) } : group.GetRange(start, end - start);
        return (kept, group.Take(start).Concat(group.Skip(end)).ToList(), how);
    }

    /// <summary>Bulunan tek satırın gösterilecek hâli: düzeltmeyle bulunduysa yapışık çöp kırpılmış hâli (<see cref="Shown(string)"/>),
    /// cümle cümle bulunduysa her cümlesinin (<see cref="ShownSentences"/>); tam ya da bulanık bulunduysa satırın kendisi.</summary>
    internal string Shown(string line, KnownHow how) => how switch
    {
        KnownHow.Sentences => ShownSentences(line),
        KnownHow.Corrected => Shown(line),
        _ => line,
    };

    /// <summary>
    /// Cümle cümle bulunan satırda cümlelerden birinin yapışık çöpü kırpılarak bulunmuş olabilir (canlı GTA 6 günlüğü:
    /// "INTWS VC8 It's complicated. You know, they were Guardia Brothers." kapıdan geçti ama pakete çöpüyle gitti, TV'de
    /// "INTWS VC8 Karmaşık. …" göründü). Her cümle <see cref="Shown(string)"/> ile kırpılır; hiçbiri değişmediyse satırın
    /// kendisi. Mac/iPhone ve Android aynı.
    /// </summary>
    internal string ShownSentences(string line)
    {
        var changed = false;
        var text = string.Concat(SubtitleSegmenter.Split(line).Select(piece =>
        {
            if (!piece.Translate) return piece.Text;
            var cleaned = Shown(piece.Text);
            if (cleaned != piece.Text) changed = true;
            return cleaned;
        }));
        return changed ? text : line;
    }

    /// <summary>Düzeltmeyle bulunan tek satır yapışık çöp kırpılarak bulunuyorsa kırpılmış hâli (çeviriye "BLORIANA", "866",
    /// "ạ" gitmesin; konuşan adı kalır); satırın kendisi tam bulunuyorsa ya da kırpılmış hâli bulunmuyorsa satırın kendisi.</summary>
    internal string Shown(string line)
    {
        if (SpeakerPrefix.Parse(line) is { } speaker)
        {
            if (KnowsRead(speaker.Body, named: true) == KnownHow.Exact) return line;
            var candidate = JunkTrimmed(speaker.Body).FirstOrDefault(text => KnowsTrimmed(text, named: true));
            return candidate is null ? line : speaker.Name + ": " + candidate;
        }
        if (KnowsRead(line, named: false) == KnownHow.Exact) return line;
        return JunkTrimmed(line).FirstOrDefault(text => KnowsTrimmed(text, named: false)) ?? line;
    }

    /// <summary>Kırpılan uzun satırda sondaki noktalama çöple birlikte gitmiş olabilir ("The fuck is going on 260"):
    /// noktalama şartı aranmaz; kısa satır yine konuşma gibi olmalı.</summary>
    private bool KnowsTrimmed(string candidate, bool named)
    {
        var isLong = PackKey.Canon(candidate).Split(' ', StringSplitOptions.RemoveEmptyEntries).Length > ShortWords;
        return KnowsRead(candidate, named || isLong) is not null;
    }

    /// <summary>
    /// Altyazıya yapışmış çöp kırpılmış hâller ("Appreciate you. BLORIANA", "Worthless asshole! 866", "EA - LEONIDA - E You
    /// fuckin' suck!", "You're one of the good ones. Deepe", "ạSup, bro?"): baştaki ve sondaki küçük harfsiz kırıntılar
    /// (büyük harfli sözcük, sayı, işaret; tek başına "I" ve "A" sözcüktür); cümle bittikten sonra kalan noktalamasız tek
    /// sözcük; başa yapışmış ASCII dışı harf. Kalan yazıda küçük harf olmalı (Mac ve Android aynı).
    /// </summary>
    internal static List<string> JunkTrimmed(string text)
    {
        var tokens = text.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        static bool IsJunk(string token) => !EnumerateScalars(token).Any(r => Rune.IsLetter(r) && Rune.IsLower(r)) && token is not ("I" or "A");
        int start = 0, end = tokens.Length;
        while (start < end && IsJunk(tokens[start])) start++;
        while (end > start && IsJunk(tokens[end - 1])) end--;
        var output = new List<string>();
        void Add(IEnumerable<string> parts)
        {
            var candidate = string.Join(" ", parts);
            if (HasLowercase(candidate) && candidate != text && !output.Contains(candidate)) output.Add(candidate);
        }
        var kept = tokens[start..end];
        Add(kept);
        if (kept.Length >= 3 && !SubtitleStabilizer.EndsSentence(kept[^1]) && SubtitleStabilizer.EndsSentence(kept[^2])) Add(kept[..^1]);
        if (kept.Length > 0)
        {
            var scalars = EnumerateScalars(kept[0]).ToList();
            var cut = 0;
            while (cut < scalars.Count && Rune.IsLetter(scalars[cut]) && !scalars[cut].IsAscii) cut++;
            if (cut > 0 && cut < scalars.Count && scalars[cut].IsAscii)
                Add(new[] { string.Concat(scalars.Skip(cut).Select(r => r.ToString())) }.Concat(kept.Skip(1)));
        }
        return output;
    }

    private static IEnumerable<Rune> EnumerateScalars(string text)
    {
        foreach (var rune in text.EnumerateRunes()) yield return rune;
    }

    private KnownVerdict? LineByLine(List<string> lines)
    {
        var kept = new List<string>();
        var dropped = new List<string>();
        var weakest = KnownHow.Exact;
        var start = 0;
        while (start < lines.Count)
        {
            var found = false;
            for (var end = Math.Min(lines.Count, start + MaxJoinedLines); end > start; end--)
            {
                // Okumanın tamamı yukarıda denendi.
                if (start == 0 && end == lines.Count) continue;
                if (Knows(string.Join(" ", lines.GetRange(start, end - start))) is not { } how) continue;
                if (end - start > 1 && how >= KnownHow.Corrected && WithoutCrumbs(lines.GetRange(start, end - start)) is { } trimmed)
                {
                    kept.AddRange(trimmed.Kept);
                    dropped.AddRange(trimmed.Dropped);
                    if (trimmed.How > weakest) weakest = trimmed.How;
                }
                else
                {
                    if (end - start == 1) kept.Add(Shown(lines[start], how));
                    else kept.AddRange(lines.GetRange(start, end - start));
                    if (how > weakest) weakest = how;
                }
                start = end;
                found = true;
                break;
            }
            if (!found)
            {
                dropped.Add(lines[start]);
                start++;
            }
        }
        return kept.Count == 0 ? null : new KnownVerdict(string.Join("\n", kept), dropped, weakest);
    }

    /// <summary>Tek satır (ya da birleştirilmiş satırlar) bilinen bir altyazı mı. Konuşan adı varsa önce adsız gövde aranır.</summary>
    internal KnownHow? Knows(string line)
    {
        if (SpeakerPrefix.Parse(line) is { } speaker) return KnowsBody(speaker.Body, named: true) ?? KnowsBody(line, named: false);
        if (KnowsBody(line, named: false) is { } found) return found;
        return PackLookup.LooseLabel(line) is { } loose ? KnowsBody(loose.Body, named: true) : null;
    }

    /// <summary>Satır bulunamazsa sonundaki ünlem okuma hatası düzeltilip bir kez daha denenir (<see cref="BangRepaired"/>).</summary>
    private KnownHow? KnowsBody(string body, bool named)
    {
        if (KnowsRead(body, named) is { } found) return found;
        if (BangRepaired(body) is { } repaired && KnowsRead(repaired, named) is { } fixedHow)
            return fixedHow > KnownHow.Corrected ? fixedHow : KnownHow.Corrected;
        if (KnowsRespaced(body)) return KnownHow.Corrected;
        return JunkTrimmed(body).Any(text => KnowsTrimmed(text, named)) ? KnownHow.Corrected : null;
    }

    /// <summary>
    /// Yazı tanıma kısa satırda sözcük arasındaki boşluğu ve sondaki noktalamayı birlikte yutabiliyor ("Whatup", dökümde
    /// "What up?"; "Aight, man.", dökümde "A'ight, man."). Küçük harfli, en çok <see cref="SpokenWords"/> sözcüklü satır olduğu gibi bulunamadıysa
    /// tek bir sözcük bölme ya da iki sözcük birleştirme düzeltmesiyle (<see cref="Respaced"/>) tam anahtar aranır. Doğru
    /// okunmuş tabela düzeltme gerektirmediği için yine reddedilir (Mac ve Android aynı).
    /// </summary>
    private bool KnowsRespaced(string body)
    {
        if (!HasLowercase(body) || PackKey.Canon(body).Split(' ', StringSplitOptions.RemoveEmptyEntries).Length > SpokenWords) return false;
        return Respaced(body).Any(text => Contains(PackKey.CanonNumber(Encoding.UTF8.GetBytes(text))));
    }

    /// <summary>Satırın canon hâlinin tek bir boşluk düzeltmesiyle olabileceği hâller: bir sözcük ikiye bölünür ya da yan
    /// yana iki sözcük birleşir (kod noktası sınırında).</summary>
    internal static List<string> Respaced(string text)
    {
        var words = PackKey.Canon(text).Split(' ', StringSplitOptions.RemoveEmptyEntries);
        var output = new List<string>();
        for (var index = 0; index < words.Length; index++)
        {
            var word = words[index];
            for (var cut = 1; cut < word.Length; cut++)
            {
                if (char.IsLowSurrogate(word[cut])) continue;
                var parts = (string[])words.Clone();
                parts[index] = word[..cut] + " " + word[cut..];
                output.Add(string.Join(" ", parts));
            }
        }
        for (var index = 0; index + 1 < words.Length; index++)
        {
            var parts = words.Take(index).Append(words[index] + words[index + 1]).Concat(words.Skip(index + 2));
            output.Add(string.Join(" ", parts));
        }
        return output;
    }

    /// <summary>
    /// Yazı tanıma satır sonundaki "!"yi sık sık "l", "I", "1" ya da "|" okuyor ("Ay, my bad, brol", "A'ightl"); küçük
    /// harften sonra satır sonunda bu harflerden biri varsa "!" konmuş hâli, yoksa null. Tabela büyük harfli olduğu için
    /// etkilenmez (Mac ve Android aynı).
    /// </summary>
    internal static string? BangRepaired(string text)
    {
        var trimmed = text.Trim();
        var end = trimmed.Length;
        while (end > 0 && "\"'”’)]".Contains(trimmed[end - 1])) end--;
        if (end < 2 || !"lI1|".Contains(trimmed[end - 1]) || !char.IsLower(trimmed[end - 2])) return null;
        return trimmed[..(end - 1)] + "!" + trimmed[end..];
    }

    private KnownHow? KnowsRead(string body, bool named)
    {
        var words = PackKey.Canon(body).Split(' ', StringSplitOptions.RemoveEmptyEntries).Length;
        if (words == 0) return null;
        if (!named)
        {
            if (words <= SpokenWords && !LooksSpoken(body)) return null;
            if (!HasLowercase(body) && !SubtitleStabilizer.EndsSentence(body)) return null;
        }
        if (ContainsText(body)) return KnownHow.Exact;
        // Kısa satır (konuşma gibi olduğu yukarıda sınandı) yalnız tek harf düzeltmesiyle ("Cool quy." → "Cool guy.").
        if (words <= ShortWords) return KnowsVariant(body) ? KnownHow.Corrected : null;
        var sentences = SubtitleSegmenter.Split(body).Where(piece => piece.Translate).Select(piece => piece.Text).ToList();
        if (sentences.Count > 1 && sentences.All(sentence => KnowsBody(sentence, named: false) is not null)) return KnownHow.Sentences;
        if (KnowsVariant(body) || PackFuzzy.EditKeys(body).Any(Contains)) return KnownHow.Corrected;
        if (fuzzy?.Nearest(body, _ => "") is not null) return KnownHow.Fuzzy;
        return null;
    }

    private bool KnowsVariant(string body) =>
        PackFuzzy.Variants(body).Any(variant => Contains(PackKey.CanonNumber(Encoding.UTF8.GetBytes(variant))));

    /// <summary>Kısa satır konuşma gibi mi: küçük harf var ve kart sonuyla (<see cref="EndsCard"/>) biter ya da ayraç içinde
    /// ses notu ("[grunts]").</summary>
    internal static bool LooksSpoken(string text)
    {
        var trimmed = text.Trim();
        if (!HasLowercase(trimmed)) return false;
        if (trimmed.Length > 0 && trimmed[0] is '[' or '(' && trimmed[^1] is ']' or ')') return true;
        return EndsCard(trimmed);
    }

    /// <summary>Altyazı kartının sonu: cümle noktalaması ya da kartı bölen virgül, noktalı virgül, iki nokta, kesilen
    /// konuşmanın tiresi ("Two years for you,", "Hey, wait a sec-"); kapanan tırnak ve parantez yok sayılır (Mac ve Android
    /// aynı).</summary>
    internal static bool EndsCard(string text)
    {
        var trimmed = text.Trim().TrimEnd('"', '\'', '”', '’', '»', ')', ']');
        return trimmed.Length > 0 && ".!?…,;:-–—".Contains(trimmed[^1]);
    }

    internal static bool HasLowercase(string text) => text.Any(char.IsLower);
}

/// <summary>
/// Paket klasöründeki küme dosyaları (<see cref="KnownLines.IsKnownFile"/>); oyuna göre bir küme verir. Altyazı hattı
/// beklemez: dosyalar arka planda okunur, okunana dek küme yokmuş gibi davranılır. Klasör en çok
/// <see cref="RecheckInterval"/>'da bir yeniden taranır (paket güncellemesi yeni kümeyi indirince kendiliğinden yüklenir).
/// Mac/iPhone KnownLinesLibrary ve Android aynı.
/// </summary>
public sealed class KnownLinesLibrary(string? directory)
{
    public static readonly TimeSpan RecheckInterval = TimeSpan.FromSeconds(60);

    private readonly object gate = new();
    private IReadOnlyList<KnownLines>? loaded;
    private string[] signature = [];
    private DateTime checkedAt = DateTime.MinValue;
    private bool loading;

    /// <summary>Oyunun kümesi (<see cref="GameName.Key"/> ile kimliğinin "-known"suz hâli ya da başlığı aynı); yoksa ya da
    /// henüz okunmadıysa null.</summary>
    public KnownLines? For(string? game)
    {
        if (game is null || GameName.Key(game) is not { Length: > 0 } key) return null;
        return Pick(Current(), key);
    }

    internal static KnownLines? Pick(IReadOnlyList<KnownLines> sets, string key) =>
        sets.LastOrDefault(set => GameName.Key(set.Title) == key || GameName.Key(set.Id.EndsWith(KnownLines.IdSuffix, StringComparison.Ordinal) ? set.Id[..^KnownLines.IdSuffix.Length] : set.Id) == key);

    /// <summary>Kurulu kümeler; okunmadıysa şimdi (bu iş parçacığında) okunur. Denemeler içindir.</summary>
    public IReadOnlyList<KnownLines> All
    {
        get
        {
            lock (gate) if (loaded is { } sets) return sets;
            Load();
            lock (gate) return loaded ?? [];
        }
    }

    /// <summary>Okumayı arka planda başlatır, beklemez (<see cref="Gate"/> kurulurken çağrılır): kapı ilk altyazı okumasına
    /// kadar kümeyi hazır bulsun. Okuma sürüyorsa ikincisi başlamaz (Mac ve Android aynı).</summary>
    public void WarmUp() => _ = Current();

    private IReadOnlyList<KnownLines> Current()
    {
        lock (gate)
        {
            var now = DateTime.UtcNow;
            if (!loading && (loaded is null || now - checkedAt >= RecheckInterval))
            {
                loading = true;
                checkedAt = now;
                Task.Run(Load);
            }
            return loaded ?? [];
        }
    }

    private string[] Files() => directory is not null && Directory.Exists(directory)
        ? [.. Directory.EnumerateFiles(directory)
            .Where(file => (file.EndsWith(".json.gz", StringComparison.Ordinal) || file.EndsWith(".json", StringComparison.Ordinal))
                           && KnownLines.IsKnownFile(file))
            .Order(StringComparer.Ordinal)]
        : [];

    /// <summary>Kümeleri okur (arka planda). Okunamayan küme atlanır; beklenmedik bir hatada da (bellek yetmezliği dahil)
    /// <c>loading</c> kapanır, yoksa küme bir daha okunmazdı (Android aynı).</summary>
    private void Load()
    {
        try
        {
            var files = Files();
            var stamp = files.Select(file => file + "|" + File.GetLastWriteTimeUtc(file).Ticks).ToArray();
            lock (gate)
            {
                if (loaded is not null && stamp.SequenceEqual(signature)) return;
            }
            var found = new List<KnownLines>();
            foreach (var file in files)
            {
                try
                {
                    var set = KnownLines.Decode(File.ReadAllBytes(file), GamePackLibrary.BaseName(file));
                    found.RemoveAll(other => other.Id == set.Id);
                    found.Add(set);
                }
                catch (Exception) { }
            }
            lock (gate)
            {
                loaded = found;
                signature = stamp;
                checkedAt = DateTime.UtcNow;
            }
        }
        catch (Exception) { }
        finally
        {
            lock (gate) loading = false;
        }
    }

    /// <summary>Son kararlardan bu kadarı saklanır (aynı okuma yeniden gelince hesaplanmaz).</summary>
    public const int CachedVerdicts = 64;
    /// <summary>Bundan uzun süren kontrol günlüğe yazılır (Mac yayın derlemesinde en kötü ~2 ms ölçüldü).</summary>
    public const double SlowCheckMs = 20;

    /// <summary>Altyazı hattının kapısı: her okumada oynanan oyunun (<paramref name="game"/>) kümesiyle karar verir; küme
    /// değişince günlüğe bir satır yazılır ve önbellek boşalır (Mac ve Android aynı metin ve kurallar).</summary>
    public Func<string, KnownGate> Gate(Func<string?> game, Action<string> log)
    {
        WarmUp();
        var first = true;
        string? last = null;
        KnownLines? owner = null;
        var cache = new Dictionary<string, KnownGate>();
        var order = new Queue<string>();
        return text =>
        {
            var lines = For(game());
            if (first || lines?.Id != last)
            {
                first = false;
                last = lines?.Id;
                log(lines is null ? "bilinen satırlar: oynanan oyunun kümesi yok, altyazı süzülmüyor"
                    : $"bilinen satırlar: {lines.Title} kümesi etkin ({lines.Count} satır); oyun metninde olmayan altyazı gösterilmez");
            }
            if (lines is null) return KnownGate.Open;
            // Küme değişti ya da yeniden okundu (aynı kimlik, yeni dosya): eski kararlar geçmez.
            if (!ReferenceEquals(owner, lines))
            {
                owner = lines;
                cache.Clear();
                order.Clear();
            }
            if (cache.TryGetValue(text, out var known)) return known;
            var watch = System.Diagnostics.Stopwatch.StartNew();
            var result = Check(text, lines);
            if (watch.Elapsed.TotalMilliseconds >= SlowCheckMs)
                log($"bilinen satırlar: yavaş kontrol ({(int)watch.Elapsed.TotalMilliseconds} ms): {SubtitleLog.Excerpt(text)}");
            cache[text] = result;
            order.Enqueue(text);
            if (order.Count > CachedVerdicts) cache.Remove(order.Dequeue());
            return result;
        };
    }

    /// <summary>Kümeyle karar (küme yoksa Open).</summary>
    public static KnownGate Check(string text, KnownLines? lines) =>
        lines is null ? KnownGate.Open : lines.Check(text) is { } verdict ? KnownGate.Known(verdict) : KnownGate.Unknown;
}
