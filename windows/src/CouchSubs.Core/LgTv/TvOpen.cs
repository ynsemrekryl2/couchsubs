// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core.LgTv;

/// <summary>
/// Çeviri başlayınca TV uygulamasını kendiliğinden açma neden olmadı (bekçinin son denemesi). Ana ekranda TV uygulaması
/// bağlı değilken tek satırla söylenir. Mac/iPhone (TVOpenProblem) ve Android telefondaki (TvOpenProblem) ile aynı.
/// Eskiden açma sessizce başarısız oluyordu: kullanıcı TV'de CouchSubs'ı kendisinin açması gerektiğini bilmiyordu.
/// </summary>
public enum TvOpenProblem
{
    /// <summary>LG/Samsung: TV yanıt vermedi (kapalı, başka ağda ya da açmayı reddetti).</summary>
    Unreachable,
    /// <summary>LG/Samsung: bu cihazın TV'den aldığı izin (anahtar) yok; TV'ye yeniden bağlanılmalı.</summary>
    NotPaired,
    /// <summary>Android TV: ADB portuna ulaşılamadı (TV kapalı ya da ağ üzerinden hata ayıklama kapalı).</summary>
    DebugOff,
    /// <summary>Android TV: TV bu cihazın hata ayıklama iznini onaylamamış (ADB eşleşmesi yok).</summary>
    DebugNotApproved,
    /// <summary>Samsung: açma komutu gitti ama TV uygulaması <see cref="TvKeeper.SamsungOpenCheck"/> içinde bağlanmadı (TV komutu yok saydı).</summary>
    NotOpened,
    /// <summary>
    /// Samsung: TV, CouchSubs'ın kurulu olduğunu doğrulamadı (listede yok ya da liste 3 sn'de gelmedi); açma komutu
    /// gönderilmedi. Kurulu olmayan uygulamaya DEEP_LINK Smart Hub'ı mağazaya yollar, TV "Samsung sunucusuna bağlanılamıyor
    /// (AS400)" der (Samsung 7 Series 2018, 21 Kas).
    /// </summary>
    NotInstalled,
}

/// <summary>TV uygulaması bağlı değilken ana ekranda görünen yönlendirme metinleri (Localizable.xcstrings anahtarları).</summary>
public static class TvOpenText
{
    /// <summary>
    /// Bekçinin bildirdiği sorun, ekranda gösterilecek olana çevrilir: LG/Samsung'da kayıtlı anahtar yokken yanıt vermeyen
    /// TV "izin yok" sayılır (TV'nin izin sorusu yanıtlanmamış).
    /// </summary>
    public static TvOpenProblem? Shown(TvOpenProblem? reported, TvBrand brand, bool hasKey) =>
        reported == TvOpenProblem.Unreachable && brand != TvBrand.AndroidTv && !hasKey ? TvOpenProblem.NotPaired : reported;

    /// <summary>TV markasına göre tek cümle: CouchSubs TV'de nerede bulunur.</summary>
    public static string OpenOnTv(TvBrand brand) => brand == TvBrand.AndroidTv
        ? "If CouchSubs didn't open on the TV by itself, open it on the TV: on Android TV it's under Apps."
        : "If CouchSubs didn't open on the TV by itself, open it on the TV: it's in the TV's app list.";

    /// <summary>Otomatik açmanın neden olmadığı (bilinmiyorsa null).</summary>
    public static string? Reason(TvOpenProblem? problem) => problem switch
    {
        TvOpenProblem.Unreachable => "Couldn't open it automatically: the TV didn't answer. Is the TV on and on the same Wi-Fi as this device?",
        TvOpenProblem.NotPaired => "Couldn't open it automatically: this device has no permission from the TV yet. Connect the TV again and allow it on the TV.",
        TvOpenProblem.DebugOff => "Couldn't open it automatically: the TV can't be reached for debugging. Is the TV on, with network debugging on in Developer options?",
        TvOpenProblem.DebugNotApproved => "Couldn't open it automatically: the TV hasn't allowed debugging from this device. Reinstall the TV app and allow it on the TV.",
        TvOpenProblem.NotOpened => "Couldn't open it automatically: the TV got the open command but didn't open CouchSubs. Open it on the TV with the remote.",
        TvOpenProblem.NotInstalled => NotInstalledReason,
        _ => null,
    };

