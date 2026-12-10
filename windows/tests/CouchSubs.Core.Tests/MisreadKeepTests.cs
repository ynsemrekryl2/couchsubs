// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core.Tests;

/// <summary>
/// Yalnız sözlükte olmayan sözcük (argo, kesmeli ad) ya da addaki harf yüzünden bozuk sayılıp bekletilen okunur satır,
/// yerine başka satır gelince ya da bölge boşalınca atılmaz, çevrilir; gerçek OCR çöpü yine atılır (#1735 g1335,
/// Windows beta.125 günlüğü). Mac: SubtitlePipelineTests, Android: SubtitlePipelineMisreadKeepTest.
/// </summary>
public class MisreadKeepTests
{
    private static readonly Frame Image = Frame.Blank(64, 64);

    /// <summary>Windows yazım denetimini taklit eden küçük sözlük (argo eklenmeden önceki durum).</summary>
    private static readonly HashSet<string> Known = new(StringComparer.OrdinalIgnoreCase)
    {
        "what's", "going", "on", "man", "officer", "c'mon", "uh", "ma'am", "please", "back", "up", "yeah", "hello", "come",
        "in", "take", "the", "stairs", "listen", "i", "don't", "wanna", "play", "that", "card", "but", "didn't", "your",
        "lawyer", "tell", "you", "gotta", "be", "nice", "to", "me", "defend", "ears", "fir", "alight", "know",
    };

