// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.Json;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Satır başındaki konuşma işaretinin okunuşu ("II Let's go.") atılır, aynı repliğin iki okunuşu (işaretli/işaretsiz,
/// adlı/adsız) birbirinin yerine geçip TV'de sürekli yeniden çizilmez (GitHub #1443, GTA 6). Kurallar ortak deneme
/// dosyasından (core/Tests/CouchSubsCoreTests/Fixtures/speaker-mark.json; Mac SpeakerMarkTests.swift ve Android
/// SpeakerMarkTest.kt aynı dosyayı okur).
/// </summary>
public class SpeakerMarkTests
{
    private static JsonElement Vectors(string name)
    {
        using var fixture = JsonDocument.Parse(File.ReadAllText(PackFixtures.Path("speaker-mark.json")));
        return fixture.RootElement.GetProperty(name).Clone();
    }

    [Fact]
    public void CleanDropsLeadingMark()
    {
        foreach (var vector in Vectors("clean").EnumerateArray())
            Assert.Equal(vector.GetProperty("out").GetString(), OcrNoise.Clean(vector.GetProperty("in").GetString()!));
    }

    [Fact]
    public void JoinedRowDropsLeadingMark()
    {
        foreach (var vector in Vectors("joined").EnumerateArray())
            Assert.Equal(vector.GetProperty("out").GetString(), OcrNoise.WithoutLeadingMark(vector.GetProperty("in").GetString()!));
    }

    /// <summary>Satır sonundaki eşsiz kapanış imi ("You in?)") atılır; eşli parantez ve gülen yüz kalır (#1735 beta.124).</summary>
    [Fact]
    public void TrailingCloserIsDropped()
    {
        foreach (var vector in Vectors("trailing").EnumerateArray())
            Assert.Equal(vector.GetProperty("out").GetString(),
                OcrNoise.WithoutTrailingMark(vector.GetProperty("in").GetString()!, vector.GetProperty("others").GetString()!));
    }

    /// <summary>Ayrı okunan ")" satır birleşince cümleye yapışmaz; iki satıra bölünen parantez ("(Laughs and" / "coughs)") kalır.</summary>
    [Fact]
    public void ReadingDropsTrailingCloser()
    {
        var split = new Reading([new TextLine("Lucia: Yeah. You in?", new TextBox(0.30, 0.80, 0.60, 0.85)),
                                 new TextLine(")", new TextBox(0.61, 0.80, 0.62, 0.85))]);
        Assert.Equal(["Lucia: Yeah. You in?"], split.WithoutOcrNoise().JoiningRows().WithoutLeadingMarks().Lines.Select(line => line.Text));
        var glued = new Reading([new TextLine("Lucia: Yeah. You in?)", new TextBox(0.30, 0.80, 0.60, 0.85))]);
        Assert.Equal(["Lucia: Yeah. You in?"], glued.WithoutOcrNoise().Lines.Select(line => line.Text));
        var wrapped = new Reading([new TextLine("(Laughs and", new TextBox(0.30, 0.80, 0.60, 0.85)),
                                   new TextLine("coughs)", new TextBox(0.30, 0.86, 0.50, 0.91))]);
        Assert.Equal(["(Laughs and", "coughs)"], wrapped.WithoutOcrNoise().Lines.Select(line => line.Text));
    }

    [Fact]
    public void JoiningRowsKeepsMarkOutOfSentence()
    {
        var reading = new Reading([new TextLine("II", new TextBox(0.10, 0.80, 0.12, 0.85)),
                                   new TextLine("Let's go.", new TextBox(0.13, 0.80, 0.30, 0.85))]);
        Assert.Equal(["Let's go."], reading.WithoutOcrNoise().JoiningRows().WithoutLeadingMarks().Lines.Select(line => line.Text));
    }

    [Fact]
    public void PoolRejectsMarkedLine()
    {
        foreach (var vector in Vectors("pool").EnumerateArray())
        {
            var text = vector.GetProperty("text").GetString()!;
            Assert.True(LinePool.Accepts(text) == vector.GetProperty("accepts").GetBoolean(), text);
        }
    }

    [Fact]
    public void SpeakerColonReadAsParenthesis()
    {
        foreach (var vector in Vectors("speaker").EnumerateArray())
        {
            var text = vector.GetProperty("in").GetString()!;
            var split = SpeakerPrefix.Parse(text);
            Assert.True(vector.GetProperty("name").GetString() == split?.Name, text);
            Assert.True(vector.GetProperty("body").GetString() == split?.Body, text);
        }
    }

    [Fact]
    public void PrefixedRereadIsNotNewLine()
    {
        foreach (var vector in Vectors("prefixedReread").EnumerateArray())
        {
            var source = vector.GetProperty("source").GetString()!;
            Assert.True(vector.GetProperty("reread").GetBoolean()
                == SubtitlePipeline.IsPrefixedReread(source, vector.GetProperty("previous").GetString()!), source);
        }
    }

