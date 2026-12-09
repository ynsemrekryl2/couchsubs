// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// Kamerayla kayan yazı (plaka, tabela, dükkân adı, haritadaki yer adı) altyazı değildir. Oyunun altyazısı ekranda hep
/// aynı yerde ve aynı boyda durur; oyun dünyasındaki yazı ise kamera, araç ya da harita oynadıkça yana kayar ya da
/// yaklaşıp büyür. Kullanıcı bildirimleri (GitHub #1259, #1203, GTA 6): "MOTOR OIL MOTOR OIL" tabelası, "Game Base" dükkân
/// adı, haritada "Tola Bay", teknedeki "Charters" yazısı altyazı alanından okunup çevriliyor, "Charters / We're doing that
/// tomorrow." diye konuşmanın başına yapışıyordu; kısa tek satır oldukları için <see cref="SceneText"/>'in plaka ve eğik
/// satır kurallarına takılmıyorlardı.
/// Aynı yazı (birebir aynı okunan satır) <see cref="WindowMs"/> içinde yatay ortası karenin genişliğinin
/// <see cref="Shift"/> kadarı kaydıysa ya da boyu <see cref="Scale"/> katı değiştiyse kayan yazıdır; son kaydığı andan
/// <see cref="HoldMs"/> sonrasına dek okumadan çıkarılır. Gerçek altyazıyı düşürmemek için konuşan adlı satır ve küçük
/// harfli, <see cref="MaxWords"/>'ten uzun satır hiç çıkarılmaz; yalnız yatay kayma ve boy değişimi sayılır (yukarı itilen
/// altyazı satırı kalır); yalnız birebir aynı okuma, önceki okumalarla karşılaştırılır. Tek karede hiçbir şey çıkarılmaz.
/// Yatay kayma iki kenarın da aynı yöne en az <see cref="Shift"/> kaymasıdır, boy değişimi de genişliğin aynı yönde
/// <see cref="WidthScale"/> katı değişmesiyle birliktedir: araçta ya da at üstünde arka plan kayarken yazı tanıma yerinde
/// duran altyazının yanındaki zemin lekesini kutuya katıyor, <see cref="OcrNoise"/> lekeyi metinden siliyor ama kutu lekeyle
/// kalıyordu; altyazı "kayan yazı" sayılıp atılıyordu (beta.112, Mafia: The Old Country, "ENZO•. Come on,"). Tek başına
/// okunan konuşan adı ("LEO:", <see cref="SpeakerPrefix.NameOnly"/>) da çıkarılmaz: ortalanmış altyazıda yeri her cümlede kayar.
/// Büyük harfli uzun araç/tabela yazısı yazı tanımada kare kare başka okunur; birebir aynı okuma gelmeyince kayması hiç
/// ölçülmüyordu. Kullanıcı bildirimi (#1606, Android beta.125, GTA 6, CS-8ADD37): önde giden taksinin arkasındaki "THIS
/// VEHICLE STOPS FREQUENTLY" yazısı "THS VEHBCLE STOPS FREDUENTLY", "THIS VEHICE STOPS FREQUENTLY 23" diye okunup altyazı
/// olarak çevriliyordu. Birebir eşi olmayan küçük harfsiz satır (en az <see cref="FuzzyLetters"/> harf/rakam) yine küçük
/// harfsiz bir yazıya sadeleştirilmiş haliyle en az <see cref="FuzzySimilarity"/> oranında benziyorsa aynı yazı sayılır;
/// yerinde duran büyük harfli altyazı (Mortal Shell II) kaymadığı için kalır.
/// Mac/iPhone (SceneMotion.swift) ve Android (SceneMotion.kt) aynı kuralları ve eşikleri uygular; ortak deneme dosyası
/// core/Tests/CouchSubsCoreTests/Fixtures/scene-motion.json.
/// </summary>
public sealed class SceneMotion
{
    /// <summary>Kayma bu süre içindeki ilk görüşe göre ölçülür (yavaş kayan yazı birikerek yakalanır).</summary>
    public const long WindowMs = 2000;
    /// <summary>Yatay ortanın en az bu kadar kayması (karenin genişliğine oranla).</summary>
    public const double Shift = 0.02;
    /// <summary>Satır boyu en az bu kat değişirse (yaklaşan/uzaklaşan tabela) kayan yazıdır.</summary>
    public const double Scale = 1.4;
    /// <summary>
    /// Boy <see cref="Scale"/> katı değişen yazının genişliği de aynı yönde en az bu kat değişmeli (yaklaşan tabela
    /// bütünüyle büyür; zemin lekesi kutuyu yalnız yukarı ya da aşağı uzatır).
    /// </summary>
    public const double WidthScale = 1.18;
    /// <summary>Son kaymadan bu kadar sonra yazı yeniden aday olur.</summary>
    public const long HoldMs = 1000;
    /// <summary>Küçük harfli satır en çok bu kadar sözcükse kayan yazı sayılabilir.</summary>
    public const int MaxWords = 3;
    /// <summary>Birebir eşi olmayan küçük harfsiz satırın benzerlikle eşlenmesi için en az harf/rakamı.</summary>
    public const int FuzzyLetters = 10;
    /// <summary>Küçük harfsiz iki okunuşun (<see cref="TextMatch.Normalize"/>) aynı yazı sayılması için en az Levenshtein benzerliği.</summary>
    public const double FuzzySimilarity = 0.75;
    /// <summary>Günlükte atılma nedeni.</summary>
    public const string Reason = "kayan yazı (kamerayla kayan tabela/plaka)";

