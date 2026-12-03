// SPDX-License-Identifier: AGPL-3.0-only
namespace CouchSubs.Core.Tests;

/// <summary>
/// "Üstünü örtsün" örtüsü yeni satırın çevirisini beklerken yanlardan İngilizce gösteriyordu (TCL Android TV katmanı, GTA 6:
/// iki kayıtta 420 yeni satırın 171'i eski örtünün dışında). Çeviriye giden yeni satırın kutusu çeviri beklenmeden TV'ye
/// gider (<c>subtitle-box</c>); aynı kutu ve ekrandaki satırın uzamış okuması gönderilmez. Mac/iPhone (SubtitleBoxTests.swift)
/// ve Android (SubtitleBoxTest.kt) aynı.
/// </summary>
public class SubtitleBoxTests
{
    private static readonly Dictionary<string, string> Turkish = new()
    {
        ["We have to move now."] = "Hemen gitmeliyiz.",
        ["I told you this was a bad idea, but you never listen to me."] = "Bunun kötü fikir olduğunu söyledim ama beni hiç dinlemiyorsun.",
        ["Keep your head down."] = "Başını eğik tut.",
        ["We have to move now, before the cops show up."] = "Polis gelmeden hemen gitmeliyiz.",
    };

    /// <summary>Altyazı ve kutu olaylarını sırasıyla tutar.</summary>
    private sealed class Sender : ISubtitleSender
    {
        public List<(string Kind, string? Text, TextBox? Box)> Events { get; } = [];
        public void SendSubtitle(string text, int durationMs = 15000, TextBox? box = null, bool paragraphs = false, bool replaces = false)
        {
            lock (Events) Events.Add(("subtitle", text, box));
        }
        public void Clear() { }
        public void SendSubtitleBox(TextBox box)
        {
            lock (Events) Events.Add(("box", null, box));
        }
        public int Boxes { get { lock (Events) return Events.Count(e => e.Kind == "box"); } }
    }

    /// <summary>Çeviri başladığı anda TV'ye kaç kutu gitmiş olduğunu not eder.</summary>
    private sealed class Translator(Sender sender) : ITextTranslator
    {
        public Dictionary<string, int> BoxesAtStart { get; } = [];
        public Task<string> TranslateAsync(string text, CancellationToken cancellationToken = default)
        {
            lock (BoxesAtStart) BoxesAtStart[text] = sender.Boxes;
            return Task.FromResult(Turkish.TryGetValue(text, out var turkish) ? turkish : "Çeviri yok");
        }
    }

    private static Reading Line(string text, double width, double top = 0.84) =>
        new([new TextLine(text, new TextBox(0.5 - width / 2, top, 0.5 + width / 2, 0.88), 0.95)]);

    private static async Task<(Sender Sender, Translator Translator)> Run(List<Reading> frames)
    {
        long clock = 0;
        var sender = new Sender();
        var translator = new Translator(sender);
        var pipeline = new SubtitlePipeline(new SequenceReader(frames), translator, sender, clock: () => clock)
        { PackWait = 0, CleanWait = 0 };
        for (var i = 0; i < frames.Count; i++)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion(0, 1, 0, 1));
            await pipeline.WaitForTranslationsAsync();
            clock += 500;
        }
        return (sender, translator);
    }

    [Fact]
    public async Task NewLineSendsItsBoxBeforeTheTranslation()
    {
        const string shortLine = "We have to move now.";
        const string wide = "I told you this was a bad idea, but you never listen to me.";
        var frames = Enumerable.Repeat(Line(shortLine, 0.3), 4).Concat(Enumerable.Repeat(Line(wide, 0.7), 4)).ToList();
        var (sender, translator) = await Run(frames);
        var subtitles = sender.Events.Where(e => e.Kind == "subtitle").ToList();
        Assert.Equal([Turkish[shortLine], Turkish[wide]], subtitles.Select(e => e.Text));
        var wideBox = Assert.IsType<TextBox>(subtitles[1].Box);
        Assert.True(wideBox.Right - wideBox.Left > 0.6, wideBox.ToString());
        // Geniş satırın kutusu çevirisi başlamadan gitti, çevirisi de aynı kutuyla geldi.
        var boxAt = sender.Events.FindIndex(e => e.Kind == "box" && e.Box == wideBox);
        var subtitleAt = sender.Events.FindIndex(e => e.Kind == "subtitle" && e.Text == Turkish[wide]);
        Assert.True(boxAt >= 0 && boxAt < subtitleAt, string.Join(" | ", sender.Events));
        Assert.Equal(2, translator.BoxesAtStart[wide]);
    }

    [Fact]
    public async Task SameBoxIsNotSentAgain()
    {
        var frames = Enumerable.Repeat(Line("We have to move now.", 0.4), 4)
            .Concat(Enumerable.Repeat(Line("Keep your head down.", 0.4), 4)).ToList();
        var (sender, _) = await Run(frames);
        // İlk satırın kutusu bir kez gitti; ikinci satır aynı yerde, örtü zaten orada.
        Assert.Equal(1, sender.Boxes);
        Assert.Equal(2, sender.Events.Count(e => e.Kind == "subtitle"));
    }

    /// <summary>
    /// Ekrandaki satırın uzamış okuması yeni satır değildir: kutusu önceden gitmez (TV'de aynı çeviriyle gelen yeniden okuma
    /// örtüyü büyütmez; kırıntı karışmış kocaman kutu görev satırına inmesin).
    /// </summary>
    [Fact]
    public async Task RevisionOfShownLineDoesNotSendItsBox()
    {
        var frames = Enumerable.Repeat(Line("We have to move now.", 0.3), 4)
            .Concat(Enumerable.Repeat(Line("We have to move now, before the cops show up.", 0.6, 0.76), 4)).ToList();
        var (sender, _) = await Run(frames);
        Assert.Equal(1, sender.Boxes);
        Assert.Equal(2, sender.Events.Count(e => e.Kind == "subtitle"));
    }
}
