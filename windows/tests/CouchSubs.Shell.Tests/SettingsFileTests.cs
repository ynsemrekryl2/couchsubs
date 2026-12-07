// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.Json;
using System.Text.Json.Nodes;
using CouchSubs.Core;
using CouchSubs.Shell;

namespace CouchSubs.Shell.Tests;

/// <summary>
/// Ayar dosyasının güvenli okunup yazılması (#1598 "ayarlarım sürekli sıfırlanıyor"): yarım/bozuk dosya, kilitli dosya,
/// tanınmayan değer ve .bak'tan kurtarma ayarları sıfırlamamalı; bozuk dosya silinmemeli.
/// </summary>
public sealed class SettingsFileTests : IDisposable
{
    private readonly string folder = Directory.CreateTempSubdirectory("couchsubs-ayar-").FullName;
    private readonly List<string> log = [];
    private string Path => System.IO.Path.Combine(folder, "settings.json");

    private SettingsFile Store() => new(Path, log.Add);

    private static UserSettings Custom() => new UserSettings
    {
        TargetLanguage = "de",
        OnlineTranslation = true,
        OnlineEngine = TranslationEngine.Gemini,
        Appearance = AppAppearance.Light,
    };

    public void Dispose() => Directory.Delete(folder, recursive: true);

    /// <summary>Kayıtlar listeleri başvuruyla karşılaştırır; ayarlar dosyadaki hâlleriyle karşılaştırılır.</summary>
    private static void Same(UserSettings expected, UserSettings actual) =>
        Assert.Equal(JsonSerializer.Serialize(expected), JsonSerializer.Serialize(actual));

    [Fact]
    public void SaveThenLoadKeepsSettingsAndLeavesNoTempFile()
    {
        Store().Save(Custom());
        Same(Custom(), Store().Load());
        Assert.False(File.Exists(Path + ".tmp"));
        Assert.Empty(log);
    }

    [Fact]
    public void SecondSaveKeepsPreviousGoodFileAsBackup()
    {
        var store = Store();
        store.Load();
        store.Save(Custom());
        store.Save(Custom() with { TargetLanguage = "fr" });
        Assert.Equal("fr", Store().Load().TargetLanguage);
        Assert.Equal("de", JsonNode.Parse(File.ReadAllText(Path + ".bak"))!["TargetLanguage"]!.GetValue<string>());
    }

    [Theory]
    [InlineData("{\"TargetLanguage\":\"fr\",\"Appear")]   // kayıt sırasında kesilmiş
    [InlineData("")]                                      // boş
    [InlineData("\0\0\0\0\0\0\0\0")]                      // elektrik kesilince NUL dolu kalan dosya
    public void CorruptFileLoadsFromBackupAndIsKeptAside(string corrupt)
    {
        var store = Store();
        store.Save(Custom());
        store.Save(Custom());   // .bak oluşur
        File.WriteAllText(Path, corrupt);

        var loaded = Store().Load();

        Same(Custom(), loaded);
        var kept = Directory.GetFiles(folder, "settings.bozuk-*.json");
        Assert.Single(kept);
        Assert.Equal(corrupt, File.ReadAllText(kept[0]));
        Assert.Contains(log, line => line.Contains("yedekten yüklendi"));
    }

    [Fact]
    public void CorruptFileWithoutBackupStartsWithDefaultsButIsNotLost()
    {
        File.WriteAllText(Path, "{\"TargetLanguage\":\"fr\",");
        var store = Store();

        Same(new UserSettings(), store.Load());
        Assert.Contains(log, line => line.Contains("varsayılanla başlandı"));
        store.Save(new UserSettings());

        var kept = Assert.Single(Directory.GetFiles(folder, "settings.bozuk-*.json"));
        Assert.Equal("{\"TargetLanguage\":\"fr\",", File.ReadAllText(kept));
        // Bozuk dosya .bak olmadı; yeni dosya okunur.
        Assert.False(File.Exists(Path + ".bak"));
        Same(new UserSettings(), Store().Load());
    }

