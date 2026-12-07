// SPDX-License-Identifier: AGPL-3.0-only

using System.Net.Sockets;

namespace CouchSubs.Core.LgTv;

/// <summary>Kayıtlı TV'nin yeri (<see cref="TvReach.LocateAsync"/>).</summary>
public enum TvLocation
{
    /// <summary>Kayıtlı adreste bir şey yanıt veriyor (kapı açık ya da bağlantıyı reddediyor).</summary>
    Here,
    /// <summary>Kayıtlı adres sessiz; aynı TV ağda yeni adreste bulundu.</summary>
    Moved,
    /// <summary>Kayıtlı adres sessiz ve TV ağda bulunamadı.</summary>
    Silent,
}

/// <summary>
/// Kayıtlı TV adresi yanıt veriyor mu, vermiyorsa TV ağda yeni bir adreste mi (Mac/iPhone <c>TVReach</c>, Android
/// <c>TvReach</c> ile aynı kural). beta.89 (Mac): modem LG TV'ye yeni adres vermişti (192.168.1.238 → .156); uygulama eski
/// adrese gidip "geliştirici modu kapalı" ve "Key Server kapalı" diyordu. Hiçbir kapı yanıt vermiyorsa (zaman aşımı, adreste
/// cihaz yok; "reddedildi" yanıt sayılır) TV ağda yeniden aranır, aynı TV bulunursa adres güncellenir.
/// </summary>
public static class TvReach
{
    public const string NotRespondingLine = "TV bu adreste yanıt vermiyor (açık ve aynı ağda mı?)";

    public static string MovedLine(string oldHost, string newHost) => $"TV'nin adresi değişmiş: {oldHost} → {newHost}";

    // TV adımındaki arama ve eşleşme tvinstall.log'a yazılır (#1725: LG webOS 3.5'te "TV'yi yeniden ekliyorum, TV tepki
    // vermiyor"; eşleşme hiç günlüğe yazılmadığı için TV'nin bulunup bulunmadığı, izin sorusunun gidip gitmediği görünmüyordu).
    // Mac/iPhone TVReach ile aynı satırlar.

    /// <summary>TV adımındaki arama sonucu: "TV araması: 2 TV (LG 192.168.0.4, Samsung 192.168.0.7)".</summary>
    public static string SearchLine(IReadOnlyList<LgTv> found) => found.Count == 0
        ? "TV araması: ağda TV bulunamadı (TV açık ve aynı ağda mı?)"
        : $"TV araması: {found.Count} TV ({string.Join(", ", found.Select(tv => $"{BrandLabel(tv.Brand)} {tv.Host}"))})";

    public static string PairStartLine(LgTv tv) => tv.Brand switch
    {
        TvBrand.Lg => $"--- TV eşleştirme: LG {tv.Host} (TV ekranında izin sorusu bekleniyor, en çok 60 sn)",
        TvBrand.Samsung => $"--- TV eşleştirme: Samsung {tv.Host} (TV ekranında izin kutusu bekleniyor, en çok 60 sn)",
        _ => $"--- TV eşleştirme: Android TV {tv.Host}",
    };

    public static string PairDoneLine(LgTv tv, bool launched) =>
        $"TV eşleşti: {BrandLabel(tv.Brand)} {tv.Host}; " + (launched ? "TV uygulaması açıldı" : "TV uygulaması açılamadı (TV'de kurulu değil)");

    /// <summary>Eşleşme olmadı. LG'de SSAP nedeni (cannot connect, timeout, closed) anlaşılır yazılır; TV'nin hata metni aynen.</summary>
    public static string PairFailedLine(LgTv tv, string reason, string? detail = null) =>
        $"TV eşleşmedi: {BrandLabel(tv.Brand)} {tv.Host}: {PairFailureReason(tv.Brand, reason)}" + (detail is null ? "" : $" [{detail}]");

