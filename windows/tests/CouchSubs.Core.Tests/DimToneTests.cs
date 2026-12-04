// SPDX-License-Identifier: AGPL-3.0-only

using System.Runtime.CompilerServices;
using CouchSubs.Core;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Soluk görüntü (#1385, CS-XV9U5D; <see cref="DimTone"/>): Xbox yayınının parlaklığı dar aralığa sıkışınca ekran yazısı
/// bulucu hiçbir alan bulmuyordu. Gerçek kareler aynı aralığa sıkıştırılır: bulucu önce yine 0 alan bulur, birkaç saniye
/// sonra görüntüyü açıp alanları bulur. Normal kareler hiç açılmaz. Mac/iPhone (DimToneTests.swift) ve Android
/// (DimToneTest.kt) aynı durumlar.
/// </summary>
public class DimToneTests
{
    private static readonly IReadOnlyList<CropRegion> None = [];

    private static string Directory([CallerFilePath] string source = "") =>
        Path.GetFullPath(Path.Combine(Path.GetDirectoryName(source)!, "..", "..", "..", "testdata", "frames"));

    /// <summary>CS-XV9U5D'deki gibi sıkışık aralık (sınırlı aralıkta siyah 40, beyaz 136; tam aralıkta 28…140).</summary>
    private static Frame Squeezed(Frame frame)
    {
        var pixels = (byte[])frame.Pixels.Clone();
        for (var y = 0; y < frame.Height; y++)
            for (var x = 0; x < frame.Width; x++)
            {
                var p = y * frame.Stride + x * 4;
                for (var c = 0; c < 3; c++) pixels[p + c] = (byte)(28 + pixels[p + c] * 112 / 255);
            }
        return new Frame(pixels, frame.Width, frame.Height, frame.Stride);
    }

    [Theory]
    [InlineData("gta6-menu-harita.jpg")]
    [InlineData("gta6-menu-gorevler.jpg")]
    [InlineData("gta6-harita-kart.jpg")]
    [InlineData("gta6-20-gorev.jpg")]
    public void SqueezedGta6MenusFindTheirAreasOnceTheStreamIsKnownDim(string name)
    {
        var frame = Squeezed(Jpeg.Load(Path.Combine(Directory(), name)));
        var detector = new ScreenTextDetector();
        var notes = new List<string>();
        detector.OnLog = notes.Add;
        // Soluk sayılmadan önce (Android beta.119'daki gibi) hiçbir karo aday olmaz.
        for (var i = 0; i < DimTone.Run - 1; i++) detector.Sample(frame, i * 100L, None);
        Assert.False(detector.Dim);
        Assert.Empty(detector.Areas);
        for (var i = DimTone.Run - 1; i < DimTone.Run + 15; i++) detector.Sample(frame, i * 100L, None);
        Assert.True(detector.Dim);
        Assert.NotEmpty(detector.Areas);
        Assert.Contains(notes, line => line.StartsWith("ekran yazısı: görüntü soluk", StringComparison.Ordinal));
    }

    [Fact]
    public void NormalFramesAreNeverOpenedUp()
    {
        var files = System.IO.Directory.GetFiles(Directory(), "*.jpg").Order(StringComparer.Ordinal).ToList();
        Assert.True(files.Count > 50);
        foreach (var file in files)
        {
            var frame = Jpeg.Load(file);
            var detector = new ScreenTextDetector();
            for (var i = 0; i <= DimTone.Run + 5; i++) detector.Sample(frame, i * 100L, None);
            Assert.False(detector.Dim, Path.GetFileName(file));
        }
    }

    private static int[] Histogram(params (int Value, int Count)[] pairs)
    {
        var histogram = new int[256];
        foreach (var (value, count) in pairs) histogram[value] += count;
        return histogram;
    }

    [Fact]
    public void BrightOrBlackSampleEndsTheDimStateAtOnce()
    {
        var tone = DimTone.Limited();
        var dim = Histogram((42, 300), (60, 600), (130, 100));
        string? line = null;
        for (var i = 0; i < DimTone.Run; i++) line = tone.Observe(dim, 1000) ?? line;
        var table = Assert.IsType<int[]>(tone.Table);
        Assert.StartsWith("ekran yazısı: görüntü soluk", line);
        Assert.Equal(16, table[42]);
        Assert.Equal(235, table[130]);
        Assert.Contains("artık soluk değil", tone.Observe(Histogram((42, 300), (60, 600), (230, 100)), 1000));
        Assert.Null(tone.Table);
        for (var i = 0; i < DimTone.Run - 1; i++) tone.Observe(dim, 1000);
        Assert.Null(tone.Table);
        tone.Observe(Histogram((16, 300), (60, 600), (130, 100)), 1000);
        for (var i = 0; i < DimTone.Run - 1; i++) tone.Observe(dim, 1000);
        Assert.Null(tone.Table);
        tone.Observe(dim, 1000);
        Assert.NotNull(tone.Table);
    }

    // CS-YX3SRZ (#1385, beta.122): siyahı 22–27, beyazı ≤155 olan yayında karanlık sahne en koyuyu 27'ye indirince kural
    // 97 kez bırakılıyordu (beyaz hiç görülmemişken). Soluk durumda yalnız gerçek siyah ya da beyaz bırakır.
    [Fact]
    public void DarkSceneOfADimStreamKeepsItOpenUntilRealBlackOrWhite()
    {
        var tone = DimTone.Limited();
        var dim = Histogram((30, 300), (60, 600), (142, 100));
        for (var i = 0; i < DimTone.Run; i++) tone.Observe(dim, 1000);
        Assert.NotNull(tone.Table);
        Assert.Null(tone.Observe(Histogram((27, 500), (50, 400), (120, 100)), 1000));
        Assert.NotNull(tone.Table);
        Assert.Null(tone.Observe(Histogram((22, 900), (23, 100)), 1000));
        Assert.NotNull(tone.Table);
        Assert.Contains("artık soluk değil", tone.Observe(Histogram((17, 300), (60, 600), (142, 100)), 1000));
        Assert.Null(tone.Table);
        for (var i = 0; i < DimTone.Run + 5; i++) tone.Observe(Histogram((27, 300), (60, 600), (142, 100)), 1000);
        Assert.Null(tone.Table);
        for (var i = 0; i < DimTone.Run; i++) tone.Observe(dim, 1000);
        Assert.Contains("artık soluk değil", tone.Observe(Histogram((27, 300), (60, 600), (200, 100)), 1000));
        // Tam aralıkta (Windows RGB) gerçek siyah eşiği 5.
        var full = DimTone.Full();
        for (var i = 0; i < DimTone.Run; i++) full.Observe(Histogram((16, 300), (60, 600), (140, 100)), 1000);
        Assert.NotNull(full.Table);
        Assert.Null(full.Observe(Histogram((8, 300), (60, 600), (140, 100)), 1000));
        Assert.NotNull(full.Observe(Histogram((2, 300), (60, 600), (140, 100)), 1000));
        Assert.Null(full.Table);
    }

    [Fact]
    public void DarkSceneIsNotStretchedBeyondTheMinimumWhite()
    {
        var tone = DimTone.Limited();
        for (var i = 0; i < DimTone.Run; i++) tone.Observe(Histogram((40, 500), (60, 400), (80, 100)), 1000);
        var table = Assert.IsType<int[]>(tone.Table);
        Assert.Equal(16, table[40]);
        Assert.Equal(235, table[120]);
        Assert.True(table[80] < 160);
    }
}