    public const string NotInstalledReason = "Couldn't open it automatically: the TV didn't confirm that the CouchSubs TV app is installed, so no open command was sent. Install the TV app, then try again. If the TV shows “Unable to connect to Samsung server” (AS400), the TV can't reach Samsung's servers: check its internet connection and unplug it for 30 seconds.";

    /// <summary>Samsung kurulumu başarısız olunca: TV'nin kendi "Samsung sunucusuna bağlanılamıyor (AS400)" uyarısı ne demek.</summary>
    public const string SamsungServerHint = "If the TV shows “Unable to connect to Samsung server” (AS400): this warning comes from the TV itself; the TV can't reach Samsung's servers. Check the TV's internet connection, unplug the TV and plug it back in after 30 seconds. To install CouchSubs, enter this device's address as Host PC IP.";

    public const string TryButton = "Try opening automatically";

    /// <summary>Kurulum sihirbazının son adımı (TV seçildiyse).</summary>
    public const string WizardNote = "Every time you start translating, CouchSubs tries to open the TV app by itself. If it doesn't open, open CouchSubs on the TV.";

    /// <summary>
    /// Samsung: TV uygulaması kendiliğinden açılmadı ve TV'deki Host PC IP bu cihazın şimdiki adresi değil (bkz.
    /// <see cref="SamsungHostPcDrift"/>). %1$@ bu cihazın adresi, %2$@ TV'deki Host PC IP.
    /// </summary>
    public const string HostPcChangedReason = "Couldn't open it automatically: this device's address is now %1$@, but the TV's Host PC IP is still %2$@, so the TV refuses it. Set Host PC IP on the TV to %1$@ and restart the TV, or give this device a fixed IP in the modem so the address doesn't change. Until then, open CouchSubs on the TV with the remote.";

    /// <summary>Host PC IP her seferinde değiştirilmek zorunda kalınmasın diye (Samsung kurulum hatalarında): modemde sabit IP.</summary>
    public const string FixedAddressHint = "If this device's address keeps changing, give it a fixed IP in the modem (DHCP reservation); on a phone, also turn off the private (random) Wi-Fi address for this network. Then Host PC IP doesn't need changing again.";

    /// <summary>
    /// Altyazı sunucusu 8787'yi alamadı (başka bir uygulama tutuyor, #1709); TV uygulaması adres verilmeden ararken bu
    /// cihazı bulamayabilir. Ana ekranda TV bağlı değilken gösterilir (Mac/iPhone ve Android ile aynı).
    /// </summary>
    public const string ServerPortBusyReason = "Port 8787 is being used by another app (the TV may not find you); close that app and reopen CouchSubs.";

    /// <summary>
    /// LG: TV uygulaması kendiliğinden açılmadı, TV yanıt veriyor ama geliştirici modu kapalı (bkz. <see cref="LgDevModeExpiry"/>).
    /// </summary>
    public const string LgDevModeExpiredReason = "Couldn't open it automatically: the TV answers, but its Developer Mode is off. LG Developer Mode may have expired; when it expires, the TV removes the CouchSubs TV app. On the TV, open the Developer Mode app and sign in (turn Dev Mode Status on if it's off), press Extend to extend the session, then reinstall the TV app.";
}

