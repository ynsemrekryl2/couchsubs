// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core.Tests;

/// <summary>
/// Paket köşe yazısını, plakayı ya da tabelayı atlayınca (<see cref="PackMatch.Skipped"/>) TV'ye giden kutu yalnız kalan
/// satırları kaplar (GTA 6, Android TV kaydı: "MAY LEONIDA IN TEL / HB65 / D's moving up in the world, / so we get to pick
/// up some of the slack." okununca örtü iki satır yukarı uzanıyordu). Mac PackKeptBoxPipelineTests, Android PackKeptBoxTest aynı.
/// </summary>
public class PackKeptBoxTests
{
    private const string Turkish = "D yükseliyor,\no yüzden boşluğu biz dolduracağız.";

    private static TextLine Line(string text, double top, double width = 0.4) =>
        new(text, new TextBox(0.5 - width / 2, top, 0.5 + width / 2, top + 0.024), 0.95);

    private static readonly Reading Block = new([Line("MAY LEONIDA IN TEL", 0.80, 0.2), Line("HB65", 0.83, 0.05),
        Line("D's moving up in the world,", 0.868), Line("so we get to pick up some of the slack.", 0.894)]);

    private static async Task<FakeSender> Run(IReadOnlyList<int>? skipped)
    {
        var sender = new FakeSender();
        long clock = 0;
        var pipeline = new SubtitlePipeline(new LinesReader(Block), new FakeTranslator(), sender, clock: () => clock)
        {
            PackWait = 0,
            CleanWait = 0,
            PackLookup = text => text.Contains("D's moving up", StringComparison.Ordinal)
                ? new PackMatch(Turkish, [], skipped) : null,
        };
        for (var i = 0; i < 2; i++)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion(0, 1, 0, 1));
            await pipeline.WaitForTranslationsAsync();
            clock += 100;
        }
        return sender;
    }

    [Fact]
    public async Task BoxLeavesOutTheSkippedPlateAndSign()
    {
        var sender = await Run([0, 1]);
        Assert.Equal([Turkish], sender.Sent);
        var box = Assert.Single(sender.Boxes)!.Value;
        // Kutu yalnız iki altyazı satırını kaplar: üstteki plaka (0,83) ve tabela (0,80) dışarıda.
        Assert.Equal(0.868, box.Top, 3);
        Assert.Equal(0.918, box.Bottom, 3);
    }

    [Fact]
    public async Task WithoutSkippedLinesTheWholeBlockIsSent()
    {
        var sender = await Run(null);
        var box = Assert.Single(sender.Boxes)!.Value;
        Assert.True(box.Top < 0.81, $"bütün blok beklenirdi: {box}");
    }
}
