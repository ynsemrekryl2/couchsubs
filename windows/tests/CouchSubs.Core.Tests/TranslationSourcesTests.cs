// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.Json;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Altyazı satırlarının kaynak özeti (CS-UPX35S): 30 sn'lik pencerede paket/önbellek/sözlük/aslı/motor sayıları, motor
/// adları ve motora giden ilk üç satırın başı. Ortak deneme dosyası core/Tests/CouchSubsCoreTests/Fixtures/
/// translation-sources.json (Mac TranslationSourcesTests.swift ve Android TranslationSourcesTest.kt aynı dosyayı okur).
/// </summary>
public class TranslationSourcesTests
{
    [Fact]
    public void SummaryLines()
    {
        var root = JsonDocument.Parse(File.ReadAllText(PackFixtures.Path("translation-sources.json"))).RootElement;
        var sources = new TranslationSources(root.GetProperty("windowMs").GetInt64());
        foreach (var item in root.GetProperty("records").EnumerateArray())
        {
            var engine = item.GetProperty("engine");
            var line = sources.Record(item.GetProperty("origin").GetString()!,
                engine.ValueKind == JsonValueKind.Null ? null : engine.GetString(),
                item.GetProperty("source").GetString()!, item.GetProperty("at").GetInt64());
            var expected = item.GetProperty("line");
            Assert.True((expected.ValueKind == JsonValueKind.Null ? null : expected.GetString()) == line, $"{item}\n{line}");
        }
    }

    [Fact]
    public void ProbeOrigin()
    {
        var probe = new TranslationProbe();
        Assert.Equal((TranslationSources.Engine, (string?)null), probe.Origin());
        var cache = new TranslationCache(engine: "marian");
        cache.Store("Run!", "Koş!");
        TranslationProbe.Current = probe;
        try
        {
            cache.TryGet("Run!", out _);
            Assert.Equal((TranslationSources.Cache, (string?)null), probe.Origin());
            probe.NoteGlossary();
            Assert.Equal((TranslationSources.Glossary, (string?)null), probe.Origin());
            cache.Store("Go!", "Git!");
            Assert.Equal((TranslationSources.Engine, (string?)"marian"), probe.Origin());
        }
        finally
        {
            TranslationProbe.Current = null;
        }
    }

    private sealed class Translator(TranslationCache cache) : ITextTranslator
    {
        public Task<string> TranslateAsync(string text, CancellationToken cancellationToken = default)
        {
            if (cache.TryGet(text, out var known)) return Task.FromResult(known);
            var translated = "TR: " + GrowingLinesTests.Rot13(text);
            cache.Store(text, translated);
            return Task.FromResult(translated);
        }
    }

    /// <summary>Okuma hattı: paket satırı, motor satırı ve ünlem sayılır; pencere dolunca özet altyazı günlüğüne bir kez yazılır.</summary>
    [Fact]
    public async Task PipelineWritesSummary()
    {
        string[] lines = ["Get in the car.", "Where the hell are you going now?", "Hey!", "We need to leave this place right now.",
            "This one closes the window for sure."];
        var reads = lines.SelectMany(line => Enumerable.Repeat(line, 4)).ToArray();
        long clock = 0;
        var log = new List<string>();
        var pipeline = new SubtitlePipeline(new FakeReader(reads), new Translator(new TranslationCache(engine: "marian")), new FakeSender(),
            clock: () => clock) { Log = log.Add };
        pipeline.PackLookup = text => text == "Get in the car." ? new PackMatch("Arabaya bin.", []) : null;
        for (var i = 0; i < reads.Length; i++)
        {
            // Son satır pencere dolduktan sonra gelir.
            if (i == 16) clock += TranslationSources.WindowMs;
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion());
            await pipeline.WaitForTranslationsAsync();
            clock += 100;
        }
        await pipeline.WaitForTranslationsAsync();
        var summaries = log.Where(line => line.StartsWith("çeviri kaynakları", StringComparison.Ordinal)).ToList();
        var trace = string.Join("\n", log);
        var summary = Assert.Single(summaries);
        Assert.Contains("paket 1,", summary);
        Assert.Contains("aslı 1,", summary);
        Assert.Contains("(marian ", summary);
        Assert.Contains("motora giden: \"Where the hell are you going now?\"", summary);
        Assert.True(trace.Length > 0);
    }
}
