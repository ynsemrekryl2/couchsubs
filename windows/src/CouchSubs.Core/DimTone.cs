// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// Soluk görüntü (#1385, CS-XV9U5D): bazı Xbox yayınlarında görüntünün bütün parlaklığı dar bir aralığa sıkışık geliyor
/// (Android günlüğünde üç oturumda en koyu %2'si 37–48, en açık %98'i 89–134; sınırlı aralıkta beyaz 235 olmalı). Oyunun
/// beyaz yazısı ekran yazısı bulucunun açık nokta eşiğine (160) hiç ulaşmıyor, otomatik ekran yazısı duraklatma
/// menüsünde ve haritada bile hiç alan bulmuyordu; yalnız GTA 6'nın hazır alanları çiziliyordu. Konsolun HDR görüntüsünün
/// yayın için SDR'ye çevrilmesi buna yol açabiliyor (TV'de HDMI'dan gelen görüntü normal).
/// <para>
/// Kural: ardışık <see cref="Run"/> örnekte karenin en açık binde beşi üst eşiğin altında ve en koyu yüzde biri alt eşiğin
/// üstündeyse (siyah da beyaz da yok) görüntü soluk sayılır; bulucunun gördüğü parlaklık o örneklerde görülen en koyu →
/// siyah, en açık → beyaz olacak şekilde açılır. Bir örnekte gerçek siyah ya da beyaz görülünce hemen bırakılır. Normal
/// yayında siyah gölgeler ve beyaz arayüz yazısı birkaç saniye içinde görüldüğü için kural devreye girmez. Mac/iPhone
/// (DimTone.swift) ve Android (DimTone.kt) aynı kural; eşikler parlaklık ölçeğine göre (Android sınırlı aralık 16–235,
/// burada tam aralık 0–255).
/// </para>
/// </summary>
public sealed class DimTone(int black, int white, int high, int low, int minWhite, int deep = 20)
{
    /// <summary>Soluk sayılmak için art arda bu kadar örnek (bulucu en çok 10 Hz örnekler: en az 3 sn).</summary>
    public const int Run = 30;
    /// <summary>Açılan aralığın en dar hâli (gürültünün aşırı büyütülmemesi için).</summary>
    public const int MinSpan = 40;

    /// <summary>Tam aralıklı parlaklık (RGB'den; Windows ve Mac/iPhone).</summary>
    public static DimTone Full() => new(0, 255, 191, 14, 121, 5);
    /// <summary>Sınırlı aralıklı parlaklık (Android'in ölçeği; testler için).</summary>
    public static DimTone Limited() => new(16, 235, 180, 28, 120, 20);

    private int count;
    private int lo = 255;
    private int hi;

    /// <summary>Açılan parlaklık tablosu (0–255 → 0–255); görüntü soluk değilse null.</summary>
    public int[]? Table { get; private set; }

    /// <summary>
    /// Bir örneğin parlaklık histogramı (256 kutu, <paramref name="total"/> nokta). Görüntü soluk olmaya başladıysa ya da
    /// olmaktan çıktıysa günlük satırı döner.
    /// </summary>
    public string? Observe(int[] histogram, int total)
    {
        if (total <= 0) return null;
        var darkest = Percentile(histogram, total, 0.01);
        var brightest = Percentile(histogram, total, 0.995);
        var was = Table is not null;
        // Soluk durumda karanlık sahnenin en koyusu low'un biraz altına inince bırakılmaz (#1385, CS-YX3SRZ: 97 bırakmanın
        // hepsi en koyu 22–27, beyaz hiç görülmemişken); yalnız gerçek beyaz ya da gerçek siyah (deep) bırakır.
        if (brightest >= high || darkest < (was ? deep : low))
        {
            Reset();
            return was ? $"ekran yazısı: görüntü artık soluk değil (en koyu %1 {darkest}, en açık binde 5 {brightest}), parlaklık açılmıyor" : null;
        }
        count++;
        lo = Math.Min(lo, darkest);
        hi = Math.Max(hi, brightest);
        if (count < Run) return null;
        var top = Math.Max(hi, minWhite);
        var bottom = Math.Min(lo, top - MinSpan);
        var table = new int[256];
        for (var v = 0; v < 256; v++) table[v] = Math.Clamp(black + (v - bottom) * (white - black) / (top - bottom), 0, 255);
        Table = table;
        return was ? null : $"ekran yazısı: görüntü soluk (en koyu %1 {lo}, en açık binde 5 {hi}; Xbox'ta konsolun HDR görüntüsü olabilir), ekran yazısı aranırken parlaklık açılıyor";
    }

    public void Reset()
    {
        count = 0;
        lo = 255;
        hi = 0;
        Table = null;
    }

    private static int Percentile(int[] histogram, int total, double share)
    {
        var target = share * total;
        long sum = 0;
        for (var v = 0; v < 256; v++)
        {
            sum += histogram[v];
            if (sum >= target) return v;
        }
        return 255;
    }
}
