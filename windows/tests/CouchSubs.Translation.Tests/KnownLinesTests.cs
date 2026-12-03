// SPDX-License-Identifier: AGPL-3.0-only

using System.Text;
using System.Text.Json;
using CouchSubs.Core;

namespace CouchSubs.Translation.Tests;

/// <summary>
/// Bilinen satırlar kapısı (<see cref="KnownLines"/>): ortak deneme dosyası core/Tests/CouchSubsCoreTests/Fixtures/known-lines.json
/// (tools/packs/knownfixture.py; Mac KnownLinesTests.swift ve Android KnownLinesTest.kt aynı dosyayı okur).
/// </summary>
public class KnownLinesTests
{
    private static string FixturePath(string name, [System.Runtime.CompilerServices.CallerFilePath] string source = "") =>
        Path.GetFullPath(Path.Combine(Path.GetDirectoryName(source)!, "..", "..", "..", "core", "Tests", "CouchSubsCoreTests", "Fixtures", name));

    private static JsonElement Fixture() => JsonDocument.Parse(File.ReadAllText(FixturePath("known-lines.json"))).RootElement;

    private static KnownLines Known() =>
        KnownLines.Decode(Encoding.UTF8.GetBytes(Fixture().GetProperty("set").GetRawText()), "gta-6-known");

    private static readonly Dictionary<string, KnownHow> Hows = new()
    {
        ["exact"] = KnownHow.Exact, ["sentences"] = KnownHow.Sentences, ["corrected"] = KnownHow.Corrected, ["fuzzy"] = KnownHow.Fuzzy,
    };

    [Fact]
    public void Decode()
    {
        var lines = Known();
        Assert.Equal("gta-6-known", lines.Id);
        Assert.Equal("Grand Theft Auto VI (bilinen satırlar)", lines.Title);
        Assert.True(lines.Count > 10);
        Assert.True(lines.HasFuzzy);
        Assert.Throws<InvalidDataException>(() =>
            KnownLines.Decode(Encoding.UTF8.GetBytes("""{"format":2,"entries":{"0123456789abcdef":"x"}}"""), "x"));
    }

    [Fact]
    public void Cases()
    {
        var lines = Known();
        foreach (var item in Fixture().GetProperty("cases").EnumerateArray())
        {
            var read = item.GetProperty("read").GetString()!;
            var verdict = lines.Check(read);
            if (item.GetProperty("text").ValueKind == JsonValueKind.Null)
            {
                Assert.True(verdict is null, $"{read}: {(item.TryGetProperty("why", out var why) ? why.GetString() : "")}");
                continue;
            }
            Assert.True(verdict is not null, read);
            Assert.Equal(item.GetProperty("text").GetString(), verdict!.Text);
            var dropped = item.TryGetProperty("dropped", out var list) ? list.EnumerateArray().Select(x => x.GetString()!).ToList() : [];
            Assert.Equal(dropped, verdict.Dropped);
            Assert.Equal(Hows[item.GetProperty("how").GetString()!], verdict.How);
        }
    }

    [Fact]
    public void LibraryFindsSetByGameAndPacksSkipIt()
    {
        var directory = Path.Combine(Path.GetTempPath(), "known-" + Guid.NewGuid());
        Directory.CreateDirectory(directory);
        try
        {
            File.WriteAllText(Path.Combine(directory, "gta-6-known.json"), Fixture().GetProperty("set").GetRawText());
            File.WriteAllText(Path.Combine(directory, "gta-6.json"),
                """{"format":1,"id":"gta-6","title":"Grand Theft Auto VI","entries":{"0123456789abcdef":"Tamam."}}""");
            var library = new KnownLinesLibrary(directory);
            // İlk istek beklemez (okuma arka planda başlar); hazır olunca küme gelir.
            library.WarmUp();
            Assert.Equal(Known().Count, library.For("Grand Theft Auto VI")?.Count);
            Assert.NotNull(library.For("GTA 6"));
            Assert.Null(library.For("Mafia: The Old Country"));
            Assert.Null(library.For(null));
            var packs = new GamePackLibrary(null, directory);
            Assert.Equal(["gta-6"], packs.Packs.Select(p => p.Id).ToList());
        }
        finally
        {
            Directory.Delete(directory, recursive: true);
        }
    }

    [Fact]
    public void GateLogsSetChangesAndCachesVerdicts()
    {
        var directory = Path.Combine(Path.GetTempPath(), "known-" + Guid.NewGuid());
        Directory.CreateDirectory(directory);
        try
        {
            File.WriteAllText(Path.Combine(directory, "gta-6-known.json"), Fixture().GetProperty("set").GetRawText());
            var library = new KnownLinesLibrary(directory);
            library.WarmUp();
            string? game = "Grand Theft Auto VI";
            var log = new List<string>();
            var gate = library.Gate(() => game, log.Add);
            Assert.True(gate("OPEN").IsUnknown);
            Assert.Same(gate("OPEN"), gate("OPEN"));
            Assert.Equal("Okay.", gate("Okay.").Verdict?.Text);
            Assert.Single(log);
            Assert.Contains("kümesi etkin", log[0]);
            game = "Mafia: The Old Country";
            Assert.Same(KnownGate.Open, gate("OPEN"));
            Assert.Equal(2, log.Count);
            Assert.Contains("kümesi yok", log[1]);
        }
        finally
        {
            Directory.Delete(directory, recursive: true);
        }
    }