    [Fact]
    public void MissingFileIsFirstLaunchAndLogsNothing()
    {
        Same(new UserSettings(), Store().Load());
        Assert.Empty(log);
    }

    [Fact]
    public void UnknownEnumValueOnlyResetsThatField()
    {
        // Yeni bir sürümün yazdığı motor ve görünüm adlarını eski sürüm tanımıyor: yalnız o alanlar varsayılana döner.
        var json = JsonNode.Parse(JsonSerializer.Serialize(Custom()))!.AsObject();
        json["OnlineEngine"] = "GelecekMotor";
        json["Style"]!["NameColorMode"] = "Rainbow";
        File.WriteAllText(Path, json.ToJsonString());

        var loaded = Store().Load();

        Assert.Equal(new UserSettings().OnlineEngine, loaded.OnlineEngine);
        Assert.Equal(new SubtitleStyle().NameColorMode, loaded.Style.NameColorMode);
        Assert.Equal("de", loaded.TargetLanguage);
        Assert.Equal(AppAppearance.Light, loaded.Appearance);
        Assert.True(loaded.OnlineTranslation);
        Assert.Contains(log, line => line.Contains("OnlineEngine") && line.Contains("Style.NameColorMode"));
        Assert.Empty(Directory.GetFiles(folder, "settings.bozuk-*.json"));
    }

    /// <summary>
    /// Köşe seçimi (#1613): eski dosyada alan yoksa yuvarlak; köşeli kaydedilip geri okunur; tanınmayan değer yalnız köşeyi
    /// yuvarlağa döndürür, öbür görünüm ayarları kalır.
    /// </summary>
    [Fact]
    public void CornersMigrateSaveAndSurviveUnknownValue()
    {
        var json = JsonNode.Parse(JsonSerializer.Serialize(Custom() with { Style = new SubtitleStyle(FontSize: 58) }))!.AsObject();
        json["Style"]!.AsObject().Remove("Corners");
        File.WriteAllText(Path, json.ToJsonString());
        Assert.Equal(SubtitleCorners.Round, Store().Load().Style.Corners);

        Store().Save(Custom() with { Style = new SubtitleStyle(FontSize: 58, Corners: SubtitleCorners.Square) });
        Assert.Contains("\"Corners\":\"Square\"", File.ReadAllText(Path));
        Assert.Equal(SubtitleCorners.Square, Store().Load().Style.Corners);

        json = JsonNode.Parse(File.ReadAllText(Path))!.AsObject();
        json["Style"]!["Corners"] = "Oval";
        File.WriteAllText(Path, json.ToJsonString());
        var loaded = Store().Load();
        Assert.Equal(SubtitleCorners.Round, loaded.Style.Corners);
        Assert.Equal(58, loaded.Style.FontSize);
        Assert.Equal("de", loaded.TargetLanguage);
        Assert.Empty(Directory.GetFiles(folder, "settings.bozuk-*.json"));
    }

    [Fact]
    public void WrongTypeAndNullValuesOnlyResetThoseFields()
    {
        var json = JsonNode.Parse(JsonSerializer.Serialize(Custom()))!.AsObject();
        json["OnlineTranslation"] = "evet";
        json["Appearance"] = null;
        File.WriteAllText(Path, json.ToJsonString());

        var loaded = Store().Load();

        Assert.Equal(new UserSettings().OnlineTranslation, loaded.OnlineTranslation);
        Assert.Equal(new UserSettings().Appearance, loaded.Appearance);
        Assert.Equal("de", loaded.TargetLanguage);
        Assert.Equal(TranslationEngine.Gemini, loaded.OnlineEngine);
    }

