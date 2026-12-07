// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core.Tests;

/// <summary>
/// Görev satırı altyazıdan ayrı, kendi yerinde (spec bölüm 5): alt ortada görev satırı + değişen altyazı. Görev hiçbir
/// altyazıya girmez, bölgesi bir kez bildirilir (yanıp sönmez), görev kalkınca bölge de kalkar.
/// </summary>
public class MissionLineTests
{
    private const string Objective = "Go to the bank.";

    [Theory]
    [InlineData(true, 0.1, 4)]
    [InlineData(true, 1.5, 4)]
    [InlineData(false, 0.1, 4)]
    [InlineData(true, 0.1, 20)]
    public async Task ObjectiveGetsItsOwnAreaOnceWhileDialogueChanges(bool below, double gap, int objectiveFirst)
    {
        var frames = ObjectiveWithDialogueTests.Frames(below, gap, objectiveFirst);
        long clock = 0;
        var translator = new FakeTranslator();
        var pipeline = new SubtitlePipeline(new SequenceReader(frames), translator, new FakeSender(), clock: () => clock)
        { PackWait = 0, CleanWait = 0 };
        var regions = new List<CropRegion?>();
        pipeline.MissionChanged += regions.Add;
        for (var i = 0; i < frames.Count; i++)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion(0, 1, 0, 1));
            await pipeline.WaitForTranslationsAsync();
            clock += 500;
        }
        // Görevin bölgesi bir kez bildirildi; altyazı beş kez değişse de değişmedi.
        var region = Assert.Single(regions, item => item is not null);
        Assert.True(region!.Top <= (below ? 0.8 : 0.2) && region.Bottom >= (below ? 0.88 : 0.28));
        // Görev bir altyazı isteğine karışmadı.
        Assert.DoesNotContain(translator.Requested, text => text.Contains("Go to the bank") && text.Trim() != Objective);
    }

    [Fact]
    public async Task ObjectiveLeavingRemovesItsArea()
    {
        var frames = ObjectiveWithDialogueTests.Frames(true, 1.5, 4);
        frames.AddRange(Enumerable.Repeat(Reading.Empty, 10));
        long clock = 0;
        var pipeline = new SubtitlePipeline(new SequenceReader(frames), new FakeTranslator(), new FakeSender(), clock: () => clock)
        { PackWait = 0, CleanWait = 0 };
        var regions = new List<CropRegion?>();
        pipeline.MissionChanged += regions.Add;
        foreach (var _ in frames)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion(0, 1, 0, 1));
            await pipeline.WaitForTranslationsAsync();
            clock += 500;
        }
        Assert.NotNull(regions.First());
        Assert.Null(regions.Last());
    }

    /// <summary>
    /// X, beta.100–104 (GTA 6): altyazı kutusu alttaki görev satırını örtüyordu. Görev satırının yeri, görev sayılmasını
    /// beklemeden TV'ye bildirilir; konuşma değişse de yeniden gönderilmez, görev kalkınca null gider (Mac/iPhone aynı).
    /// </summary>
    [Fact]
    public async Task ObjectiveBelowDialogueIsSentAsClearanceOnce()
    {
        var frames = ObjectiveWithDialogueTests.Frames(true, 0.1, 4);
        frames.AddRange(Enumerable.Repeat(Reading.Empty, 10));
        long clock = 0;
        var sender = new FakeSender();
        var pipeline = new SubtitlePipeline(new SequenceReader(frames), new FakeTranslator(), sender, clock: () => clock)
        { PackWait = 0, CleanWait = 0 };
        foreach (var _ in frames)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion(0, 1, 0, 1));
            await pipeline.WaitForTranslationsAsync();
            clock += 500;
        }
        Assert.Equal(2, sender.Objectives.Count);
        var first = Assert.IsType<TextBox>(sender.Objectives[0]);
        Assert.Equal(0.8, first.Top, 3);
        Assert.Equal(0.88, first.Bottom, 3);
        Assert.Null(sender.Objectives[1]);
    }

    [Fact]
    public void ClearanceIgnoresSmallJitterAndFollowsRealMoves()
    {
        var mission = new MissionLine();
        var area = new TextBox(0, 0, 1, 1);
        void See(double top, long time) =>
            mission.Observe([new TextLine("Get in the speedboat", new TextBox(0.45, top, 0.62, top + 0.03))], area, time);
        See(0.94, 0);
        var first = mission.Clearance;
        Assert.NotNull(first);
        See(0.945, 500);
        Assert.Equal(first, mission.Clearance);
        See(0.80, 1000);
        Assert.Equal(0.80, mission.Clearance!.Value.Top, 4);
        mission.Observe([], area, 3000);
        Assert.Null(mission.Clearance);
    }

    [Fact]
    public void SpokenLinesAreNeverAMission()
    {
        var mission = new MissionLine();
        var area = new TextBox(0, 0, 1, 1);
        for (long time = 0; time <= 4000; time += 500)
            mission.Observe([new TextLine("Lucia: Wait here.", new TextBox(0.3, 0.8, 0.7, 0.88))], area, time);
        Assert.Null(mission.Region);
    }

    [Fact]
    public void LineThatAppearsWithTheFirstSubtitleIsASeparateBlock()
    {
        // Görev ilk altyazıyla aynı anda: aradaki boşluk satırın 0,6'sından büyük ya da yazı boyu farklıysa ayrı blok;
        // konuşan adlı blok altyazıdır.
        var reading = new Reading(
        [
            new TextLine("Lucia: Just drive the car.", new TextBox(0.2, 0.60, 0.8, 0.68)),
            new TextLine("Go to the bank.", new TextBox(0.35, 0.74, 0.65, 0.80)),
        ]);
        Assert.Equal("Lucia: Just drive the car.", reading.SubtitleBlock(new TextBox(0, 0, 1, 1)).Text);
    }

    /// <summary>
    /// GitHub #1735 (Windows beta.123–125, GTA 6, günlük g1330): görev yazısı karanlıkta okumadan kaçıp ya da menüden/
    /// konuşmadan sonra yeniden belirdikçe görev kutusu unutuluyor, satır her dönüşünde altyazı olarak yeniden gösteriliyordu.
    /// Görev sayılan satır kalktıktan sonra da hatırlanır: aynı yerde geri gelince (yarım okunuşu da) altyazı olmaz, beklemeden
    /// görev kutusunda gösterilir. Başka yerde okunan aynı yazı ve cümle sonu imli satır hatırlanmaz.
    /// </summary>
    [Fact]
    public void ObjectiveComingBackIsClaimedAtOnce()
    {
        var mission = new MissionLine();
        var area = new TextBox(0, 0, 1, 1);
        var place = new TextBox(0.38, 0.95, 0.62, 0.97);
        var objective = new TextLine("Find a way into the bunker", place);
        for (long time = 0; time <= 3500; time += 500) mission.Observe([objective], area, time);
        Assert.NotNull(mission.Region);
        mission.Observe([], area, 9000);
        Assert.Null(mission.Region);
        // 1,5 dakika sonra (menüden dönüş) aynı yerde: tek başına da altyazı değil.
        var back = mission.Claim(new Reading([objective]), area);
        Assert.Single(back.Claimed);
        Assert.Empty(back.Kept.Lines);
        Assert.True(mission.Observe(back.Claimed, area, 99_000));
        Assert.NotNull(mission.Region);
        // Karanlıkta yarım okunuş da görevin kendisi.
        Assert.Single(mission.Claim(new Reading([new TextLine("Fitld a way into the", place)]), area).Claimed);
        // Aynı yazı ekranın ortasında (konuşma) alınmaz; başka görev de alınmaz.
        Assert.Empty(mission.Claim(new Reading([new TextLine("Find a way into the bunker", new TextBox(0.3, 0.5, 0.7, 0.53))]), area).Claimed);
        Assert.Empty(mission.Claim(new Reading([new TextLine("Tail the bodybuilders", place)]), area).Claimed);
    }

    [Fact]
    public void SentenceSettledAsMissionIsNotRemembered()
    {
        var mission = new MissionLine();
        var area = new TextBox(0, 0, 1, 1);
        var line = new TextLine("Okay, you know.", new TextBox(0.38, 0.9, 0.62, 0.93));
        for (long time = 0; time <= 3500; time += 500) mission.Observe([line], area, time);
        mission.Observe([], area, 9000);
        Assert.Empty(mission.Claim(new Reading([line]), area).Claimed);
    }

    /// <summary>
    /// #1735 hattın tamamında: görev konuşmanın altında görev sayıldı, kalktı, sonra tek başına iki kez geri geldi (menü
    /// dönüşü, yarım okunuşla). Görevin Türkçesi TV'ye altyazı olarak yalnız ilk belirişinde gider.
    /// </summary>
    [Fact]
    public async Task ObjectiveComingBackAloneIsNotSentAsSubtitleAgain()
    {
        const string objective = "Find a way into the bunker";
        static TextLine Row(string text, double top, double width = 0.6) =>
            new(text, new TextBox(0.5 - width / 2, top, 0.5 + width / 2, top + 0.04), 0.95);
        var alone = new Reading([Row(objective, 0.9, 0.3)]);
        var frames = new List<Reading>();
        frames.AddRange(Enumerable.Repeat(alone, 6));
        foreach (var said in new[] { "Hey. I got a visual on your approach.", "Uh, yeah. I'm back to test your defenses again." })
            frames.AddRange(Enumerable.Repeat(new Reading([Row(said, 0.82), Row(objective, 0.9, 0.3)]), 6));
        frames.AddRange(Enumerable.Repeat(Reading.Empty, 16));
        frames.AddRange(Enumerable.Repeat(alone, 6));
        frames.AddRange(Enumerable.Repeat(Reading.Empty, 16));
        frames.AddRange(Enumerable.Repeat(new Reading([Row("Fitld a way into the", 0.9, 0.25)]), 3));
        frames.AddRange(Enumerable.Repeat(alone, 6));
        frames.AddRange(Enumerable.Repeat(Reading.Empty, 16));
        long clock = 0;
        var sender = new FakeSender();
        var pipeline = new SubtitlePipeline(new SequenceReader(frames), new FakeTranslator(), sender, clock: () => clock)
        { PackWait = 0, CleanWait = 0 };
        var regions = new List<CropRegion?>();
        pipeline.MissionChanged += regions.Add;
        foreach (var _ in frames)
        {
            await pipeline.ProcessAsync(Frame.Blank(64, 64), new CropRegion(0, 1, 0, 1));
            await pipeline.WaitForTranslationsAsync();
            clock += 500;
        }
        var shown = sender.Sent.Where(text => text.Contains("way into")).ToList();
        Assert.True(shown.Count == 1, $"görev altyazı olarak {shown.Count} kez gösterildi: {string.Join(" | ", sender.Sent)}");
        // Görev her dönüşünde kendi kutusunda gösterildi.
        Assert.Equal(3, regions.Count(region => region is not null));
    }
}