/// <summary>
/// LG'de TV uygulaması kendiliğinden açılmadığında TV yanıt verdiği hâlde geliştirici modu kapıları (9922/9991) kapalı mı.
/// </summary>
/// <remarks>
/// LG Developer Mode oturumu uzatılmazsa (yaklaşık 50 saat) kapanır ve geliştirici moduyla kurulan uygulamalar TV'den silinir.
/// #1725 (LG OLED55B7V-Z, Windows beta.123): TV ağda yanıt veriyordu ama 9922 kapalıydı; ana ekran yalnız genel "TV yanıt
/// vermedi"yi söylüyor, kullanıcı sorunu yeni sürümde sanıyordu. Artık ana ekran nedeni ve yapılacağı söyler, günlüğe satır
/// düşer. Mac/iPhone ve Android'deki LGDevModeExpiry/LgDevModeExpiry ile aynı.
/// </remarks>
public static class LgDevModeExpiry
{
    /// <summary>TV adreste yanıt veriyor (kapı açık ya da reddediyor) ve geliştirici modu kapıları kapalıysa evet.</summary>
    public static bool Detect(bool tvResponds, bool devModeOn) => tvResponds && !devModeOn;

    /// <summary>subtitles.log satırı.</summary>
    public static string LogLine(string host) =>
        $"LG: TV uygulaması kendiliğinden açılmadı; TV {host} adresinde yanıt veriyor ama geliştirici modu kapalı (9922/9991 kapalı): Developer Mode süresi dolmuş, TV uygulaması TV'den silinmiş olabilir";
}

/// <summary>
/// Samsung'da TV uygulaması kendiliğinden açılmadığında TV'deki Host PC IP ile bu cihazın TV'ye giden adresi farklı mı.
/// </summary>
/// <remarks>
/// Tizen 9.0'da uygulamayı açmanın çalışan yolu geliştirici bağlantısı (sdb <c>was_execute</c>): 8002'deki açma komutunu TV
/// sessizce yok sayıyor (#412). sdb'yi TV yalnız geliştirici modundaki Host PC IP'den kabul ediyor (#343). Bilgisayarın ya da
/// telefonun adresi modemde değişince her açılışta sdb reddediliyor, ana ekranda yalnız "TV açma komutunu aldı ama açmadı"
/// görünüyordu; kullanıcılar her seferinde TV'de Host PC IP'yi elle değiştiriyordu (X, Samsung QN70F ve beta.122; 3 kişi).
/// Artık ana ekran nedeni iki adresle söyler ve kalıcı çözümü (modemde sabit IP) önerir. Mac/iPhone ve Android ile aynı.
/// </remarks>
/// <param name="Device">Bu cihazın TV'ye giden yoldaki şimdiki adresi.</param>
/// <param name="HostPcIp">TV'nin geliştirici modundaki Host PC IP.</param>
public sealed record SamsungHostPcDrift(string Device, string HostPcIp)
{
    /// <summary>Geliştirici modu kapalı değilse ve Host PC IP bu cihazınkinden farklıysa sonuç döner; biri bilinmiyorsa null.</summary>
    public static SamsungHostPcDrift? Detect(SamsungDeveloperInfo? info, string? device) =>
        info is not null && info.DeveloperMode != false && SamsungMessages.HostPcIpMismatch(info.DeveloperIp, device)
            ? new SamsungHostPcDrift(device!.Trim(), info.DeveloperIp!.Trim()) : null;

    /// <summary>subtitles.log satırı.</summary>
    public string LogLine =>
        $"Samsung: TV uygulaması kendiliğinden açılmadı; TV'deki Host PC IP {HostPcIp}, bu cihazın TV'ye giden adresi {Device} (sdb reddediliyor, adres değişmiş)";
}