    private sealed class Anchor
    {
        public required string Text;
        public string? Fuzzy;
        public double Left;
        public double Right;
        public double Height;
        public double Center => (Left + Right) / 2;
        public long Since;
        public long LastSeen;
        public long? MovedAt;
    }

    private readonly List<Anchor> anchors = [];

    /// <summary>Son <see cref="Filter"/> çağrısında kayan yazı sayılıp okumadan çıkarılan satırlar (günlük için).</summary>
    public IReadOnlyList<TextLine> Removed { get; private set; } = [];

    /// <summary>
    /// Okumanın kayan yazıları çıkarılmış hali. Satır kutuları <paramref name="area"/>'ya oranlıdır; <paramref name="area"/>
    /// okunan alanın karedeki yeridir. <paramref name="time"/>: milisaniye saati.
    /// </summary>
    public Reading Filter(Reading reading, TextBox area, long time)
    {
        var removed = new List<TextLine>();
        anchors.RemoveAll(anchor => time - anchor.LastSeen > WindowMs);
        var previous = anchors.Where(anchor => anchor.Since < time).ToList();
        var used = new HashSet<Anchor>();
        var fresh = new List<Anchor>();
        var kept = new List<TextLine>();
        foreach (var line in reading.Lines)
        {
            if (line.Box is not { } relative || !Eligible(line.Text))
            {
                kept.Add(line);
                continue;
            }
            var box = relative.PlacedIn(area);
            var text = Key(line.Text);
            double center = (box.Left + box.Right) / 2, height = box.Bottom - box.Top;
            var fuzzy = FuzzyKey(line.Text);
            var match = previous.Where(anchor => !used.Contains(anchor) && anchor.Text == text)
                .OrderBy(anchor => Math.Abs(anchor.Center - center)).FirstOrDefault()
                ?? (fuzzy is null ? null : previous
                    .Where(anchor => !used.Contains(anchor) && anchor.Fuzzy is not null && TextMatch.IsSimilar(fuzzy, anchor.Fuzzy, FuzzySimilarity))
                    .OrderBy(anchor => Math.Abs(anchor.Center - center)).FirstOrDefault());
            if (match is null)
            {
                fresh.Add(new Anchor { Text = text, Fuzzy = fuzzy, Left = box.Left, Right = box.Right, Height = height, Since = time, LastSeen = time });
                kept.Add(line);
                continue;
            }
            used.Add(match);
            match.LastSeen = time;
            if (Moved(match, box))
            {
                match.MovedAt = time;
                (match.Left, match.Right, match.Height, match.Since) = (box.Left, box.Right, height, time);
            }
            else if (time - match.Since > WindowMs)
            {
                // Yerinde duran yazının ölçüsü tazelenir: çok yavaş kayma (pencere başına Shift'ten az) birikmez.
                (match.Left, match.Right, match.Height, match.Since) = (box.Left, box.Right, height, time);
            }
            if (match.MovedAt is { } moved && time - moved <= HoldMs) removed.Add(line);
            else kept.Add(line);
        }
        anchors.AddRange(fresh);
        Removed = removed;
        return removed.Count == 0 ? reading : new Reading(kept);
    }

    public void Reset()
    {
        anchors.Clear();
        Removed = [];
    }

    /// <summary>
    /// Satır kayan yazı sayılabilir mi: konuşan adı yok (tek başına ad da), en az üç harf/rakam; küçük harf taşıyorsa en
    /// çok <see cref="MaxWords"/> sözcük (konuşma cümlesi hiç çıkarılmaz).
    /// </summary>
    internal static bool Eligible(string text)
    {
        if (SpeakerPrefix.Parse(text) is not null || SpeakerPrefix.NameOnly(text) is not null
            || text.Count(char.IsLetterOrDigit) < 3) return false;
        return !text.Any(char.IsLower) || SceneText.WordCount(text) <= MaxWords;
    }

    private static string Key(string text) => text.Trim().ToLowerInvariant();

    /// <summary>
    /// Benzerlikle eşlenebilen satırın sadeleştirilmiş hali (küçük harfsiz, en az <see cref="FuzzyLetters"/> harf/rakam);
    /// değilse null.
    /// </summary>
    internal static string? FuzzyKey(string text)
    {
        if (text.Any(char.IsLower) || !text.Any(char.IsUpper)) return null;
        var key = TextMatch.Normalize(text);
        return key.Count(c => c != ' ') >= FuzzyLetters ? key : null;
    }

    /// <summary>
    /// Kutu kaydı mı: iki kenar da aynı yöne en az <see cref="Shift"/> kaydıysa ya da boy en az <see cref="Scale"/> katı
    /// değiştiyse ve genişlik de aynı yönde <see cref="WidthScale"/> katı değiştiyse. Bir kenarı yerinde kalan kutu kaymaz.
    /// </summary>
    private static bool Moved(Anchor anchor, TextBox box)
    {
        double leftShift = box.Left - anchor.Left, rightShift = box.Right - anchor.Right;
        if (leftShift * rightShift > 0 && Math.Min(Math.Abs(leftShift), Math.Abs(rightShift)) >= Shift) return true;
        double height = box.Bottom - box.Top, width = box.Right - box.Left, anchorWidth = anchor.Right - anchor.Left;
        if (anchor.Height <= 0 || height <= 0 || anchorWidth <= 0 || width <= 0) return false;
        if (Math.Max(height, anchor.Height) < Scale * Math.Min(height, anchor.Height)) return false;
        return height > anchor.Height ? width >= WidthScale * anchorWidth : anchorWidth >= WidthScale * width;
    }
}
