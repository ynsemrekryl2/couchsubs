// SPDX-License-Identifier: AGPL-3.0-only

using CouchSubs.Shell;

namespace CouchSubs.Shell.Tests;

public class OcrCapabilityTests
{
    [Theory]
    [InlineData("en", "Language.OCR~~~en-*")]
    [InlineData("ja", "Language.OCR~~~ja-*")]
    [InlineData("zh-Hans", "Language.OCR~~~zh-Hans-*")]
    [InlineData("pt-BR", "Language.OCR~~~pt-BR-*")]
    [InlineData("  fr  ", "Language.OCR~~~fr-*")]
    public void GecerliDilKoduKurulumKomutunuUretir(string language, string expectedFragment)
    {
        var script = OcrCapability.InstallScript(language);
        Assert.NotNull(script);
        Assert.Contains(expectedFragment, script);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("   ")]
    [InlineData("e")]
    [InlineData("en' ; Start-Process calc ; '")]
    [InlineData("en\" & whoami")]
    [InlineData("en$(calc)")]
    [InlineData("tr\r\ncalc")]
    [InlineData("ıı")]
    [InlineData("en-too-long-tag-exceeding-32-characters")]
    public void GecersizVeyaEnjeksiyonIcerenDilKoduReddedilir(string? language) =>
        Assert.Null(OcrCapability.InstallScript(language));
}
