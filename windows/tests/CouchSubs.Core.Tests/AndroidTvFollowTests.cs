// SPDX-License-Identifier: AGPL-3.0-only

using CouchSubs.Core.LgTv;
using Xunit;
using Tv = CouchSubs.Core.LgTv.LgTv;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Android TV'nin yeni adresini bağlanan TV uygulamasından öğrenme (#1757; Mac/iPhone <c>AndroidTVFollowTests</c>, Android
/// <c>AndroidTvFollowTest</c> ile aynı vakalar).
/// </summary>
public class AndroidTvFollowTests
{
    private static readonly Tv Saved = new("Salon TV", "192.168.1.100", TvBrand.AndroidTv);
    private const string UuidA = "11111111-2222-3333-4444-555555555555";
    private const string UuidB = "99999999-2222-3333-4444-555555555555";

    private static Task<(Tv Tv, TvMatch How)?> Find(Tv saved, string[] openAdb, Dictionary<string, Tv>? cast = null,
        IReadOnlyList<Tv>? network = null, string reporter = "192.168.1.101") =>
        AndroidTvFollow.FindAsync(saved, reporter,
            host => Task.FromResult(openAdb.Contains(host)),
            host => Task.FromResult(cast is not null && cast.TryGetValue(host, out var tv) ? tv : null),
            () => network is null ? throw new InvalidOperationException("ağ aranmamalıydı") : Task.FromResult(network));

    /// <summary>CS-SZ4Q7R: eski adreste (PS5 aldı) ADB reddediliyor, TV uygulaması .101'den bağlandı, ağdaki tek Android TV orada.</summary>
    [Fact]
    public async Task MovesToReporterWhenSavedAdbIsClosedAndItIsTheOnlyAndroidTv()
    {
        var result = await Find(Saved, ["192.168.1.101"], network: [new Tv("Android TV", "192.168.1.101", TvBrand.AndroidTv)]);
        Assert.Equal(new Tv("Salon TV", "192.168.1.101", TvBrand.AndroidTv), result?.Tv);
        Assert.Equal(TvMatch.OnlyOne, result?.How);
    }

    /// <summary>Eski adresi alan cihaz (PS5) DIAL'a yanıt verip Android TV görünse de engel değil.</summary>
    [Fact]
    public async Task DeviceThatTookTheOldAddressDoesNotBlock()
    {
        var result = await Find(Saved, ["192.168.1.101"], network:
            [new Tv("Android TV", "192.168.1.100", TvBrand.AndroidTv), new Tv("Android TV", "192.168.1.101", TvBrand.AndroidTv)]);
        Assert.Equal("192.168.1.101", result?.Tv.Host);
    }

    [Fact]
    public async Task StaysWhenSavedAdbStillAnswers() =>
        Assert.Null(await Find(Saved, ["192.168.1.100", "192.168.1.101"]));

    [Fact]
    public async Task StaysWhenAnotherAndroidTvIsOnTheNetwork() =>
        Assert.Null(await Find(Saved, ["192.168.1.101"], network:
            [new Tv("Android TV", "192.168.1.101", TvBrand.AndroidTv), new Tv("Yatak Odası", "192.168.1.120", TvBrand.AndroidTv)]));

    [Fact]
    public async Task MovesByUuidWithoutSearching()
    {
        var result = await Find(Saved with { Uuid = UuidA }, [],
            new() { ["192.168.1.101"] = new Tv("Google TV", "192.168.1.101", TvBrand.AndroidTv, UuidA) });
        Assert.Equal(new Tv("Salon TV", "192.168.1.101", TvBrand.AndroidTv, UuidA), result?.Tv);
        Assert.Equal(TvMatch.Uuid, result?.How);
    }

    [Fact]
    public async Task DifferentUuidIsAnotherTv() =>
        Assert.Null(await Find(Saved with { Uuid = UuidA }, [],
            new() { ["192.168.1.101"] = new Tv("Google TV", "192.168.1.101", TvBrand.AndroidTv, UuidB) }));

    [Fact]
    public async Task ReporterThatIsNotAnAndroidTvIsIgnored() =>
        Assert.Null(await Find(Saved, []));

    [Fact]
    public void WorthCheckingOnlyForAnotherAddressOfASavedAndroidTv()
    {
        Assert.True(AndroidTvFollow.WorthChecking(Saved, "192.168.1.101", new HashSet<string> { "192.168.1.101" }));
        Assert.False(AndroidTvFollow.WorthChecking(Saved, "192.168.1.100", new HashSet<string>()));
        Assert.False(AndroidTvFollow.WorthChecking(Saved, "", new HashSet<string>()));
        Assert.False(AndroidTvFollow.WorthChecking(new Tv("LG", "192.168.1.100"), "192.168.1.101", new HashSet<string>()));
        Assert.False(AndroidTvFollow.WorthChecking(null, "192.168.1.101", new HashSet<string>()));
        // İki kayıtsız adresten TV uygulaması bağlandı: hangisi olduğu bilinemez.
        Assert.False(AndroidTvFollow.WorthChecking(Saved, "192.168.1.101", new HashSet<string> { "192.168.1.101", "192.168.1.120" }));
    }

    [Fact]
    public void TrackerForgetsOldReportersAndLimitsChecks()
    {
        var tracker = new AndroidTvFollow.Tracker();
        var start = new DateTime(2026, 12, 9, 3, 0, 0, DateTimeKind.Utc);
        Assert.Equal(["192.168.1.120"], tracker.Note("192.168.1.120", start));
        Assert.Equal(["192.168.1.101"], tracker.Note("192.168.1.101", start + AndroidTvFollow.RecentWindow + TimeSpan.FromSeconds(1)));
        Assert.True(tracker.Due("192.168.1.101", start));
        Assert.False(tracker.Due("192.168.1.101", start + TimeSpan.FromSeconds(30)));
        Assert.True(tracker.Due("192.168.1.101", start + AndroidTvFollow.CheckInterval));
    }

    [Fact]
    public void MovedLine() =>
        Assert.Equal("Android TV yeni adreste: 192.168.1.100 → 192.168.1.101 (ağdaki tek TV)",
            AndroidTvFollow.MovedLine("192.168.1.100", "192.168.1.101", TvMatch.OnlyOne));
}