    /// <summary>
    /// Günlükteki dizi (#1443 beta.113): çevrilen satırın ardından başına çöp ya da bozuk ad okunmuş hali gelir; replik
    /// ikinci kez çevrilmez. Başka bir satır geldikten ya da bölge temizlendikten sonra aynı replik yine çevrilir.
    /// </summary>
    [Theory]
    [InlineData("That sounds nice.", "Jason- That sounds nice.")]
    [InlineData("Mind your step.", "lil.-- Mind your step.")]
    [InlineData("Mind your step.", "D/ Eiit: Mind your step.")]
    [InlineData("Okay, that's cool. Whenever you want to go..", "1_• Okay, that's cool. Whenever you want to go..")]
    [InlineData("Stranger: Ha! Never!!", "Strat-Iger: Ha! Never!")]
    [InlineData("Good, head upstairs.", "Rati\" Good, head upstairs.")]
    public async Task PrefixedReadingIsTranslatedOnce(string line, string prefixed)
    {
        foreach (var hold in new[] { false, true })
        {
            long clock = 0;
            var frames = Enumerable.Repeat(line, 6).Concat(Enumerable.Repeat(prefixed, 10)).ToArray();
            var translator = new FakeTranslator();
            var pipeline = new SubtitlePipeline(new FakeReader(frames), translator, new FakeSender(), clock: () => clock) { HoldWithoutPacks = hold };
            foreach (var _ in frames)
            {
                await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion());
                await pipeline.WaitForTranslationsAsync();
                clock += 150;
            }
            Assert.Single(translator.Requested);
        }
    }

    [Fact]
    public async Task PrefixedReadingAfterClearIsTranslated()
    {
        long clock = 0;
        var frames = Enumerable.Repeat("That sounds nice.", 6).Concat(Enumerable.Repeat("", 12))
            .Concat(Enumerable.Repeat("Jason- That sounds nice.", 6)).ToArray();
        var translator = new FakeTranslator();
        var pipeline = new SubtitlePipeline(new FakeReader(frames), translator, new FakeSender(), clock: () => clock);
        foreach (var _ in frames)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion());
            await pipeline.WaitForTranslationsAsync();
            clock += 150;
        }
        Assert.Equal(2, translator.Requested.Count);
    }

    /// <summary>
    /// Hogwarts Legacy (#1443 beta.114): iki satırlık altyazı adsız çevrildikten sonra konuşan adıyla tek satırı okunur
    /// ("Professor Fig: Yes. A powerful-magic … that seems"); replik ikinci kez çevrilmez.
    /// </summary>
    [Fact]
    public async Task NamedRowOfTwoRowSubtitleIsTranslatedOnce()
    {
        var two = new Reading([new TextLine("Yes. A powerful magic wielded by a rare few — that seems", new TextBox(0.20, 0.80, 0.80, 0.84)),
                               new TextLine("to have been lost to time.", new TextBox(0.38, 0.85, 0.62, 0.89))]);
        var named = new Reading([new TextLine("Professor Fig: Yes. A powerful-magic wielded by a rare few — that seems",
                                              new TextBox(0.17, 0.80, 0.83, 0.84))]);
        foreach (var hold in new[] { false, true })
        {
            long clock = 0;
            var frames = Enumerable.Repeat(two, 6).Concat(Enumerable.Repeat(named, 10)).ToArray();
            var translator = new FakeTranslator();
            var pipeline = new SubtitlePipeline(new ReadingsReader(frames), translator, new FakeSender(), clock: () => clock) { HoldWithoutPacks = hold };
            foreach (var _ in frames)
            {
                await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion());
                await pipeline.WaitForTranslationsAsync();
                clock += 150;
            }
            Assert.Single(translator.Requested);
        }
    }

    private sealed class ReadingsReader(Reading[] readings) : ITextReader
    {
        private int next;
        public string Read(Frame image) => ReadLines(image, false).Text;
        public Reading ReadLines(Frame image, bool deep) => next < readings.Length ? readings[next++] : new Reading([]);
    }

    [Fact]
    public void VariantsDoNotReplaceEachOther()
    {
        foreach (var vector in Vectors("stabilizer").EnumerateArray())
        {
            long time = 0;
            var stabilizer = new SubtitleStabilizer(clock: () => time);
            var actions = new List<string>();
            foreach (var read in vector.GetProperty("reads").EnumerateArray())
            {
                var action = stabilizer.Feed(read.GetString()!);
                if (action.Kind != StabilizerKind.None) actions.Add($"{action.Kind.ToString().ToLowerInvariant()}: {action.Text}");
                time += 100;
            }
            Assert.True(vector.GetProperty("actions").EnumerateArray().Select(item => item.GetString()!).SequenceEqual(actions),
                vector.GetProperty("name").GetString() + ": " + string.Join(" | ", actions));
        }
    }
}