    public static string PairFailureReason(TvBrand brand, string reason) => (brand, reason) switch
    {
        (TvBrand.Lg, "cannot connect") =>
            "TV'nin kumanda kapıları (3001/3000) bağlantı kabul etmedi; TV'de LG Connect Apps (Ayarlar › Ağ) kapalı ya da adres yanlış",
        (TvBrand.Lg, "timeout") => "TV'deki izin sorusu 60 sn içinde onaylanmadı (soru TV ekranında çıkar)",
        (TvBrand.Lg, "closed") => "TV bağlantıyı kapattı (izin reddedilmiş olabilir)",
        _ => reason,
    };

    private static string BrandLabel(TvBrand brand) => brand switch
    {
        TvBrand.Lg => "LG",
        TvBrand.Samsung => "Samsung",
        _ => "Android TV",
    };

    /// <summary>TV'nin açıkken her zaman dinlediği (ya da reddettiği) kapılar.</summary>
    public static IReadOnlyList<int> Ports(TvBrand brand) => brand switch
    {
        TvBrand.Lg => new[] { 3000, 3001, 9922, 9991, 1990 },
        TvBrand.Samsung => new[] { 8001, 8002, 26101, 9197 },
        _ => new[] { 5555, 6466, 6467, 8008, 8009 },
    };

    /// <summary>Kayıtlı adres yanıt vermiyorsa TV'yi ağda arar. Adresi olmayan kayıtta bir şey yapılmaz (Here).</summary>
    public static async Task<(TvLocation Location, LgTv? Moved)> LocateAsync(
        LgTv saved, Func<string, Task<bool>> responds, Func<Task<IReadOnlyList<LgTv>>> search)
    {
        if (string.IsNullOrEmpty(saved.Host) || await responds(saved.Host)) return (TvLocation.Here, null);
        var moved = Relocated(saved, await search());
        return moved is null ? (TvLocation.Silent, null) : (TvLocation.Moved, moved);
    }

    /// <summary>Bulunanlar içinde kayıtlı TV'nin yeni adresi; emin olunamazsa null (başka odadaki TV'ye geçilmez).</summary>
    public static LgTv? Relocated(LgTv saved, IReadOnlyList<LgTv> found) => TvLocator.Moved(saved, found);

    /// <summary>Kapılardan biri bağlantıyı kabul eder ya da reddederse TV yanıt veriyor sayılır.</summary>
    public static async Task<bool> RespondsAsync(string host, TvBrand brand, TimeSpan? timeout = null)
    {
        if (string.IsNullOrEmpty(host)) return false;
        // Windows reddedilen bağlantıyı (RST) ~2 sn yeniden dener; reddi "sessiz" saymamak için süre 3 sn.
        var limit = timeout ?? TimeSpan.FromSeconds(3);
        var tasks = Ports(brand).Select(port => AnswersAsync(host, port, limit)).ToList();
        while (tasks.Count > 0)
        {
            var done = await Task.WhenAny(tasks);
            if (await done) return true;
            tasks.Remove(done);
        }
        return false;
    }

    /// <summary>Kapı bağlantıyı kabul etti ya da reddetti mi (ikisi de adreste bir cihaz olduğunu gösterir).</summary>
    public static async Task<bool> AnswersAsync(string host, int port, TimeSpan timeout)
    {
        using var cancel = new CancellationTokenSource(timeout);
        using var client = new TcpClient();
        try
        {
            await client.ConnectAsync(host, port, cancel.Token);
            return true;
        }
        catch (SocketException error)
        {
            return IsRefusal(error.SocketErrorCode);
        }
        catch (Exception)
        {
            return false;
        }
    }

    /// <summary>"Bağlantı reddedildi" ya da sıfırlandı: adreste cihaz var. Zaman aşımı, yol yok: sessiz.</summary>
    public static bool IsRefusal(SocketError code) => code is SocketError.ConnectionRefused or SocketError.ConnectionReset;
}
