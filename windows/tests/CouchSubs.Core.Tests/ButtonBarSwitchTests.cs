// SPDX-License-Identifier: AGPL-3.0-only
using System.Runtime.CompilerServices;
using System.Text.Json;

namespace CouchSubs.Core.Tests;

/// <summary>
/// #1662 (Windows, TV): "Görev ve İpuçları" haritada görev kartıyla birlikte sağ alttaki tuş çubuğunu (Add Marker, Set
/// Destination, Exit) ve sekmeleri de çeviriyordu; eski "yalnız görev" ayarı ayarlar sadeleşince seçilemez olmuştu. Alt
/// anahtar "Tuş ipuçlarını da çevir" (ScreenTextHelp) kapalıyken tuş çubuğu satırları hazır alanın ve menü dışı otomatik
/// alanın okumasından atılır, yardım türü (sekmeler, tuş çubuğu) çevrilmez; görev kartı çevrilir. Gerçek kare
/// (testdata/frames/gta6-harita-kart.jpg, kayıtlı okuma ocr/screen). Mac/iPhone (ButtonBarSwitchTests.swift) ve Android
/// (ButtonBarSwitchTest.kt) aynı.
/// </summary>
public class ButtonBarSwitchTests
{
    private static string Directory([CallerFilePath] string source = "") =>
        Path.GetFullPath(Path.Combine(Path.GetDirectoryName(source)!, "..", "..", "..", "testdata", "frames"));

    private static TextBox Box(JsonElement element)
    {
        var b = element.EnumerateArray().Select(v => v.GetDouble()).ToArray();
        return new TextBox(b[0], b[1], b[2], b[3]);
    }

    private static TextLine Line(JsonElement line) => new(line.GetProperty("text").GetString()!,
        line.TryGetProperty("box", out var box) ? Box(box) : null,
        line.TryGetProperty("confidence", out var confidence) ? confidence.GetDouble() : null,
        line.TryGetProperty("words", out var words)
            ? [.. words.EnumerateArray().Select(word => new TextWord(word.GetProperty("text").GetString()!, Box(word.GetProperty("box"))))]
            : null);

    private static CropRegion Region(JsonElement element)
    {
        var r = element.EnumerateArray().Select(v => v.GetDouble()).ToArray();
        return new CropRegion(r[1], r[3], r[0], r[2]);
    }

    [Fact]
    public void ButtonBarLinesTable()
    {
        using var data = JsonDocument.Parse(File.ReadAllText(Path.Combine(Directory(), "ocr", "button-bar-lines.json")));
        foreach (var line in data.RootElement.GetProperty("bar").EnumerateArray().Select(item => item.GetString()!))
            Assert.True(ScreenTextKinds.IsButtonBarLine(line), line);
        foreach (var line in data.RootElement.GetProperty("kept").EnumerateArray().Select(item => item.GetString()!))
            Assert.False(ScreenTextKinds.IsButtonBarLine(line), line);
    }

    /// <summary>Haritanın alanları: görev kartı, sekmeler (dedektörün bulduğu), sağ alttaki tuş çubuğu ve hazır mesaj alanı.</summary>
    private static List<(WatchedArea Area, Reading Reading)> MapAreas(out Frame image)
    {
        var directory = Directory();
        image = Jpeg.Load(Path.Combine(directory, "gta6-harita-kart.jpg"));
        using var fixture = JsonDocument.Parse(File.ReadAllText(Path.Combine(directory, "ocr", "screen", "gta6-harita-kart.json")));
        var root = fixture.RootElement;
        var areas = new List<(WatchedArea, Reading)>();
        // #1662 fotoğrafları: harita menü sayılmadığında (#1391) sekmeler ve kart menü dışı otomatik alandır.
        foreach (var area in root.GetProperty("areas").EnumerateArray())
        {
            var lines = area.GetProperty("lines").EnumerateArray().Select(Line).ToList();
            if (lines.Count == 0) continue;
            areas.Add((new WatchedArea(area.GetProperty("id").GetString()!, "Auto", Region(area.GetProperty("region"))) { Auto = true },
                       new Reading(lines)));
        }
        // Sağ alttaki tuş çubuğu: karenin okumasından, alana oranlı kutularla.
        var bar = new CropRegion(0.68, 0.98, 0.82, 0.99);
        var barLines = root.GetProperty("lines").EnumerateArray().Select(Line)
            .Where(line => line.Box is { } b && b.Left >= bar.Left && b.Top >= bar.Top && b.Bottom <= bar.Bottom)
            .Select(line =>
            {
                var b = line.Box!.Value;
                var w = bar.Right - bar.Left;
                var h = bar.Bottom - bar.Top;
                return line with
                {
                    Box = new TextBox((b.Left - bar.Left) / w, (b.Top - bar.Top) / h, (b.Right - bar.Left) / w, (b.Bottom - bar.Top) / h),
                    Words = null,
                };
            }).ToList();
        Assert.Equal(5, barLines.Count);
        areas.Add((new WatchedArea("auto-bar", "Auto", bar) { Auto = true }, new Reading(barLines)));
        foreach (var preset in root.GetProperty("presets").EnumerateArray())
            areas.Add((new WatchedArea(preset.GetProperty("id").GetString()!, "Preset", Region(preset.GetProperty("region"))) { RequiresPanel = true },
                       new Reading([.. preset.GetProperty("lines").EnumerateArray().Select(Line)])));
        return areas;
    }

