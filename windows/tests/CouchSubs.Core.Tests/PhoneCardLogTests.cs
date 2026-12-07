// SPDX-License-Identifier: AGPL-3.0-only

using CouchSubs.Core;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Telefon düzeni ve liste kartı bölünmesi tanı satırları (#1654, CS-X8XTQS): TV'ye giden düzenin rolleri, liste kartı sayısı
/// ve avatarın gönderilip atlandığı; kişi adının ardından önizleme gelmeyince araya giren satırın rolü ve ilk 20 karakteri;
/// otomatik ekran yazısının alan sayısı. Mac/iPhone (PhoneCardLogTests.swift) ve Android (PhoneCardLogTest.kt) aynı metin.
/// </summary>
public class PhoneCardLogTests
{
    private const string Png = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAEElEQVR4nGM4YaMBRwzEcQDxwxLBXOwG1wAAAABJRU5ErkJggg==";

    private static ScreenTranslation.Item Item(string source, ScreenPhoneCard.Role role, double top, bool unchanged = false,
                                               string? translation = null, ScreenPhoneCard.ListRow? row = null) =>
        new(source, translation ?? source, new TextBox(0.8, 0.2 + top * 0.6, 0.9, 0.22 + top * 0.6), 0.018)
        {
            Unchanged = unchanged,
            Phone = new ScreenPhoneCard.Placement(role, new TextBox(0.3, top, 0.9, top + 0.03)),
            ListRow = row,
        };

    [Fact]
    public void ContactFollowedByAnotherRowIsASplit()
    {
        var items = new[]
        {
            Item("Joey", ScreenPhoneCard.Role.Contact, 0.20, unchanged: true),
            Item("Hey this is Joey", ScreenPhoneCard.Role.Preview, 0.24, translation: "Selam, ben Joey"),
            Item("Shirley", ScreenPhoneCard.Role.Contact, 0.40, unchanged: true),
            Item("Where are you right now honey?", ScreenPhoneCard.Role.Incoming, 0.44, translation: "Neredesin tatlım?"),
            Item("Cal", ScreenPhoneCard.Role.Contact, 0.70, unchanged: true),
        };
        var splits = ScreenPhoneCard.ContactSplits(items);
        Assert.Equal(2, splits.Count);
        Assert.Equal("telefon liste kartı bölündü: \"Shirley\" adının ardından önizleme gelmedi (araya giren: incoming "
                     + "\"Where are you right…\"), ayrı kart", PhoneCardLog.SplitLine(splits[0]));
        Assert.Equal("telefon liste kartı bölündü: \"Cal\" adının ardından önizleme gelmedi (araya giren yok: liste sonu), ayrı kart",
                     PhoneCardLog.SplitLine(splits[1]));
        // Aynı bölünme 60 sn içinde yinelenmez.
        var log = new PhoneCardLog();
        Assert.Equal(2, log.Splits(splits, 1_000).Count);
        Assert.Empty(log.Splits(splits, 30_000));
        Assert.Equal(2, log.Splits(splits, 61_000).Count);
    }

    [Fact]
    public void NoSplitWhenEveryContactHasItsPreviewOrNothingIsTranslated()
    {
        Assert.Empty(ScreenPhoneCard.ContactSplits([
            Item("Joey", ScreenPhoneCard.Role.Contact, 0.20, unchanged: true),
            Item("Hey", ScreenPhoneCard.Role.Preview, 0.24, translation: "Selam"),
        ]));
        Assert.Empty(ScreenPhoneCard.ContactSplits([Item("Joey", ScreenPhoneCard.Role.Contact, 0.2, unchanged: true)]));
    }

    [Fact]
    public void LayoutLineCountsRolesListCardsAndAvatars()
    {
        var good = new ScreenPhoneCard.ListRow("Joey", "Selam") { Avatar = Png };
        var broken = new ScreenPhoneCard.ListRow("Shirley", "Neredesin") { Avatar = "data:image/png;base64,AA" };
        var none = new ScreenPhoneCard.ListRow("Cal", "Tamam");
        ScreenTranslation.Item[] shown =
        [
            new("", "", new TextBox(0.5, 0.1, 0.7, 0.9), 0.02) { Panel = ScreenPhoneCard.PanelPart.Card },
            Item("Joey", ScreenPhoneCard.Role.Contact, 0.2, translation: "Joey\nSelam", row: good),
            Item("Shirley", ScreenPhoneCard.Role.Contact, 0.4, translation: "Shirley\nNeredesin", row: broken),
            Item("Cal", ScreenPhoneCard.Role.Contact, 0.6, translation: "Cal\nTamam", row: none),
            Item("Messages", ScreenPhoneCard.Role.Heading, 0.05, translation: "Mesajlar"),
        ];
        Assert.Equal("telefon düzeni (Yanda Panel): 4 öğe [contact 3, heading 1]; liste kartı 3: avatar 1 gönderildi, "
                     + "1 atlandı (eksik PNG), 1 yok", PhoneCardLog.LayoutLine(shown, true));
        Assert.Equal("telefon düzeni (Balonların Üstünde): 1 öğe [incoming 1]; liste kartı yok",
                     PhoneCardLog.LayoutLine([Item("Hi", ScreenPhoneCard.Role.Incoming, 0.3, translation: "Selam")], false));
        Assert.Equal("telefon düzeni (Yanda Panel): boş, telefonun kutusu kaldırıldı", PhoneCardLog.LayoutLine([], true));

        // Özet değişince, en çok 5 sn'de bir; aynı özet yinelenmez.
        var log = new PhoneCardLog();
        Assert.Equal(PhoneCardLog.LayoutLine(shown, true), log.Layout(shown, true, 0));
        Assert.Null(log.Layout(shown, true, 10_000));
        Assert.Null(log.Layout([], true, 2_000));
        Assert.Equal("telefon düzeni (Yanda Panel): boş, telefonun kutusu kaldırıldı", log.Layout([], true, 6_000));
    }

    [Fact]
    public void AutoAreaCountIsWrittenWhenItChangesAtMostEveryFiveSeconds()
    {
        var log = new AutoAreaLog();
        Assert.Null(log.Line(0, false, false, 0));
        Assert.Equal("otomatik ekran yazısı: 2 alan", log.Line(2, false, false, 100));
        Assert.Null(log.Line(2, false, false, 200));
        Assert.Null(log.Line(3, true, false, 1_000));
        Assert.Equal("otomatik ekran yazısı: 3 alan, menü, harita düzeni", log.Line(3, true, true, 5_200));
        Assert.Equal("otomatik ekran yazısı: 0 alan", log.Line(0, false, false, 11_000));
    }
    private static ScreenTranslation.Group Read(string text, ScreenPhoneCard.Role role, double top, double bottom) =>
        new([text], new TextBox(0.6, 0.2 + top * 0.6, 0.8, 0.2 + bottom * 0.6), 0.02)
        {
            Phone = new ScreenPhoneCard.Placement(role, new TextBox(0.1, top, 0.9, bottom)),
        };

    private static TextLine Line(string text, double top, double bottom) =>
        new(text, new TextBox(0.6, 0.2 + top * 0.6, 0.8, 0.2 + bottom * 0.6)) { PhoneBox = new TextBox(0.1, top, 0.9, bottom) };

    /// <summary>
    /// X @ErgencMehdi (CS-Q4QVHN, Windows beta.123): "en alttaki mesajı çevirmiyor"; özet satırında alttaki balonun yalnız ilk
    /// dört sözcüğü vardı. Satır artık en alttaki grubun tam metnini, türünü, alt kenarını ve altında gruba girmeyen satırları
    /// verir (Mac/iPhone ve Android aynı metin).
    /// </summary>
    [Fact]
    public void RowsLineTellsTheBottomGroupAndLinesBelowIt()
    {
        List<ScreenTranslation.Group> groups =
        [
            Read("Lucia", ScreenPhoneCard.Role.Header, 0.05, 0.09),
            Read("You looked super calm meditating, you should get centered more often.", ScreenPhoneCard.Role.Incoming, 0.40, 0.55),
            Read("Sure, I'll give them a try to look deep within myself and find out I'm an asshole.", ScreenPhoneCard.Role.Outgoing, 0.70, 0.99),
        ];
        Assert.Equal(" || en alttaki: bubble \"Sure, I'll give them a try to look deep within myself and find out I'm an asshole.\" "
                     + "(alt 0.99, telefon ekranının alt kenarında); altında gruba girmeyen 2 satır: \"Typing...\" / \"state of Leonida?\" ekranın dışında",
            PhoneRowsLog.BottomRead(groups,
                [Line("Lucia", 0.05, 0.09), Line("an asshole.", 0.95, 0.99), Line("Typing...", 0.99, 1.01), Line("state of Leonida?", 1.0, 1.04), Line("…", 1.0, 1.02)]));
        Assert.Equal(" || en alttaki: header \"Lucia\" (alt 0.09)", PhoneRowsLog.BottomRead([groups[0]], null));
        Assert.Equal("", PhoneRowsLog.BottomRead([new ScreenTranslation.Group(["x"], new TextBox(0, 0, 1, 1), 0.02)], null));

        // Alttaki balonun okunuşu değişince (ilk dört sözcük aynı olsa da) yeni satır yazılır; 5 sn sınırı sürer.
        var log = new PhoneRowsLog();
        Assert.NotNull(log.Line(groups, 0));
        List<ScreenTranslation.Group> cut = [groups[0], groups[1], Read("Sure, I'll give them", ScreenPhoneCard.Role.Outgoing, 0.70, 0.75)];
        Assert.Null(log.Line(cut, 2_000));
        Assert.EndsWith("en alttaki: bubble \"Sure, I'll give them\" (alt 0.75)", log.Line(cut, 6_000));
    }

    /// <summary>
    /// Kısmi gönderi (çevirisi bekleyen balon var) "kısmi" etiketli; ondan sonraki ilk tam gönderi 5 sn sınırına ve yinelenme
    /// kuralına bakılmadan "kısmi gönderiden sonra" diye yazılır; satır en alttaki öğenin rolünü ve özgün metnini verir.
    /// </summary>
    [Fact]
    public void LayoutAfterPartialSendIsAlwaysWrittenWithTheBottomItem()
    {
        var top = Item("Hey! Get this, Kat and Mattia are throwing a party", ScreenPhoneCard.Role.Message, 0.30, translation: "Hey! Kat ve Mattia parti veriyor");
        var bottom = Item("Sure, I'll give them a try.", ScreenPhoneCard.Role.Option, 0.80, translation: "Tabii, bir deneyeyim.");
        var log = new PhoneCardLog();
        Assert.Equal("telefon düzeni (Yanda Panel): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option \"Sure, I'll give them a try.\"",
            log.Layout([top, bottom], true, 0));
        Assert.Equal("telefon düzeni (Yanda Panel, kısmi): 1 öğe [message 1]; liste kartı yok; en alttaki: message \"Hey! Get this, Kat and Mattia are throwing a party\"; "
                     + "çevirisi bekleyen 1 balon", log.Layout([top], true, 6_000, pending: 1));
        // Sınır içinde de yazılır, öncekiyle aynı düzen olsa da.
        Assert.Equal("telefon düzeni (Yanda Panel, kısmi gönderiden sonra): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option "
                     + "\"Sure, I'll give them a try.\"", log.Layout([top, bottom], true, 6_500));
        Assert.Null(log.Layout([top, bottom], true, 7_000));
        // Sınıra takılan kısmi gönderiden sonra da tam düzen yazılır.
        Assert.Null(log.Layout([top], true, 8_000, pending: 1));
        Assert.Contains("kısmi gönderiden sonra", log.Layout([top, bottom], true, 8_200));
        Assert.Equal("telefon düzeni (Yanda Panel, kısmi): boş, telefonun kutusu kaldırıldı; çevirisi bekleyen 3 balon",
            PhoneCardLog.LayoutText([], true, 3, false));
    }
}
