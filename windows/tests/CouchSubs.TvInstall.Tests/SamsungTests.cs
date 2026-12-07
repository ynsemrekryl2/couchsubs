// SPDX-License-Identifier: AGPL-3.0-only

using System.Formats.Asn1;
using System.IO.Compression;
using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using CouchSubs.TvInstall.Samsung;
using TizenSdb.SigningManager;

namespace CouchSubs.TvInstall.Tests;

public class SamsungTests
{
    // Günlüğe yazılan geliştirici modu bilgisi (#343): 8001 yanıtı ve TV'ye giden yolun yerel adresi.
    [Fact]
    public void DeveloperInfoIsReadForTheLog()
    {
        Assert.Equal(("1", "192.168.1.50"),
            SamsungTvInstaller.DeveloperInfo("{\"device\":{\"developerMode\":\"1\",\"developerIP\":\"192.168.1.50\"}}"));
        Assert.Equal(("0", null), SamsungTvInstaller.DeveloperInfo("{\"device\":{\"developerMode\":\"0\",\"developerIP\":\"0.0.0.0\"}}"));
        Assert.Equal((null, null), SamsungTvInstaller.DeveloperInfo("{\"device\":{\"name\":\"TV\"}}"));
        Assert.Equal((null, null), SamsungTvInstaller.DeveloperInfo("not json"));
    }

    [Fact]
    public void SourceAddressIsTheLocalEndOfTheRouteToTheTv() =>
        Assert.Equal("127.0.0.1", SamsungTvInstaller.SourceAddressTowards(IPAddress.Loopback));