    /// <summary>
    /// RegionWatcher'ın okuma yolu (ReadCandidate + CommitAsync): kapalı türün alanı okunmaz, tuş çubuğu atılır, aday kurulur,
    /// türü kapalıysa çizilmez. Çizilen alanların paragrafları.
    /// </summary>
    private static Dictionary<string, IReadOnlyList<string>> Drawn(bool buttonPrompts)
    {
        bool Allows(ScreenTextKind kind) => kind switch
        {
            ScreenTextKind.Help => buttonPrompts,
            ScreenTextKind.Menu or ScreenTextKind.Other => false,
            _ => true,
        };
        var drawn = new Dictionary<string, IReadOnlyList<string>>();
        foreach (var (area, original) in MapAreas(out var image))
        {
            if (!ScreenTextKinds.Reads(area, Allows)) continue;
            // Harita açıkken hazır mesaj alanı tuş çubuğunu okumaz (#1717, CS-YE6CTV); RegionWatcher.ReadCandidate ile aynı.
            var source = ScreenTextKinds.DropsMapBar(area, original.Lines.Select(line => line.Text)) ? Reading.Empty : original;
            var reading = ScreenTextKinds.DropsButtonBar(area, Allows) ? ScreenTextKinds.WithoutButtonBar(source) : source;
            var made = RegionWatcher.MakeCandidate(reading, area.Region, RegionCropper.Crop(image, area.Region), auto: area.Auto,
                menu: area.Menu, styled: true, kind: ScreenTextKinds.Of(area), screen: image, beside: false);
            if (made.Paragraphs.Count == 0) continue;
            if (area.Auto && RegionWatcher.Kind(area, made) is { } kind && !Allows(kind)) continue;
            drawn[area.Id] = made.Paragraphs;
        }
        return drawn;
    }

    private static readonly string[] BarWords = ["RECENTER", "VIEW", "MARKER", "DESTINATION", "EXIT", "R3", "L3"];

    [Fact]
    public void SwitchOffKeepsTheMissionCardAndDropsTheButtonBar()
    {
        var drawn = Drawn(buttonPrompts: false);
        Assert.True(drawn.TryGetValue("auto-1", out var card), string.Join(" | ", drawn.Keys));
        Assert.Contains(card, paragraph => paragraph.Contains("summer wear."));
        Assert.DoesNotContain("auto-bar", drawn.Keys);
        Assert.DoesNotContain("auto-2", drawn.Keys);
        foreach (var (id, paragraphs) in drawn)
            Assert.DoesNotContain(paragraphs, paragraph => BarWords.Any(word => paragraph.Contains(word, StringComparison.Ordinal)));
    }

    [Fact]
    public void SwitchOnTranslatesTheButtonBarToo()
    {
        var drawn = Drawn(buttonPrompts: true);
        Assert.Contains("auto-1", drawn.Keys);
        Assert.True(drawn.TryGetValue("auto-bar", out var bar), string.Join(" | ", drawn.Keys));
        Assert.Contains(bar, paragraph => paragraph.Contains("MARKER"));
        Assert.Contains("auto-2", drawn.Keys);
        // Gerçek karede mesaj alanı tuş çubuğunu ("RECENTER L3", "2D VIEW") ve kartın kesik satırlarını okuyor; çizilmez,
        // tuş çubuğu yalnız otomatik alandan (#1717, CS-YE6CTV).
        Assert.DoesNotContain("preset-phone", drawn.Keys);
    }

    /// <summary>
    /// #1717 (CS-YE6CTV, Windows beta.125, Xbox): harita açıkken hazır mesaj alanı tuş çubuğunu okuyunca yer adları
    /// ("STREETWEAR", "Bayside", kartın "DONKS" etiketi) satıra katılıyor, örtüler 5,6-6,3 boyda çiziliyordu. Günlükteki 5
    /// okuma mesaj alanında çizilmez; otomatik alanda ve gerçek mesaj kartında okuma sürer. Ortak veri
    /// (testdata/frames/ocr/map-bar-messages.json): Mac/iPhone ve Android aynı dosyayı okur.
    /// </summary>
    [Fact]
    public void MessagesAreaLeavesTheMapButtonBarToTheAutoArea()
    {
        using var data = JsonDocument.Parse(File.ReadAllText(Path.Combine(Directory(), "ocr", "map-bar-messages.json")));
        var messages = GameAreaPresets.Areas("GTA 6").Single(area => area.Id == GameAreaPresets.PhoneId);
        var auto = new WatchedArea("auto-2", ScreenTextDetector.AreaName, new CropRegion(0.69, 1.0, 0.84, 1.0)) { Auto = true };
        static List<string> Lines(JsonElement item) => [.. item.EnumerateArray().Select(line => line.GetString()!)];
        foreach (var item in data.RootElement.GetProperty("dropped").EnumerateArray())
        {
            Assert.True(ScreenTextKinds.DropsMapBar(messages, Lines(item)), string.Join(" | ", Lines(item)));
            Assert.False(ScreenTextKinds.DropsMapBar(auto, Lines(item)), string.Join(" | ", Lines(item)));
        }
        foreach (var item in data.RootElement.GetProperty("kept").EnumerateArray())
            Assert.False(ScreenTextKinds.DropsMapBar(messages, Lines(item)), string.Join(" | ", Lines(item)));
    }
}
