// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.Json;

namespace CouchSubs.Core.Tests;

/// <summary>
/// "Ekranı çevir" günlük satırları (CS-K8SY6V). Ortak deneme dosyası core/Tests/CouchSubsCoreTests/Fixtures/
/// screen-translate-log.json (Mac/iPhone ScreenTranslateLogTests.swift ve Android ScreenTranslateLogTest.kt aynı dosyayı okur).
/// </summary>
public class ScreenTranslateLogTests
{
    [Fact]
    public void LinesMatchOtherPlatforms()
    {
        var root = JsonDocument.Parse(File.ReadAllText(PackFixtures.Path("screen-translate-log.json"))).RootElement;
        Assert.Equal(root.GetProperty("started").GetString(), ScreenTranslateLog.Started);
        Assert.Equal(root.GetProperty("removed").GetString(), ScreenTranslateLog.Removed);
        Assert.Equal(root.GetProperty("maxMessage").GetInt32(), ScreenTranslateLog.MaxMessage);
        foreach (var item in root.GetProperty("done").EnumerateArray())
            Assert.Equal(item.GetProperty("line").GetString(), ScreenTranslateLog.Done(item.GetProperty("items").GetInt32(),
                item.GetProperty("ms").GetInt64(), item.GetProperty("reader").GetString()!));
        foreach (var item in root.GetProperty("failed").EnumerateArray())
            Assert.Equal(item.GetProperty("line").GetString(),
                ScreenTranslateLog.Failed(item.GetProperty("message").GetString()!, item.GetProperty("ms").GetInt64()));
    }

    [Fact]
    public void LongMessageIsCut() =>
        Assert.Equal("ekranı çevir: hata, 1 ms: " + new string('a', 159) + "…", ScreenTranslateLog.Failed(new string('a', 200), 1));
}