    [Fact]
    public void UnknownHotkeyActionSkipsOnlyThatHotkey()
    {
        var settings = Custom() with
        {
            Hotkeys =
            [
                new HotkeyChoice(HotkeyAction.Screen, 0, new HotkeyKey(HotkeyModifiers.Control, 0x41)),
                new HotkeyChoice(HotkeyAction.Snapshot, 1, null),
            ],
        };
        var json = JsonNode.Parse(JsonSerializer.Serialize(settings))!.AsObject();
        json["Hotkeys"]![0]!["Action"] = "GelecekIs";
        File.WriteAllText(Path, json.ToJsonString());

        var loaded = Store().Load();

        // Tanınmayan iş başka bir işe (varsayılan ilk değer) bağlanmaz; öğe atlanır, öbür kısayol kalır.
        Assert.Equal([new HotkeyChoice(HotkeyAction.Snapshot, 1, null)], loaded.Hotkeys);
        Assert.Equal("de", loaded.TargetLanguage);
    }

    /// <summary>
    /// Kilit ikinci okumadan önce kalkar (antivirüs dosyayı bıraktı): ayarlar yeniden denemeyle asıl dosyadan okunur.
    /// Kilit deneme arasında bırakılır; zamanlayıcıyla bırakılınca CI'de iş parçacığı havuzu tıkanınca bütün denemeler
    /// bitene dek bırakılmıyor, test rastgele düşüyordu.
    /// </summary>
    [Fact]
    public void LockedFileIsReadAfterRetry()
    {
        Store().Save(Custom());
        var holder = new FileStream(Path, FileMode.Open, FileAccess.ReadWrite, FileShare.None);
        var retries = new List<int>();
        var store = new SettingsFile(Path, log.Add)
        {
            BeforeRetry = attempt =>
            {
                retries.Add(attempt);
                holder.Dispose();
            },
        };

        Same(Custom(), store.Load());
        Assert.Equal([1], retries);
        Assert.Empty(log);
        holder.Dispose();
    }

    [Fact]
    public void FileLockedThroughoutIsNotOverwrittenWithDefaults()
    {
        Store().Save(Custom());
        var original = File.ReadAllText(Path);
        var store = Store();
        using (new FileStream(Path, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        {
            Same(new UserSettings(), store.Load());
            Assert.ThrowsAny<IOException>(() => store.Save(new UserSettings()));
        }
        Assert.Equal(original, File.ReadAllText(Path));
        Assert.Contains(log, line => line.Contains("açılamadı"));

        // Kilit kalkınca kayıt yapılır; okunamamış asıl dosya önce yana alınır.
        store.Save(new UserSettings { TargetLanguage = "es" });
        Assert.Equal("es", Store().Load().TargetLanguage);
        Assert.Equal(original, File.ReadAllText(Assert.Single(Directory.GetFiles(folder, "settings.bozuk-*.json"))));
    }

    [Fact]
    public void LockedFileFallsBackToBackup()
    {
        var store = Store();
        store.Save(Custom());
        store.Save(Custom());
        using (new FileStream(Path, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
            Same(Custom(), Store().Load());
        Assert.Contains(log, line => line.Contains("yedekten yüklendi"));
    }

    [Theory]
    [InlineData("$.Style.NameColorMode", new object[] { "Style", "NameColorMode" })]
    [InlineData("$.Hotkeys[12].Action", new object[] { "Hotkeys", 12, "Action" })]
    [InlineData("$['Bir ad'].X", new object[] { "Bir ad", "X" })]
    public void ParsesJsonPaths(string path, object[] expected) => Assert.Equal(expected, TolerantSettings.Segments(path));

    [Fact]
    public void LegacyAreaSlotsStillMigrate()
    {
        // Eski üç yuvalı dosya (ExtraRegion1..3) hoşgörülü okumada da listeye dönüşür.
        File.WriteAllText(Path, "{\"TargetLanguage\":\"de\",\"ExtraRegion2\":{\"X\":0.1,\"Y\":0.2,\"Width\":0.3,\"Height\":0.4},\"ExtraLive2\":true,\"OnlineEngine\":\"Yok\"}");
        var loaded = Store().Load();
        var area = Assert.Single(loaded.ExtraAreas);
        Assert.Equal("area2", area.Id);
        Assert.True(area.Enabled);
        Assert.Equal("de", loaded.TargetLanguage);
    }
}
