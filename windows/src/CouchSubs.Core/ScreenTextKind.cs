// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// Otomatik ekran yazısının türleri; Ayarlar'da her biri ayrı açılıp kapanır (kullanıcı isteği, X: "telefon, eylemler
/// çevirisini kullanmak istiyorum, menülerde olmasını istemiyorum"). Sıra ve adlar dört platformda aynıdır (Mac/iPhone:
/// ScreenTextKind.swift, Android: ScreenTextKind.kt). "Ekranı çevir" (elle) türlerden etkilenmez, her şeyi çevirir.
/// </summary>
public enum ScreenTextKind
{
    /// <summary>GTA 6 telefonu (telefon okuyucusu) ve hazır mesaj kartı alanı.</summary>
    Phone,
    /// <summary>
    /// Görev ve hedef yazısı (altyazıdan ayrılan görev satırı, <see cref="MissionLine"/>) ve haritada basılan görevin/konumun
    /// bilgi kartı (<see cref="MissionCard"/>; menüde açılsa da bu türdendir, ayrı anahtarı yoktur).
    /// </summary>
    Mission,
    /// <summary>Yardım ve ipucu kutuları, eylemler: tuş ipuçları, etkileşim istemleri; hazır yardım kutusu alanı.</summary>
    Help,
    /// <summary>Menüler (duraklatma, harita, ayarlar): dedektörün menü durumunda bulduğu alanlar.</summary>
    Menu,
    /// <summary>Diğer ekran yazıları (kısa başlık, yer adı, bildirim).</summary>
    Other,
}

public static class ScreenTextKinds
{
    /// <summary>Kısa etiketten uzun sayılan yazı (yardım kutusu cümlesi) en az bu kadar sözcük.</summary>
    public const int HelpWords = 8;

    /// <summary>
    /// Alanın türü yerinden belli mi: hazır alanlar, görev satırı ve menü alanları. Kullanıcının kendi ek alanı ve telefon
    /// okuyucusunun paneli null (her zaman okunur; telefon kendi ayarıyla açılır); menü dışındaki otomatik alanın türü
    /// okunan yazıdan çıkar (<see cref="Of(IReadOnlyList{string})"/>).
    /// </summary>
    public static ScreenTextKind? Of(WatchedArea area) => area.Id switch
    {
        GameAreaPresets.PhoneId => ScreenTextKind.Phone,
        GameAreaPresets.HelpId => ScreenTextKind.Help,
        MissionLine.AreaId => ScreenTextKind.Mission,
        _ => area.Auto && area.Menu ? ScreenTextKind.Menu : null,
    };

    /// <summary>
    /// Pas turunda alan okunur mu: türü açık ya da yerinden belli değil. Menüler kapalıyken de kart boyundaki menü alanı
    /// (en çok <see cref="MissionCard.MaxWidth"/> genişlik, ekranın yarısı yükseklik) "Görev ve hedef yazısı" açıksa okunur:
    /// haritada açılan görev kartı menü sayılan ekranda durur; kart değilse çizilmez (bkz. RegionWatcher.Kind).
    /// </summary>
    public static bool Reads(WatchedArea area, Func<ScreenTextKind, bool> allows)
    {
        if (Of(area) is not { } kind || allows(kind)) return true;
        var region = area.Region;
        return kind == ScreenTextKind.Menu && allows(ScreenTextKind.Mission)
               && region.Right - region.Left <= MissionCard.MaxWidth && region.Bottom - region.Top <= 0.5;
    }