    /// <summary>TizenInstaller gibi: dosyayı açar, kapatmadan bırakır.</summary>
    [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.NoInlining)]
    private static void OpenAndForget(string path) => _ = File.OpenRead(path);

    [Fact]
    public void StagedPackageIsDeletedEvenWhenALibraryLeftItOpen()
    {
        var path = Path.Combine(Path.GetTempPath(), $"couchsubs-test-{Guid.NewGuid():N}.wgt");
        File.WriteAllBytes(path, [1, 2, 3]);
        OpenAndForget(path);
        Assert.True(SamsungTvInstaller.DeleteStaged(path));
        Assert.False(File.Exists(path));
        Assert.True(SamsungTvInstaller.DeleteStaged(path), "olmayan dosya sorun değil");
    }

    [Fact]
    public void SignInCallbackCarriesTheAccount()
    {
        var json = "{\"access_token\":\"tok\",\"userId\":\"u1\",\"inputEmailID\":\"a@b.c\",\"token_type\":\"bearer\"}";
        var body = $"code={Uri.EscapeDataString(json)}&state=accountcheckdogeneratedstatetext";
        Assert.Equal(new SamsungAccount("tok", "u1", "a@b.c"), SamsungLogin.ParseCallback(body));
    }

    [Fact]
    public void ForeignCallbackIsIgnored()
    {
        var json = Uri.EscapeDataString("{\"access_token\":\"tok\",\"userId\":\"u1\"}");
        Assert.Null(SamsungLogin.ParseCallback($"code={json}&state=baska"));
        Assert.Null(SamsungLogin.ParseCallback("state=accountcheckdogeneratedstatetext&code=bozuk"));
    }

    [Fact]
    public void SignInUrlReturnsToThisComputer()
    {
        Assert.StartsWith("https://account.samsung.com/", SamsungLogin.AuthorizeUrl);
        Assert.Contains(Uri.EscapeDataString("http://localhost:4794/signin/callback"), SamsungLogin.AuthorizeUrl);
    }

    [Fact]
    public async Task SignInWaitsForSamsungsPost()
    {
        string? opened = null;
        var signIn = SamsungLogin.SignInAsync(url => opened = url, TimeSpan.FromSeconds(10));
        while (opened is null) await Task.Delay(20);
        using var http = new HttpClient();
        var json = "{\"access_token\":\"tok\",\"userId\":\"u1\",\"inputEmailID\":\"a@b.c\"}";
        // Tarayıcıdan gelmeyen istek yok sayılır, ardından gerçek geri dönüş gelir.
        var stray = await http.GetAsync($"http://localhost:{SamsungLogin.CallbackPort}/favicon.ico");
        Assert.Equal(HttpStatusCode.NotFound, stray.StatusCode);
        var response = await http.PostAsync($"http://localhost:{SamsungLogin.CallbackPort}/signin/callback",
            new FormUrlEncodedContent(new Dictionary<string, string> { ["code"] = json, ["state"] = "accountcheckdogeneratedstatetext" }));
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Equal(new SamsungAccount("tok", "u1", "a@b.c"), await signIn);
    }

    [Fact]
    public async Task SignInListensOnlyOnLoopbackAndSupportsIpv6WhenBound()
    {
        IReadOnlyList<EndPoint>? endpoints = null;
        var signIn = SamsungLogin.SignInAsync((_, bound) => endpoints = bound, TimeSpan.FromSeconds(10));
        while (endpoints is null) await Task.Delay(20);
        Assert.NotEmpty(endpoints);
        Assert.All(endpoints, ep => Assert.True(IPAddress.IsLoopback(((IPEndPoint)ep).Address)));

        using var http = new HttpClient();
        var json = "{\"access_token\":\"tok6\",\"userId\":\"u6\",\"inputEmailID\":\"a@b.c\"}";
        var targetHost = endpoints.Any(ep => ((IPEndPoint)ep).Address.Equals(IPAddress.IPv6Loopback))
            ? "[::1]" : "127.0.0.1";
        var response = await http.PostAsync($"http://{targetHost}:{SamsungLogin.CallbackPort}/signin/callback",
            new FormUrlEncodedContent(new Dictionary<string, string> { ["code"] = json, ["state"] = "accountcheckdogeneratedstatetext" }));
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Equal(new SamsungAccount("tok6", "u6", "a@b.c"), await signIn);
    }

    [Fact]
    public async Task LinuxServerKeepsListeningOnAllInterfaces()
    {
        // Linux sunucusunda panel başka cihazdan açılıyor; eski (tüm arayüzler) dinleme korunur.
        IReadOnlyList<EndPoint>? endpoints = null;
        using var stop = new CancellationTokenSource();
        var signIn = SamsungLogin.SignInAsync((_, bound) => endpoints = bound, TimeSpan.FromSeconds(10), stop.Token, loopbackOnly: false);
        while (endpoints is null) await Task.Delay(20);
        Assert.Contains(endpoints, ep => ((IPEndPoint)ep).Address.Equals(IPAddress.IPv6Any));
        stop.Cancel();
        await Assert.ThrowsAnyAsync<Exception>(() => signIn);
    }

    [Theory]
    [InlineData("Content-Length: 2000000000")]
    [InlineData("Content-Length: -1")]
    [InlineData("Content-Length: abc")]
    public async Task ReadRequestRejectsOversizedOrMalformedContentLength(string header)
    {
        var raw = Encoding.ASCII.GetBytes($"POST /signin/callback HTTP/1.1\r\n{header}\r\n\r\n");
        await using var stream = new MemoryStream(raw);
        var (method, path, body) = await SamsungLogin.ReadRequestAsync(stream, CancellationToken.None);
        Assert.Equal("", method);
        Assert.Equal("", path);
        Assert.Equal("", body);
    }

    [Fact]
    public void DistributorRequestNamesTheTv()
    {
        using var key = RSA.Create(2048);
        var pem = Encoding.ASCII.GetString(SamsungCertificates.DistributorRequest(key, "ABCDEF0123456789", "a@b.c"));
        var request = CertificateRequest.LoadSigningRequestPem(pem, HashAlgorithmName.SHA256,
            CertificateRequestLoadOptions.UnsafeLoadCertificateExtensions);
        Assert.Contains("CN=TizenSDK", request.SubjectName.Name);
        var san = request.CertificateExtensions.Single(e => e.Oid?.Value == "2.5.29.17");
        var reader = new AsnReader(san.RawData, AsnEncodingRules.DER).ReadSequence();
        var uris = new List<string>();
        while (reader.HasData) uris.Add(reader.ReadCharacterString(UniversalTagNumber.IA5String, new Asn1Tag(TagClass.ContextSpecific, 6)));
        Assert.Equal(["URN:tizen:packageid=", "URN:tizen:deviceid=ABCDEF0123456789"], uris);
    }

    [Fact]
    public void SamsungIntermediatesAreBundled()
    {
        var subjects = SamsungCa.All().Select(c => c.Subject).ToList();
        Assert.Contains(subjects, s => s.Contains("Samsung VD Author CA"));
        Assert.Contains(subjects, s => s.Contains("VD DEVELOPER Public CA Class"));
    }

    [Fact]
    public void DuidsAreRecognised()
    {
        Assert.True(SamsungTvInstaller.IsDuid("CJCHTFRXVXQDQ"));
        Assert.False(SamsungTvInstaller.IsDuid(""));
        Assert.False(SamsungTvInstaller.IsDuid("error: closed"));
    }

    [Fact]
    public void FailedInstallIsReadFromTheOutput()
    {
        Assert.True(SamsungTvInstaller.InstallFailed("app_id[CouchSubsT.CouchSubs] install failed[118, -12]"));
        Assert.False(SamsungTvInstaller.InstallFailed("Push complete.\napp_id[CouchSubsT.CouchSubs] installing[100]\nspend time for pkgcmd is [1234]ms"));
    }

    /// <summary>Kendi imzaladığımız sahte yazar ve dağıtıcı sertifikalarıyla paketi imzalar.</summary>
    [Fact]
    public async Task PackageIsSignedWithBothCertificates()
    {
        var dir = Directory.CreateTempSubdirectory().FullName;
        using var key = RSA.Create(2048);
        const string password = "parola";
        var author = Path.Combine(dir, "author.p12");
        var distributor = Path.Combine(dir, "distributor.p12");
        await File.WriteAllBytesAsync(author, SamsungCertificates.Pkcs12(SelfSigned(key, "CN=Yazar"), key, password));
        await File.WriteAllBytesAsync(distributor, SamsungCertificates.Pkcs12(SelfSigned(key, "CN=Dagitici"), key, password));

        var wgt = Path.Combine(dir, "app.wgt");
        using (var zip = ZipFile.Open(wgt, ZipArchiveMode.Create))
        {
            foreach (var (name, text) in new[] { ("config.xml", "<widget/>"), ("index.html", "<p>merhaba</p>") })
            {
                await using var entry = zip.CreateEntry(name).Open();
                await entry.WriteAsync(Encoding.UTF8.GetBytes(text));
            }
        }

        await TizenWgtSigner.ReSignWgtWithCertsInPlace(wgt, author, distributor, password);

        using var signed = ZipFile.OpenRead(wgt);
        var names = signed.Entries.Select(e => e.FullName).ToList();
        Assert.Contains("author-signature.xml", names);
        Assert.Contains("signature1.xml", names);
        Assert.Contains("index.html", names);
    }

    /// <summary>
    /// İkinci ve sonraki kurulumun yolu: kayıtlı profil okunur, günlüğe yazılır, geçerliliğine bakılır ve paket onunla
    /// imzalanır. macOS EphemeralKeySet'i desteklemez (PlatformNotSupportedException); bu yolda o bayrakla yükleme
    /// kalırsa Mac'te her Samsung güncellemesi "This platform does not support loading with EphemeralKeySet" diye
    /// durur. Test macOS'ta çalıştırılınca eski kodda bu hatayla düşer.
    /// </summary>
    [Fact]
    public async Task SavedProfileIsReadAndUsedForSigningOnThisPlatform()
    {
        var dir = Directory.CreateTempSubdirectory().FullName;
        try
        {
            using var key = RSA.Create(2048);
            const string password = "0123456789ABCDEF";
            await File.WriteAllBytesAsync(Path.Combine(dir, "author.p12"), SamsungCertificates.Pkcs12(SelfSigned(key, "CN=Yazar"), key, password));
            await File.WriteAllBytesAsync(Path.Combine(dir, "distributor.p12"), SamsungCertificates.Pkcs12(SelfSigned(key, "CN=Dagitici"), key, password));
            await File.WriteAllTextAsync(Path.Combine(dir, "password.txt"), password);
            await File.WriteAllTextAsync(Path.Combine(dir, "duid.txt"), "CJCHTFRXVXQDQ");

            var profile = SigningProfile.In(dir);
            if (OperatingSystem.IsMacOS()) Assert.NotEqual(X509KeyStorageFlags.EphemeralKeySet, SigningProfile.LoadFlags);
            Assert.StartsWith("geçerli", profile.Describe(DateTime.UtcNow, "CJCHTFRXVXQDQ"));
            Assert.True(profile.IsValid(DateTime.UtcNow));
            Assert.True(profile.IsFor("CJCHTFRXVXQDQ"));

            var wgt = Path.Combine(dir, "app.wgt");
            using (var zip = ZipFile.Open(wgt, ZipArchiveMode.Create))
            {
                await using var entry = zip.CreateEntry("config.xml").Open();
                await entry.WriteAsync("<widget/>"u8.ToArray());
            }
            await TizenWgtSigner.ReSignWgtWithCertsInPlace(wgt, profile.AuthorP12, profile.DistributorP12, profile.Password);
            using var signed = ZipFile.OpenRead(wgt);
            Assert.NotNull(signed.GetEntry("author-signature.xml"));
            Assert.NotNull(signed.GetEntry("signature1.xml"));
        }
        finally
        {
            Directory.Delete(dir, recursive: true);
        }
    }

    [Fact]
    public void ProfileWithoutFilesIsNotUsable()
    {
        var profile = SigningProfile.In(Directory.CreateTempSubdirectory().FullName);
        Assert.False(profile.Exists);
        Assert.False(profile.IsValid(DateTime.UtcNow));
    }

    private static X509Certificate2 SelfSigned(RSA key, string subject)
    {
        var request = new CertificateRequest(subject, key, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        using var withKey = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(1));
        // Samsung'dan gelen sertifika gibi anahtarsız.
        return X509CertificateLoader.LoadCertificate(withKey.RawData);
    }
}