    private static IEnumerable<string> Words(string text) =>
        SpeakerPrefix.WithoutNames(text).Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries)
            .Select(token => token.Trim(".,!?;:\"'-/".ToCharArray())).Where(word => word.Length > 0);

    private static bool Unknown(string word) => word.Any(char.IsLetter) && !Known.Contains(word);

    private static bool LooksMisread(string text) => PackFuzzy.Damaged(text) || Words(text).Any(Unknown);

    private static int Score(string text) =>
        Words(text).Sum(word => Unknown(word) ? -2 * word.Length : word.Count(char.IsLetter));

    private static SubtitlePipeline Pipeline(FakeTranslator translator, Func<long> clock, params string[] frames)
    {
        var pipeline = new SubtitlePipeline(new FakeReader(frames), translator, new FakeSender(), clock: clock)
            // Bekleme uzun: bölge bekleme bitmeden boşalır (günlükte 860 ms sonra "beklerken kalktı").
            { HoldWithoutPacks = true, LooksMisread = LooksMisread, ReadingScore = Score, PackWait = 3000 };
        return pipeline;
    }

    private static async Task RunTimed(SubtitlePipeline pipeline, int frames, Action advance)
    {
        for (var i = 0; i < frames; i++)
        {
            await pipeline.ProcessAsync(Image, new CropRegion());
            await pipeline.WaitForTranslationsAsync();
            advance();
        }
    }

    /// <summary>"'Ey" sözlükte yok; satır bekletilirken bölge boşaldı. Eskiden "beklerken kalktı" diye atılıyordu.</summary>
    [Fact]
    public async Task SlangLineIsTranslatedWhenTheRegionClears()
    {
        const string line = "'Ey, what's going on, man?";
        Assert.True(LooksMisread(line));
        var translator = new FakeTranslator();
        long clock = 0;
        var frames = Enumerable.Repeat(line, 4).Concat(Enumerable.Repeat("", 12)).ToArray();
        await RunTimed(Pipeline(translator, () => clock, frames), frames.Length, () => clock += 100);
        Assert.Equal([line], translator.Requested);
    }

    /// <summary>"Yknow" yüzünden bekletilen satırın yerine yeni satır geldi: önce bekleyen çevrilir.</summary>
    [Fact]
    public async Task SlangLineIsTranslatedWhenAnotherLineArrives()
    {
        const string line = "Yknow, officer, c'mon. Uh, ma'am, please back up.";
        const string next = "Yeah, hello? Come in. Take the stairs.";
        Assert.True(LooksMisread(line));
        var translator = new FakeTranslator();
        long clock = 0;
        var frames = Enumerable.Repeat(line, 4).Concat(Enumerable.Repeat(next, 8)).ToArray();
        await RunTimed(Pipeline(translator, () => clock, frames), frames.Length, () => clock += 100);
        Assert.Equal([line, next], translator.Requested);
    }

    /// <summary>Addaki "é" OCR izi sayılıyordu ("Andrés: Listen man, …" atıldı); ad dışında iz yok, çevrilir.</summary>
    [Fact]
    public async Task AccentedSpeakerNameDoesNotDropTheLine()
    {
        const string line = "Andrés: Listen man, I don't wanna play that card,";
        const string next = "Andrés: but didn't your lawyer tell you you gotta be nice to me?";
        Assert.False(PackFuzzy.Damaged(line)); // #1735 g1033: addaki aksan iz değil
        Assert.True(PackFuzzy.Readable(line));
        var translator = new FakeTranslator();
        long clock = 0;
        var frames = Enumerable.Repeat(line, 4).Concat(Enumerable.Repeat(next, 20)).ToArray();
        var pipeline = new SubtitlePipeline(new FakeReader(frames), translator, new FakeSender(), clock: () => clock)
            { HoldWithoutPacks = true, ReadingScore = Score };
        await RunTimed(pipeline, frames.Length, () => clock += 100);
        Assert.Equal(2, translator.Requested.Count);
        Assert.EndsWith("I don't wanna play that card,", translator.Requested[0]);
        Assert.EndsWith("gotta be nice to me?", translator.Requested[1]);
    }

    /// <summary>Gerçek OCR çöpü yine atılır: sözcük içinde im, çoğu bilinmeyen sözcük, kısa çöp.</summary>
    [Theory]
    [InlineData("Dre'Quan: Alight, a)ght,")]
    [InlineData("Defend inve ears")]
    [InlineData("fir nivi")]
    [InlineData("Gb tb f.he.")]
    public async Task GarbageIsStillDropped(string garbage)
    {
        Assert.True(LooksMisread(garbage));
        var translator = new FakeTranslator();
        long clock = 0;
        var frames = Enumerable.Repeat(garbage, 4).Concat(Enumerable.Repeat("", 12)).ToArray();
        await RunTimed(Pipeline(translator, () => clock, frames), frames.Length, () => clock += 100);
        Assert.Empty(translator.Requested);
    }

    /// <summary>
    /// Yazım denetimi kısa repliği bozuk sayıyor ("César: Okay."): ad atılınca temiz ve sık sözcük taşıyor, üç sözcük
    /// şartına takılmadan çevrilir; kısa çöp yine atılır (#1735 g1033).
    /// </summary>
    [Theory]
    [InlineData("César: Okay.", true)]
    [InlineData("César: What?", true)]
    [InlineData("Gb tb", false)]
    public async Task ShortCleanReplyIsKept(string line, bool kept)
    {
        var translator = new FakeTranslator();
        long clock = 0;
        var frames = Enumerable.Repeat(line, 4).Concat(Enumerable.Repeat("", 12)).ToArray();
        var pipeline = new SubtitlePipeline(new FakeReader(frames), translator, new FakeSender(), clock: () => clock)
            { HoldWithoutPacks = true, LooksMisread = _ => true, PackWait = 3000 };
        await RunTimed(pipeline, frames.Length, () => clock += 100);
        Assert.Equal(kept ? 1 : 0, translator.Requested.Count);
    }

    [Theory]
    [InlineData("I: Y 'know, officer, c'mon-\nUh, ma'am, please back up.", true)]
    [InlineData("Andrés: Listen man, I don't wanna play that card,", true)]
    [InlineData("Y u ave to ask?", false)]
    [InlineData("Gét dovvn!", false)]
    [InlineData("Dre'Quan: Alight, a)ght,", false)]
    public void ReadableAllowsNamesAndOneStrayLetter(string text, bool readable) =>
        Assert.Equal(readable, PackFuzzy.Readable(text));
}