    /// <summary>
    /// Menü dışındaki otomatik alanın türü: tuş simgesi ya da tuş ipucu ("Press ✕ to jump", "R2 Aim") taşıyan, birden çok
    /// parçalı ya da uzun (en az <see cref="HelpWords"/> sözcük) yazı yardım/eylemdir; noktalamayla biten kısa tek cümle
    /// ("Follow Paulie to the car.") görev/hedeftir; kısa başlık (yer adı) diğerdir.
    /// </summary>
    public static ScreenTextKind Of(IReadOnlyList<string> paragraphs)
    {
        if (paragraphs.Any(item => item.Contains(ButtonIcons.Marker) || ButtonPrompts.IsPrompt(IconText.Plain(item))))
            return ScreenTextKind.Help;
        var words = paragraphs.Sum(item => IconText.Plain(item).Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).Length);
        if (paragraphs.Count >= 2 || words >= HelpWords) return ScreenTextKind.Help;
        var last = IconText.Plain(paragraphs.Count == 1 ? paragraphs[0] : "").TrimEnd(' ', '"', '\'', '\u201D', '\u2019');
        return words >= 2 && last.Length > 0 && ".!?".Contains(last[^1]) ? ScreenTextKind.Mission : ScreenTextKind.Other;
    }
    /// <summary>
    /// Tuş çubuğu satırı (#1662: Görev ve İpuçları › "Tuş ipuçlarını da çevir" kapalıyken çevrilmez): tuş simgeli ya da tuş
    /// ipucu kalıbında satır ("RECENTER L3", "R3", "Press ✕ to jump"; <see cref="ButtonPrompts.IsPrompt"/>,
    /// <see cref="ButtonPrompts.IsBarPiece"/>) ya da simgesi okunmamış BÜYÜK HARFLİ tuş çubuğu komutu ("ADD MARKER",
    /// "SET DESTINATION X", "EXIT ("; <see cref="UiCommands.TranslateCommand"/>). Küçük harfli kısa yazı (telefon mesajı
    /// "Exit") komut sayılmaz. Mac/iPhone (ScreenTextKind.isButtonBarLine) ve Android aynı.
    /// </summary>
    public static bool IsButtonBarLine(string text)
    {
        if (text.Contains(ButtonIcons.Marker)) return true;
        var plain = IconText.Plain(text).Trim();
        if (plain.Length == 0) return false;
        if (ButtonPrompts.IsPrompt(plain) || ButtonPrompts.IsBarPiece(plain)) return true;
        return plain.Any(char.IsLetter) && plain == plain.ToUpperInvariant() && UiCommands.TranslateCommand(plain) is not null;
    }

    /// <summary>
    /// Okumadan tuş çubuğu satırları (<see cref="IsButtonBarLine"/>) atılır: "Tuş ipuçlarını da çevir" kapalıyken hazır
    /// alanda (GTA 6 haritasında mesaj alanı sağ alttaki tuş çubuğunu da okuyor) ve menü dışındaki otomatik alanda (görev
    /// kartıyla aynı okumaya düşen tuş satırı). Menü alanına uygulanmaz: oradaki tuş satırı alanı menü bileşeni olmaktan
    /// çıkarır (<see cref="IsHud"/>, #1240). Hiçbir satır atılmazsa aynı okuma döner.
    /// </summary>
    public static Reading WithoutButtonBar(Reading reading)
    {
        var kept = reading.Lines.Where(line => !IsButtonBarLine(line.Text)).ToList();
        return kept.Count == reading.Lines.Count ? reading : new Reading(kept);
    }

    /// <summary>
    /// Hazır mesaj alanı (sağ alt, y 0,45-0,98) haritanın tuş çubuğunu okudu mu (#1717, beta.125 Windows + Xbox, CS-YE6CTV):
    /// harita açıkken bu alanın okuması hiç çizilmez. #1738 alanı y 0,98'e uzatınca tuş çubuğunu ("RECENTER … EXIT") da
    /// okuyordu; yazı tanıma çubuğu üstündeki yer adlarıyla ("STREETWEAR", "Bayside", kartın "DONKS" etiketi) tek blokta
    /// birleştiriyor, Türkçe örtüler iki kat boyda (5,6-6,3) çizilip komşu tuşları ve haritayı kapatıyordu. #1762'deki
    /// "tuş çubuğu otomatik alanda okunsun" kuralı yalnız o turda otomatik alan önerildiyse işliyordu. Artık tuş çubuğu yalnız
    /// otomatik alandan gelir; o tur otomatik alan önerilmediyse tuş çubuğu o tur çizilmez. Haritanın tuş çubuğu sağ altta
    /// mesaj kartının yerinde durduğundan harita açıkken bu alanda okunacak mesaj kartı yoktur. Mac/iPhone ve Android aynı.
    /// </summary>
    public static bool DropsMapBar(WatchedArea area, IEnumerable<string> lines) =>
        area.Id == GameAreaPresets.PhoneId && UiCommands.MentionsMapBar(lines);

    /// <summary>Bu alanın okumasından tuş çubuğu atılır mı (<see cref="WithoutButtonBar"/>): yardım türü kapalı, alan hazır alan ya da menü dışı otomatik alan.</summary>
    public static bool DropsButtonBar(WatchedArea area, Func<ScreenTextKind, bool>? allows) =>
        allows is { } check && !check(ScreenTextKind.Help) && (GameAreaPresets.IsPreset(area.Id) || (area.Auto && !area.Menu));

    /// <summary>
    /// Menü durumundaki alanın yazısı tuş ipucu ya da görev/HUD yazısı: bütün parçaları tuş ipucu ya da tuş simgeli, ya da
    /// noktalamayla biten kısa tek cümle (<see cref="ScreenTextKind.Mission"/>). Böyle alan menü bileşeni sayılmaz
    /// (<see cref="ScreenTextDetector.MarkHud"/>, #1240; Mac/iPhone ve Android ile aynı).
    /// </summary>
    public static bool IsHud(IReadOnlyList<string> paragraphs) =>
        paragraphs.Count > 0
        && (paragraphs.All(item => item.Contains(ButtonIcons.Marker) || ButtonPrompts.IsPrompt(IconText.Plain(item)))
            || Of(paragraphs) == ScreenTextKind.Mission);
}