    private sealed class Reader(params string[] texts) : ITextReader
    {
        private readonly Queue<string> texts = new(texts);
        public string Read(Frame image) { lock (texts) return texts.Count == 0 ? "" : texts.Dequeue(); }
    }

    private sealed class Sender : ISubtitleSender
    {
        public List<string> Sent { get; } = [];
        public int Clears { get; private set; }
        public void SendSubtitle(string text, int durationMs = 15000, TextBox? box = null, bool paragraphs = false, bool replaces = false)
        {
            lock (Sent) Sent.Add(text);
        }
        public void Clear() => Clears++;
    }

    private sealed class Translator : ITextTranslator
    {
        public List<string> Requested { get; } = [];
        public Task<string> TranslateAsync(string text, CancellationToken cancellationToken = default)
        {
            lock (Requested) Requested.Add(text);
            return Task.FromResult("TR: " + Rot13(text));
        }
    }

    /// <summary>Çeviri kaynağına benzemesin (kararlayıcı aynı metni çeviri saymaz); geri çevrilince kaynak çıkar.</summary>
    private static string Rot13(string text) => new([.. text.Select(c => c switch
    {
        >= 'a' and <= 'z' => (char)('a' + (c - 'a' + 13) % 26),
        >= 'A' and <= 'Z' => (char)('A' + (c - 'A' + 13) % 26),
        _ => c,
    })]);

    public static IEnumerable<object[]> PipelineCases() =>
        Fixture().GetProperty("pipeline").EnumerateArray().Select(item => new object[] { item.GetProperty("name").GetString()! }).ToList();

    [Theory]
    [MemberData(nameof(PipelineCases))]
    public async Task Pipeline(string name)
    {
        var lines = Known();
        var item = Fixture().GetProperty("pipeline").EnumerateArray().First(c => c.GetProperty("name").GetString() == name);
        var pack = item.GetProperty("pack").EnumerateObject().ToDictionary(p => p.Name, p => p.Value.GetString()!);
        var reads = new List<string>();
        foreach (var read in item.GetProperty("reads").EnumerateArray())
            for (var i = 0; i < read.GetProperty("times").GetInt32(); i++) reads.Add(read.GetProperty("text").GetString()!);
        var frameMs = item.GetProperty("frameMs").GetInt32();
        long clock = 0;
        var translator = new Translator();
        var sender = new Sender();
        var log = new List<string>();
        var offers = new List<string>();
        var packOnly = item.TryGetProperty("packOnly", out var flag) && flag.GetBoolean();
        var pipeline = new SubtitlePipeline(new Reader([.. reads]), translator, sender, clock: () => clock)
        {
            Log = log.Add,
            PackOnly = packOnly,
        };
        pipeline.PackLookup = text => pack.TryGetValue(text, out var turkish) ? new PackMatch(turkish, []) : null;
        pipeline.PackMissed += text => { lock (offers) offers.Add(text); };
        if (item.GetProperty("gate").GetBoolean()) pipeline.KnownLookup = text => KnownLinesLibrary.Check(text, lines);
        foreach (var _ in reads)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion());
            await pipeline.WaitForTranslationsAsync();
            clock += frameMs;
        }
        await pipeline.WaitForTranslationsAsync();
        var shown = sender.Sent.Select(text => text.StartsWith("TR: ", StringComparison.Ordinal) ? Rot13(text[4..]) : text).ToList();
        var trace = $"{name}\nmotor: {string.Join(" | ", translator.Requested)}\ngösterilen: {string.Join(" | ", shown)}\n"
                    + $"havuz: {string.Join(" | ", offers)}\ntemizleme: {sender.Clears}\n{string.Join("\n", log)}";
        var expect = item.GetProperty("expect");
        List<string> List(string key) => [.. expect.GetProperty(key).EnumerateArray().Select(c => c.GetString()!)];
        Assert.True(List("engineCalls").SequenceEqual(translator.Requested), trace);
        Assert.True(List("shown").SequenceEqual(shown), trace);
        Assert.True(List("poolOffers").SequenceEqual(offers), trace);
        Assert.True(sender.Clears >= expect.GetProperty("minClears").GetInt32(), trace);
        if (expect.TryGetProperty("maxClears", out var most)) Assert.True(sender.Clears <= most.GetInt32(), trace);
        if (expect.TryGetProperty("logContains", out var text)) Assert.True(log.Any(line => line.Contains(text.GetString()!)), trace);
        Assert.True(log.Any(line => line.Contains("oyun metninde yok, atlandı")) == expect.GetProperty("skippedLog").GetBoolean(), trace);
    }
}