/// <summary>
/// Android TV bekçisinin "şimdi açmayı dene" kararı (Mac/iPhone'daki AndroidTVOpenRule ve Android telefondaki
/// AndroidTvOpenRule ile aynı kural).
/// </summary>
/// <remarks>
/// X'te bildirildi (Android TV 8, çeviri MacBook'tan, beta.74): "TV'den uygulamayı açtığımda çevirili ekran gelip hemen
/// başka bir ekrana geçiyor, HDMI seçemiyorum". Bekçi TV uygulaması bağlı görünmediği her an, 30 sn'de bir ve sınırsız
/// <c>am start</c> gönderiyordu; kullanıcı CouchSubs'ı kumandadan açınca katmanın bağlantısı kapanıp sayfanınki kurulana
/// kadar geçen birkaç saniye de buna yetiyordu. TV uygulaması (0.9.54 ve öncesi) parametreli açılışta kayıtlı katman
/// tercihine dönüp ekranı kapatıyordu. Artık: bu çeviride bir kez bağlanan uygulama bir daha açılmaz; hiç bağlanmadıysa
/// en çok <c>maxOpens</c> kez, aralarında en az <c>interval</c>; "Otomatik açmayı dene" ve uykudan dönüş sıfırlar.
/// Uygulama TV'de zaten çalışıyorsa <c>am start</c> hiç gönderilmez (<see cref="AlreadyRunning"/>).
///
/// X'te bildirildi (Android TV, beta.77): "izni sürekli yeniden istiyor". Kanıtlı (kod): sınır yalnız gerçekten gönderilen
/// <c>am start</c>'ları sayıyordu. TV bu cihazı "Her zaman izin ver" işaretlenmeden onayladıysa ya da hiç onaylamadıysa her
/// deneme "açılamadı" oluyor, uygulama TV'de çalışıp bağlı değilse "zaten açık" oluyor, ikisi de sayılmıyordu: bekçi çeviri
/// boyunca 30 sn'de bir yeni ADB bağlantısı açıyor, TV her seferinde "Hata ayıklamaya izin verilsin mi?" diye soruyordu.
/// (ADB anahtarı kalıcıdır; soru anahtar değiştiği için değil, onay kalıcı verilmediği için yineleniyordu.) Artık her ADB
/// bağlantısı, sonucu ne olursa olsun bir deneme sayılır: çeviri başına en çok <c>maxOpens</c> bağlantı.
/// </remarks>
public sealed class AndroidTvOpenRule(int maxOpens = AndroidTvOpenRule.DefaultMaxOpens, TimeSpan? interval = null)
{
    public const int DefaultMaxOpens = 3;
    public static readonly TimeSpan DefaultInterval = TimeSpan.FromSeconds(30);
    /// <summary>Açıcı uygulamayı TV'de çalışırken buldu, <c>am start</c> göndermedi (AndroidTvInstaller.AlreadyRunning).</summary>
    public const string AlreadyRunning = "zaten açık";

    private DateTime? lastAttempt;
    /// <summary>Açılan ADB bağlantıları (açıldı, zaten açık ya da açılamadı); sınır bunu sayar.</summary>
    public int Attempts { get; private set; }
    /// <summary>Gerçekten gönderilen <c>am start</c>'lar.</summary>
    public int Opens { get; private set; }
    public bool EverConnected { get; private set; }

    /// <summary>
    /// Bu kontrolde ADB bağlantısı açılıp açma denensin mi; true dönerse deneme sayılır. Uygulama bağlıyken hiç bağlantı
    /// açılmaz.
    /// </summary>
    public bool ShouldTry(bool connected, DateTime now)
    {
        if (connected) { EverConnected = true; return false; }
        if (EverConnected || Attempts >= maxOpens) return false;
        if (lastAttempt is { } last && now - last < (interval ?? DefaultInterval)) return false;
        lastAttempt = now;
        Attempts++;
        return true;
    }

    /// <summary><c>am start</c> gerçekten gönderildi (uygulama kapalıydı).</summary>
    public void Opened() => Opens++;

    /// <summary>"Otomatik açmayı dene" ya da uykudan dönüş: yeniden en çok <c>maxOpens</c> deneme, beklemeden.</summary>
    public void Reset()
    {
        Attempts = 0;
        Opens = 0;
        EverConnected = false;
        lastAttempt = null;
    }
}

