// SPDX-License-Identifier: AGPL-3.0-only

using CouchSubs.Core;

namespace CouchSubs.Core.Tests;

/// <summary>Mac GameAreaPresetsTests ve Android GameAreaPresetsTest ile aynı tablo.</summary>
public class GameAreaPresetsTests
{
    [Theory]
    [InlineData("Grand Theft Auto VI")]
    [InlineData("GTA 6")]
    public void Gta6HasHelpAndMessageAreas(string game) =>
        Assert.Equal(["preset-help", "preset-phone"], GameAreaPresets.Areas(game).Select(area => area.Id));

    [Theory]
    [InlineData("Red Dead Redemption 2")]
    [InlineData(null)]
    [InlineData("")]
    public void OtherGamesHaveNone(string? game) => Assert.Empty(GameAreaPresets.Areas(game));

    [Fact]
    public void Gta6RegionsMatchTheSharedTable()
    {
        var areas = GameAreaPresets.Areas("GTA 6");
        Assert.Equal(new CropRegion(0.02, 0.28, 0.01, 0.36), areas[0].Region);
        Assert.Equal(new CropRegion(0.45, 0.98, 0.72, 0.99), areas[1].Region);
        Assert.All(areas, area => Assert.False(area.Auto));
    }
    /// <summary>
    /// Gerçek GTA 6 karelerinde sağ alttaki mesaj kartının yeri (günlükteki "bildirim kartı" satırları: #1717 Windows/Xbox,
    /// CS-6KK497 Mac/PS5). Kart mesaj alanının içinde kalır; kenar bildirimi alanı hazır alana yol verir, kart tek yerde okunur.
    /// </summary>
    [Theory]
    [InlineData(0.79, 0.80, 0.98, 0.92)]
    [InlineData(0.78, 0.80, 0.98, 0.97)]
    [InlineData(0.78, 0.83, 0.98, 0.97)]
    [InlineData(0.78, 0.83, 0.98, 0.95)]
    [InlineData(0.79, 0.86, 0.98, 0.97)]
    [InlineData(0.79, 0.80, 0.98, 0.94)]
    public void MessageCardFromRealFramesIsInsideTheMessagesArea(double left, double top, double right, double bottom)
    {
        var presets = GameAreaPresets.Areas("GTA 6");
        var messages = presets[1].Region;
        Assert.True(left >= messages.Left && right <= messages.Right && top >= messages.Top && bottom <= messages.Bottom);
        var notice = new WatchedArea(ScreenNotices.IdPrefix + "1", "Notice", new CropRegion(top, bottom, left, right)) { Auto = true };
        Assert.Equal(["preset-help", "preset-phone"], RegionWatcher.YieldingPresets([.. presets, notice]).Select(a => a.Id));
    }

    /// <summary>
    /// CS-6KK497: kullanıcının kendi "Telefon" alanı mesaj kartını içeriyorsa kenar bildirimi alanı okunmaz (aynı kart iki
    /// yolda çevrilip aynı yere iki ikiz kutu çiziliyordu); kendi alanın dışındaki bildirim okunur.
    /// </summary>
    [Fact]
    public void NoticeInsideOwnAreaIsLeftToTheOwnArea()
    {
        var own = new WatchedArea("own-1", "Telefon", new CropRegion(0.40, 1.0, 0.70, 1.0));
        var card = new WatchedArea(ScreenNotices.IdPrefix + "2", "Notice", new CropRegion(0.80, 0.97, 0.78, 0.98)) { Auto = true };
        var left = new WatchedArea(ScreenNotices.IdPrefix + "3", "Notice", new CropRegion(0.30, 0.40, 0.02, 0.25)) { Auto = true };
        var screen = new WatchedArea("auto-4", ScreenTextDetector.AreaName, new CropRegion(0.85, 0.95, 0.80, 0.95)) { Auto = true };
        Assert.Equal(["own-1", left.Id, "auto-4"], RegionWatcher.YieldingPresets([own, card, left, screen]).Select(a => a.Id));
        Assert.Equal([card.Id, left.Id], RegionWatcher.YieldingPresets([card, left]).Select(a => a.Id));
    }

    /// <summary>
    /// #1717 (beta.124 günlüğü CS-T5EBG4, Windows/Xbox): sağ alttaki mesaj kartı (bildirim kartı x 0,80-0,98, y 0,86-0,97)
    /// mesaj alanının içinde; mesaj alanı o sırada ona taşan başka bir otomatik alana (haritanın görev kartı, kart izi
    /// 0,498-0,78 × 0,42-0,59) yol verince kenar bildirimi alanı da hazır alana yol verip kartı kimse okumuyordu. Okunmayan
    /// hazır alan kimseyi susturmaz: kart kenar bildirimi alanında okunur.
    /// </summary>
    [Fact]
    public void NoticeIsReadWhenTheMessagesAreaYields()
    {
        var presets = GameAreaPresets.Areas("GTA 6");
        var card = new WatchedArea("auto-1", ScreenTextDetector.AreaName, new CropRegion(0.39, 0.64, 0.47, 0.81)) { Auto = true };
        var notice = new WatchedArea(ScreenNotices.IdPrefix + "1", "Notice", new CropRegion(0.86, 0.97, 0.80, 0.98)) { Auto = true };
        Assert.Equal(["preset-help", "auto-1", notice.Id], RegionWatcher.YieldingPresets([.. presets, card, notice]).Select(a => a.Id));
        Assert.Equal(["preset-help", "preset-phone"], RegionWatcher.YieldingPresets([.. presets, notice]).Select(a => a.Id));
    }

    /// <summary>
    /// #1717 (CS-T5EBG4): haritanın sağ alttaki tuş çubuğu (RECENTER 0,905,0,753 … EXIT 0,935-0,98 × 0,948-0,974) uzatılan
    /// mesaj alanının içinde kalıyor; mesaj alanı onu okuyunca örtüler 5,6-6,4 boyda (satır aralığı 4,8) çizilip komşu tuşları
    /// kapatıyordu, beta.123'te otomatik alanda 3,1-3,6. Harita ekrandayken tuş çubuğu otomatik alanda okunur.
    /// </summary>
    [Fact]
    public void MapButtonBarStaysInItsAutoAreaWhileTheMapIsOpen()
    {
        var presets = GameAreaPresets.Areas("GTA 6");
        var bar = new WatchedArea("auto-2", ScreenTextDetector.AreaName, new CropRegion(0.69, 1.0, 0.84, 1.0)) { Auto = true };
        Assert.Equal(["preset-help", "preset-phone"], RegionWatcher.YieldingPresets([.. presets, bar]).Select(a => a.Id));
        Assert.Equal(["preset-help", "auto-2"], RegionWatcher.YieldingPresets([.. presets, bar], map: true).Select(a => a.Id));
    }
}
