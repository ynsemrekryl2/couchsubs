// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// Oyuna göre hazır ek alanlar: tabloda satırı olan oyun oynanırken (ve kullanıcının kendi ek alanı yokken) bu alanlar
/// sürekli okunur, çevirileri kendi yerinde görünür. Yeni oyun tabloya bir satırdır. Alanlar çalışma anında eklenir,
/// ayarlara yazılmaz. Mac/iPhone (GameAreaPresets.swift) ve Android (GameAreaPresets.kt) aynı tabloyu kullanır.
/// Bölgeler gerçek GTA 6 ekranında doğrulanmadı; kullanıcı kendi ek alanını ekleyerek değiştirebilir.
/// </summary>
public static class GameAreaPresets
{
    /// <summary>GTA 6 telefonu açıkken çıkarılan alan (telefon okuyucusu aynı köşeyi okuyor).</summary>
    public const string PhoneId = "preset-phone";
    /// <summary>Sol üstteki ipucu/yardım kutusu.</summary>
    public const string HelpId = "preset-help";

    /// <summary>Hazır alanın kimliği mi (Mac/iPhone <c>GameAreaPresets.isPreset</c>, Android <c>GameAreaPresets.isPreset</c>).</summary>
    public static bool IsPreset(string? id) => id is HelpId or PhoneId;

    private static readonly Dictionary<string, IReadOnlyList<WatchedArea>> Table = new()
    {
        ["gta 6"] =
        [
            // Sol üstteki ipucu kutusu.
            new WatchedArea(HelpId, "Help", new CropRegion(0.02, 0.28, 0.01, 0.36)) { RequiresPanel = true },
            // Sağ alttaki telefon mesajı kartı. Gerçek GTA 6 karelerinde kart x 0,78-0,98, y 0,80-0,97 (#1717 Windows/Xbox,
            // CS-6KK497 Mac/PS5); alan önce 0,80'de bitiyordu, kart hiç okunmuyor, yalnız seyrek bulunan kenar bildirimi
            // yolu (1-2 sn) kalıyordu: mesajlar geç, yarım ya da hiç çevrilmiyordu. Mac ve Android aynı.
            new WatchedArea(PhoneId, "Messages", new CropRegion(0.45, 0.98, 0.72, 0.99)) { RequiresPanel = true },
        ],
    };

    /// <summary>Oyunun hazır alanları; tabloda yoksa boş.</summary>
    public static IReadOnlyList<WatchedArea> Areas(string? game) =>
        Table.TryGetValue(GameName.Key(game), out var areas) ? areas : [];
}