/// <summary>
/// Samsung bekçisinin "şimdi açmayı dene" kararı (Mac/iPhone'daki ve Android telefondaki SamsungOpenRule ile aynı kural).
/// </summary>
/// <remarks>
/// TV uygulaması bağlı değilken bekçi her denemede TV'ye yeni bir uzaktan kumanda bağlantısı açıp açma komutu gönderir.
/// Eskiden bu 30 sn'de bir ve çeviri boyunca sınırsızdı; kullanıcılar bir süre sonra "Otomatik açılamadı" uyarısı alıyor,
/// TV fişten çekilince düzeliyordu (döngü TV'nin uzaktan kumanda servisini tıkıyor olabilir). Artık denemeler arası LG'deki
/// gibi seyrelir (<c>interval</c>'ın 1, 2, 4 ve 10 katı: 30 sn, 1, 2, 5 dk; sonra 5 dk'da bir); çeviri başına en çok
/// <c>maxAttempts</c> deneme (sonucu ne olursa olsun her bağlantı sayılır); uygulama <see cref="HealthyReset"/> boyunca
/// kesintisiz bağlı kalırsa sayaç sıfırlanır; "Otomatik açmayı dene", uykudan dönüş ve çevirinin yeniden başlaması
/// (<see cref="Reset"/>) sayacı sıfırlar.
/// </remarks>
public sealed class SamsungOpenRule(int maxAttempts = SamsungOpenRule.DefaultMaxAttempts, TimeSpan? interval = null)
{
    public const int DefaultMaxAttempts = 6;
    public static readonly TimeSpan DefaultInterval = TimeSpan.FromSeconds(30);
    /// <summary>Ardışık denemeler arası bekleme, <c>interval</c>'ın katı olarak (30 sn, 1, 2, 5 dk).</summary>
    public static readonly double[] BackoffSteps = [1, 2, 4, 10];
    /// <summary>Uygulama bu kadar kesintisiz bağlı kalınca sayaç sıfırlanır.</summary>
    public static readonly TimeSpan HealthyReset = TimeSpan.FromMinutes(10);

    private DateTime? lastAttempt;
    private DateTime? connectedSince;
    public int MaxAttempts => maxAttempts;
    /// <summary>Bu sayaçtaki denemeler (açma komutu gitti, TV yanıt vermedi ya da kurulu değil); sınır bunu sayar.</summary>
    public int Attempts { get; private set; }
    /// <summary>Sınır doldu: bekçi <see cref="Reset"/>'e kadar TV'ye dokunmaz.</summary>
    public bool Exhausted => Attempts >= maxAttempts;

    /// <summary>Son denemeden sonra en az bu kadar beklenir.</summary>
    public TimeSpan Wait => Attempts == 0 ? TimeSpan.Zero
        : (interval ?? DefaultInterval) * BackoffSteps[Math.Min(Attempts - 1, BackoffSteps.Length - 1)];

    /// <summary>
    /// Bu kontrolde TV'ye bağlanıp açma denensin mi; true dönerse deneme sayılır. Uygulama bağlıyken TV'ye hiç dokunulmaz.
    /// </summary>
    public bool ShouldTry(bool connected, DateTime now)
    {
        if (connected)
        {
            connectedSince ??= now;
            if (now - connectedSince >= HealthyReset) { Attempts = 0; lastAttempt = null; }
            return false;
        }
        connectedSince = null;
        if (Exhausted) return false;
        if (lastAttempt is { } last && now - last < Wait) return false;
        lastAttempt = now;
        Attempts++;
        return true;
    }

    /// <summary>"Otomatik açmayı dene", uykudan dönüş ya da çevirinin yeniden başlaması: yeniden en çok <c>maxAttempts</c>, beklemeden.</summary>
    public void Reset()
    {
        Attempts = 0;
        lastAttempt = null;
        connectedSince = null;
    }
}

/// <summary>
/// Android TV'de CouchSubs TV'yi bilgisayarın adresiyle açar (ADB açıksa); ne zaman açılacağı <see cref="AndroidTvOpenRule"/>'dadır
/// (iPhone/Mac'teki AndroidTVKeeper ve Android telefondaki keepAndroidTvOpen ile aynı). Eskiden bilgisayar Android TV'ye
/// hiç dokunmuyordu: çeviri başlayınca TV uygulaması kendiliğinden açılmıyordu. ADB kapalıysa ya da TV bu bilgisayarı
/// onaylamadıysa sessizce geçilir; nedeni ana ekranda söylenir.
/// </summary>
/// <param name="open">Uygulamayı açar (TV onay sorarsa beklemeden hata verir); çıktısı günlüğe yazılır. Uygulama zaten
/// çalışıyorsa <see cref="AndroidTvOpenRule.AlreadyRunning"/> döner.</param>
/// <param name="classify">Açma hatasının ana ekrandaki karşılığı.</param>
/// <param name="locator">Açma TV'ye ulaşamazsa (onay sorusu değil) TV'yi ağda yeniden arar, bulursa beklemeden yeniden dener;
/// ilk başarılı açılışta kimliği kayda yazar. <paramref name="open"/> adresi her denemede bundan okumalıdır.</param>
public sealed class AndroidTvKeeper(Func<Task<string>> open, Func<bool> appConnected, Func<Exception, TvOpenProblem> classify,
                                    Action<TvOpenProblem?>? onOpenResult = null, Action<string>? log = null,
                                    TimeSpan? relaunchInterval = null, Func<DateTime>? clock = null,
                                    int maxOpens = AndroidTvOpenRule.DefaultMaxOpens, AndroidTvLocator? locator = null) : IDisposable
{
    public static readonly TimeSpan DefaultRelaunchInterval = AndroidTvOpenRule.DefaultInterval;
    private readonly Func<DateTime> now = clock ?? (() => DateTime.UtcNow);
    private readonly SemaphoreSlim tickLock = new(1, 1);
    private readonly AndroidTvOpenRule rule = new(maxOpens, relaunchInterval);
    private CancellationTokenSource? loop;
    private string? lastResult;

    /// <summary>Bir kontrol: <see cref="AndroidTvOpenRule"/> izin verirse açmayı dener.</summary>
    public async Task TickAsync()
    {
        var connected = appConnected();
        await tickLock.WaitAsync();
        try
        {
            bool due;
            lock (rule) due = rule.ShouldTry(connected, now());
            if (!due) return;
            string result;
            try
            {
                var output = (await OpenOrRelocateAsync()).Trim();
                // Uygulama TV'de çalışırken bulunduysa am start gönderilmedi: açılış sayılmaz.
                if (output != AndroidTvOpenRule.AlreadyRunning) lock (rule) rule.Opened();
                result = "açıldı: " + output;
                onOpenResult?.Invoke(null);
                if (locator is not null) await locator.LearnIdentityAsync();
            }
            catch (Exception error)
            {
                result = "açılamadı: " + error.Message;
                onOpenResult?.Invoke(classify(error));
            }
            // Aynı sonuç her denemede yeniden yazılmaz.
            if (result != lastResult) log?.Invoke($"Android TV bilgisayarın adresiyle {result}");
            lastResult = result;
        }
        finally
        {
            tickLock.Release();
        }
    }

    /// <summary>Açar; TV'ye ulaşılamadıysa ve TV ağda yeni adreste bulunursa yeni adresle bir kez daha dener.</summary>
    private async Task<string> OpenOrRelocateAsync()
    {
        try
        {
            return await open();
        }
        catch (Exception error) when (locator is not null && classify(error) == TvOpenProblem.DebugOff)
        {
            if (await locator.RelocateAsync() is null) throw;
            return await open();
        }
    }

    public void Start(TimeSpan interval)
    {
        loop?.Cancel();
        var cancellation = new CancellationTokenSource();
        loop = cancellation;
        _ = Task.Run(async () =>
        {
            while (!cancellation.IsCancellationRequested)
            {
                await TickAsync();
                try { await Task.Delay(interval, cancellation.Token); } catch (OperationCanceledException) { }
            }
        });
    }

    /// <summary>
    /// Uykudan dönüşte ya da "Otomatik açmayı dene"de: sayaç sıfırlanır, sonraki kontrol beklemeden dener (uygulama bağlıysa
    /// ya da TV'de çalışıyorsa yine açılmaz).
    /// </summary>
    public void Reconnect()
    {
        lock (rule) rule.Reset();
    }

    public void Stop()
    {
        loop?.Cancel();
        loop = null;
    }

    public void Dispose() => Stop();
}
