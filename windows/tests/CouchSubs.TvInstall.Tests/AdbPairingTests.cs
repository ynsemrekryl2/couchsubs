// SPDX-License-Identifier: AGPL-3.0-only

using System.Net;
using System.Net.Sockets;
using System.Numerics;
using System.Security.Cryptography;
using System.Text;
using CouchSubs.TvInstall.Android;
using Org.BouncyCastle.Security;
using Org.BouncyCastle.Tls;
using Org.BouncyCastle.Tls.Crypto;
using Org.BouncyCastle.Tls.Crypto.Impl.BC;

namespace CouchSubs.TvInstall.Tests;

/// <summary>
/// Kablosuz hata ayıklama (Android 11+, #1433): SPAKE2 (BoringSSL spake25519, adb'nin biçimi), eşleme şifresi (AES-128-GCM),
/// sahte TV'ye karşı TLS 1.3 üstünde eşleşme ve STLS'li ADB bağlantısı. Gerçek TV yerine adbd'nin davranışını taklit eden
/// sunucu (BouncyCastle TLS sunucusu) kullanılır.
/// </summary>
public class AdbPairingTests
{
    public AdbPairingTests() => AndroidTvInstaller.ExitWait = TimeSpan.Zero;

    private static string Hex(byte[] bytes) => Convert.ToHexString(bytes).ToLowerInvariant();

    private static byte[] Fixed(byte start) => [.. Enumerable.Range(0, 64).Select(i => (byte)(start + i * 7))];

    [Fact]
    public void Spake2BothSidesAgreeOnlyWithTheSameCode()
    {
        var alice = new Spake2(alice: true, "123456"u8.ToArray());
        var bob = new Spake2(alice: false, "123456"u8.ToArray());
        var a = alice.Finish(bob.Message);
        var b = bob.Finish(alice.Message);
        Assert.NotNull(a);
        Assert.Equal(64, a!.Length);
        Assert.Equal(a, b);
        var wrong = new Spake2(alice: false, "654321"u8.ToArray());
        Assert.NotEqual(Hex(alice.Finish(wrong.Message)!), Hex(wrong.Finish(alice.Message)!));
        Assert.Null(new Spake2(true, "1"u8.ToArray()).Finish(new byte[31]));
    }

    /// <summary>
    /// BoringSSL'in spake25519.cc'de yazdığı M ve N noktaları (x koordinatları ondalık): kodlamadan açılınca aynı nokta çıkar.
    /// RFC 8032 taban noktası y = 4/5.
    /// </summary>
    [Fact]
    public void CurvePointsMatchBoringSsl()
    {
        Assert.Equal("5866666666666666666666666666666666666666666666666666666666666666", Hex(EdPoint.Base.Encode()));
        var m = EdPoint.Decode(Convert.FromHexString("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))!.Value;
        var n = EdPoint.Decode(Convert.FromHexString("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))!.Value;
        Assert.Equal(BigInteger.Parse("31406539342727633121250288103050113562375374900226415211311216773867585644232"), m.AffineX);
        Assert.Equal(BigInteger.Parse("49918732221787544735331783592030787422991506689877079631459872391322455579424"), n.AffineX);
        // l·B = O: taban noktası asal mertebeli alt grupta.
        Assert.Equal(Hex(EdPoint.Identity.Encode()), Hex(EdPoint.Base.Multiply(EdPoint.L).Encode()));
    }

    /// <summary>
    /// Sabit rastgelelikle bilinen sonuç: Android telefondaki (Spake2.kt) ve iPhone'daki (Spake2.swift) testlerde aynı değerler
    /// var; dört platformun SPAKE2'si birbirinin aynısı.
    /// </summary>
    [Fact]
    public void Spake2KnownAnswerIsTheSameOnEveryPlatform()
    {
        var password = "482913"u8.ToArray();
        var alice = new Spake2(alice: true, password, Fixed(1));
        var bob = new Spake2(alice: false, password, Fixed(2));
        Assert.Equal(Spake2Vector.AliceMessage, Hex(alice.Message));
        Assert.Equal(Spake2Vector.BobMessage, Hex(bob.Message));
        Assert.Equal(Spake2Vector.Key, Hex(alice.Finish(bob.Message)!));
        Assert.Equal(Spake2Vector.Key, Hex(bob.Finish(alice.Message)!));
    }

    [Fact]
    public void PairingCipherMatchesBothDirectionsAndRfc5869()
    {
        var material = Enumerable.Range(0, 64).Select(i => (byte)i).ToArray();
        using var ours = new AdbPairing.PairingCipher(material);
        using var theirs = new AdbPairing.PairingCipher(material);
        var sealedData = ours.Encrypt("merhaba"u8.ToArray());
        Assert.Equal(7 + 16, sealedData.Length);
        Assert.Equal("merhaba"u8.ToArray(), theirs.Decrypt(sealedData));
        using var other = new AdbPairing.PairingCipher(new byte[64]);
        Assert.Null(other.Decrypt(ours.Encrypt("x"u8.ToArray())));
        // RFC 5869 A.3 (tuzsuz, bilgisiz) ilk 16 bayt: adb'deki gibi tuz yok.
        Assert.Equal("8da4e775a563c18f715f802a063c5a31",
            Hex(HKDF.DeriveKey(HashAlgorithmName.SHA256, Enumerable.Repeat((byte)0x0b, 22).ToArray(), 16, [], [])));
    }

    [Theory]
    [InlineData("192.168.1.20:41235", "192.168.1.20", 41235)]
    [InlineData(" 192.168.1.20 ", "192.168.1.20", 0)]
    [InlineData("tv.local:5555", "tv.local", 5555)]
    public void AddressesAreParsed(string text, string host, int port) =>
        Assert.Equal((host, port), AdbWireless.ParseAddress(text));

    [Theory]
    [InlineData("")]
    [InlineData("192.168.1.20:")]
    [InlineData("192.168.1.20:70000")]
    [InlineData("fe80::1")]
    [InlineData("a b:12")]
    public void BadAddressesAreRejected(string text) => Assert.Null(AdbWireless.ParseAddress(text));

    [Fact]
    public void CodeKeepsOnlyDigits() => Assert.Equal("123456", AdbPairing.Digits(" 123 456\n"));

    /// <summary>
    /// #1757 (CS-JQE8YD, CS-DS23XU): TV yeniden başlayınca kablosuz hata ayıklamanın portu değişti; hatırlanan port reddediyor.
    /// Aynı adreste ağda (mDNS; burada sahte) bulunan yeni port bağlantı kabul ediyorsa kullanılır, hatırlanır ve günlüğe yazılır.
    /// </summary>
    [Fact]
    public async Task ChangedWirelessPortIsFoundOnTheNetworkAndRemembered()
    {
        var directory = Directory.CreateTempSubdirectory("couchsubs-adb").FullName;
        var closed = new TcpListener(IPAddress.Loopback, 0);
        closed.Start();
        var old = ((IPEndPoint)closed.LocalEndpoint).Port;
        closed.Stop();
        var tv = new TcpListener(IPAddress.Loopback, 0);
        tv.Start();
        var moved = ((IPEndPoint)tv.LocalEndpoint).Port;
        try
        {
            AdbWireless.Remember(directory, "127.0.0.1", old);
            var logged = new List<string>();
            var asked = new List<string>();
            var port = await AdbWireless.PortForAsync("127.0.0.1", directory, TimeSpan.FromSeconds(1), logged.Add,
                host => { asked.Add(host); return Task.FromResult<int?>(moved); });
            Assert.Equal(moved, port);
            Assert.Equal(["127.0.0.1"], asked);
            Assert.Equal(moved, AdbWireless.RememberedPort(directory, "127.0.0.1"));
            Assert.Equal([$"kablosuz hata ayıklama portu değişti: {old} → {moved}"], logged);

            // Hatırlanan port yanıt veriyorsa ağda aranmaz.
            Assert.Equal(moved, await AdbWireless.PortForAsync("127.0.0.1", directory, TimeSpan.FromSeconds(1), logged.Add,
                host => { asked.Add(host); return Task.FromResult<int?>(null); }));
            Assert.Single(asked);
        }
        finally
        {
            tv.Stop();
            Directory.Delete(directory, recursive: true);
        }
    }

    [Fact]
    public async Task ChangedPortIsFollowedOnlyWhenItIsNewAndAnswers()
    {
        Assert.Equal(38981, await AdbWireless.FollowPortAsync(41153, p => Task.FromResult(p == 38981), () => Task.FromResult<int?>(38981)));
        Assert.Null(await AdbWireless.FollowPortAsync(41153, _ => Task.FromResult(true), () => Task.FromResult<int?>(41153)));
        Assert.Null(await AdbWireless.FollowPortAsync(41153, _ => Task.FromResult(true), () => Task.FromResult<int?>(null)));
        Assert.Null(await AdbWireless.FollowPortAsync(41153, _ => Task.FromResult(false), () => Task.FromResult<int?>(38981)));
        Assert.Equal("kablosuz hata ayıklama portu değişti: 41153 → 38981", AdbWireless.PortChangedLine(41153, 38981));
    }

    [Fact]
    public void WirelessPortIsRememberedPerTvAndForgottenOn5555()
    {
        var directory = Directory.CreateTempSubdirectory("couchsubs-adb").FullName;
        try
        {
            Assert.Null(AdbWireless.RememberedPort(directory, "192.168.1.13"));
            AdbWireless.Remember(directory, "192.168.1.13", 46873);
            AdbWireless.Remember(directory, "192.168.1.14", 40001);
            Assert.Equal(46873, AdbWireless.RememberedPort(directory, "192.168.1.13"));
            AdbWireless.Remember(directory, "192.168.1.13", AndroidTvInstaller.DefaultPort);
            Assert.Null(AdbWireless.RememberedPort(directory, "192.168.1.13"));
            Assert.Equal(40001, AdbWireless.RememberedPort(directory, "192.168.1.14"));
            File.WriteAllText(Path.Combine(directory, "wireless.json"), "bozuk");
            Assert.Null(AdbWireless.RememberedPort(directory, "192.168.1.14"));
        }
        finally
        {
            Directory.Delete(directory, recursive: true);
        }
    }

    // MARK: Sahte TV (adbd): eşleme sunucusu ve TLS'li bağlantı portu

    /// <summary>adbd'nin TLS 1.3 sunucusu: istemci sertifikası ister, sertifikayı denetlemeden alır (karar çağıranda).</summary>
    private sealed class FakeTlsServer : DefaultTlsServer
    {
        private readonly RSA key;
        private readonly Func<RSAParameters, bool> accepts;

        public FakeTlsServer(RSA key, Func<RSAParameters, bool> accepts) : base(new BcTlsCrypto(new SecureRandom()))
        {
            this.key = key;
            this.accepts = accepts;
        }

        public byte[]? Exported { get; private set; }
        public RSAParameters? ClientKey { get; private set; }

        protected override ProtocolVersion[] GetSupportedVersions() => ProtocolVersion.TLSv13.Only();

        public override TlsCredentials GetCredentials()
        {
            var crypto = (BcTlsCrypto)Crypto;
            var chain = new Certificate([], [new CertificateEntry(crypto.CreateCertificate(AdbTlsClient.SelfSignedCertificate(key)), null)]);
            var privateKey = DotNetUtilities.GetRsaKeyPair(key.ExportParameters(true)).Private;
            return new BcDefaultTlsCredentialedSigner(new TlsCryptoParameters(m_context), crypto, privateKey, chain,
                SignatureAndHashAlgorithm.rsa_pss_rsae_sha256);
        }

        public override Org.BouncyCastle.Tls.CertificateRequest GetCertificateRequest() =>
            new([], TlsUtilities.GetDefaultSupportedSignatureAlgorithms(m_context), null, null);

        public override void NotifyClientCertificate(Certificate clientCertificate)
        {
            if (clientCertificate.IsEmpty) throw new TlsFatalAlert(AlertDescription.certificate_required);
            using var certificate = System.Security.Cryptography.X509Certificates.X509CertificateLoader.LoadCertificate(
                clientCertificate.GetCertificateAt(0).GetEncoded());
            using var rsa = System.Security.Cryptography.X509Certificates.RSACertificateExtensions.GetRSAPublicKey(certificate)!;
            ClientKey = rsa.ExportParameters(false);
            // Gerçek adbd tanımadığı anahtarı el sıkışmada reddeder (istemci bunu ilk okumada görür).
            if (!accepts(ClientKey.Value)) throw new TlsFatalAlert(AlertDescription.certificate_unknown);
        }

        public override void NotifyHandshakeComplete()
        {
            base.NotifyHandshakeComplete();
            Exported = m_context.ExportKeyingMaterial(AdbTlsClient.ExportedKeyLabel, [], AdbTlsClient.ExportedKeySize);
        }
    }

    private static bool SameKey(RSAParameters a, RSA b) => a.Modulus!.AsSpan().SequenceEqual(b.ExportParameters(false).Modulus);

    /// <summary>Eşleme penceresi: TLS, SPAKE2 (bob), şifreli eş bilgisi. Öğrendiği açık anahtar satırını döner.</summary>
    private static (int Port, Task<string?> Learned) PairingServer(string code, RSA tvKey)
    {
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        var port = ((IPEndPoint)listener.LocalEndpoint).Port;
        var learned = Task.Run(async () =>
        {
            try
            {
                using var client = await listener.AcceptTcpClientAsync();
                var server = new FakeTlsServer(tvKey, _ => true);
                var protocol = new TlsServerProtocol(client.GetStream());
                protocol.Accept(server);
                var tls = protocol.Stream;
                var bob = new Spake2(alice: false, [.. Encoding.ASCII.GetBytes(code), .. server.Exported!]);
                var theirs = AdbPairing.ReadPacket(tls, AdbPairing.Spake2Message);
                AdbPairing.WritePacket(tls, AdbPairing.Spake2Message, bob.Message);
                using var cipher = new AdbPairing.PairingCipher(bob.Finish(theirs)!);
                var info = cipher.Decrypt(AdbPairing.ReadPacket(tls, AdbPairing.PeerInfoMessage));
                if (info is null)
                {
                    // Gerçek adbd yanlış kodda bağlantıyı kapatır.
                    protocol.Close();
                    return null;
                }
                Assert.Equal(AdbPairing.PeerInfoSize, info.Length);
                Assert.Equal(0, info[0]); // ADB_RSA_PUB_KEY
                var end = Array.IndexOf(info, (byte)0, 1);
                var line = Encoding.ASCII.GetString(info, 1, end - 1);
                var mine = new byte[AdbPairing.PeerInfoSize];
                mine[0] = 1; // ADB_DEVICE_GUID
                Encoding.ASCII.GetBytes("adb-TCL65C8L-x").CopyTo(mine, 1);
                AdbPairing.WritePacket(tls, AdbPairing.PeerInfoMessage, cipher.Encrypt(mine));
                protocol.Close();
                return line;
            }
            finally
            {
                listener.Stop();
            }
        });
        return (port, learned);
    }

    [Fact]
    public async Task PairingWithTheRightCodeTeachesTheTvOurKey()
    {
        using var key = RSA.Create(2048);
        using var tvKey = RSA.Create(2048);
        var (port, learned) = PairingServer("482913", tvKey);
        await AdbPairing.PairAsync("127.0.0.1", port, "482 913", key);
        Assert.Equal(AdbConnection.PublicKeyString(key), await learned);
    }

    /// <summary>
    /// Google'ın gerçek adb aracı (BoringSSL'li <c>adb pair</c>) bizim eşleme sunucumuzla (TV rolü: SPAKE2 bob, TLS 1.3,
    /// AES-128-GCM, PeerInfo) eşleşir: protokol adb'ninkiyle birebir uyumlu. Yalnız COUCHSUBS_ADB adb'nin yolunu verirse
    /// çalışır (CI'de adb yok); yoksa hiçbir şey yapmadan geçer.
    /// </summary>
    [Fact]
    public async Task RealAdbPairsWithOurPairingServer()
    {
        if (Environment.GetEnvironmentVariable("COUCHSUBS_ADB") is not { Length: > 0 } adb || !File.Exists(adb)) return;
        using var tvKey = RSA.Create(2048);
        var (port, learned) = PairingServer("482913", tvKey);
        using var process = System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(adb, ["pair", $"127.0.0.1:{port}", "482913"])
        {
            RedirectStandardOutput = true,
            RedirectStandardError = true,
        })!;
        var output = await process.StandardOutput.ReadToEndAsync() + await process.StandardError.ReadToEndAsync();
        await process.WaitForExitAsync();
        Assert.Contains("Successfully paired", output);
        var line = await learned;
        Assert.NotNull(line);
        // adb'nin gönderdiği satır: Android biçimindeki RSA anahtarının base64'ü (524 bayt) ve "kullanıcı@bilgisayar".
        Assert.Equal(524, Convert.FromBase64String(line!.Split(' ')[0]).Length);
    }

    [Fact]
    public async Task PairingWithAWrongCodeFails()
    {
        using var key = RSA.Create(2048);
        using var tvKey = RSA.Create(2048);
        var (port, learned) = PairingServer("482913", tvKey);
        var error = await Assert.ThrowsAsync<AndroidInstallException>(() => AdbPairing.PairAsync("127.0.0.1", port, "111111", key));
        Assert.Equal(AndroidInstallError.PairingFailed, error.Error);
        Assert.Null(await learned);
    }

    [Fact]
    public async Task ClosedPairingPortIsUnreachable()
    {
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        var port = ((IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        using var key = RSA.Create(2048);
        var error = await Assert.ThrowsAsync<AndroidInstallException>(() => AdbPairing.PairAsync("127.0.0.1", port, "123456", key));
        Assert.Equal(AndroidInstallError.Unreachable, error.Error);
    }

    /// <summary>
    /// Kablosuz hata ayıklamanın bağlantı portu: CNXN'e STLS ile yanıt verir, TLS 1.3'te istemci sertifikasının anahtarını
    /// eşlenmiş anahtarla karşılaştırır, sonra kimlik doğrulama sormadan CNXN gönderir ve hizmetleri yanıtlar. Kurulum birkaç
    /// bağlantı açar; hepsi sırayla kabul edilir.
    /// </summary>
    private sealed class TlsAdbd : IDisposable
    {
        private readonly TcpListener listener = new(IPAddress.Loopback, 0);
        private readonly RSA paired;
        private readonly Func<string, string> reply;
        private readonly RSA tvKey = RSA.Create(2048);
        private readonly List<string> services = [];
        private int rejected;

        public TlsAdbd(RSA paired, Func<string, string> reply)
        {
            this.paired = paired;
            this.reply = reply;
            listener.Start();
            _ = Task.Run(AcceptAsync);
        }

        public int Port => ((IPEndPoint)listener.LocalEndpoint).Port;
        public List<string> Services { get { lock (services) return [.. services]; } }
        public int Rejected => Volatile.Read(ref rejected);

        private async Task AcceptAsync()
        {
            while (true)
            {
                TcpClient client;
                try { client = await listener.AcceptTcpClientAsync(); }
                catch (Exception error) when (error is SocketException or ObjectDisposedException) { return; }
                _ = Task.Run(() => Serve(client));
            }
        }

        private void Serve(TcpClient client)
        {
            using var _ = client;
            try
            {
                var network = client.GetStream();
                var cnxn = AdbConnection.ReadPacketAsync(network, default).GetAwaiter().GetResult();
                Assert.Equal(AdbConnection.Cnxn, cnxn.Command);
                network.Write(AdbConnection.Encode(AdbConnection.Stls, AdbConnection.StlsVersion, 0, []));
                var stls = AdbConnection.ReadPacketAsync(network, default).GetAwaiter().GetResult();
                Assert.Equal(AdbConnection.Stls, stls.Command);
                var protocol = new TlsServerProtocol(network);
                try
                {
                    protocol.Accept(new FakeTlsServer(tvKey, k => SameKey(k, paired)));
                }
                catch (TlsFatalAlert)
                {
                    Interlocked.Increment(ref rejected);
                    return;
                }
                var stream = protocol.Stream;
                stream.Write(AdbConnection.Encode(AdbConnection.Cnxn, AdbConnection.Version, 4096, "device::ro.product.name=tv;\0"u8));
                while (true)
                {
                    var packet = AdbConnection.ReadPacketAsync(stream, default).GetAwaiter().GetResult();
                    switch (packet.Command)
                    {
                        case AdbConnection.Open:
                            var service = Encoding.UTF8.GetString(packet.Data).TrimEnd('\0');
                            lock (services) services.Add(service);
                            stream.Write(AdbConnection.Encode(AdbConnection.Okay, 99, packet.Arg0, []));
                            // Kurulumda APK akıtılır: veri bitene kadar her parça onaylanır, sonra yanıt.
                            if (service.StartsWith("exec:cmd package install", StringComparison.Ordinal))
                            {
                                var size = long.Parse(service.Split(' ').Last());
                                long received = 0;
                                while (received < size)
                                {
                                    var data = AdbConnection.ReadPacketAsync(stream, default).GetAwaiter().GetResult();
                                    if (data.Command != AdbConnection.Wrte) continue;
                                    received += data.Data.Length;
                                    stream.Write(AdbConnection.Encode(AdbConnection.Okay, 99, packet.Arg0, []));
                                }
                            }
                            var text = reply(service);
                            if (text.Length > 0) stream.Write(AdbConnection.Encode(AdbConnection.Wrte, 99, packet.Arg0, Encoding.UTF8.GetBytes(text)));
                            stream.Write(AdbConnection.Encode(AdbConnection.Clse, 99, packet.Arg0, []));
                            break;
                    }
                }
            }
            catch (Exception error) when (error is EndOfStreamException or IOException or ObjectDisposedException) { }
        }

        public void Dispose()
        {
            listener.Stop();
            tvKey.Dispose();
        }
    }

    [Fact]
    public async Task PairedComputerConnectsOverTlsWithoutAskingOnTheTv()
    {
        using var key = RSA.Create(2048);
        using var tv = new TlsAdbd(key, _ => "versionName=0.9.129\n");
        var asked = false;
        await using (var adb = await AdbConnection.ConnectAsync("127.0.0.1", tv.Port, key, () => asked = true))
        {
            Assert.True(adb.Secure);
            Assert.Contains("0.9.129", await adb.RunAsync("shell:dumpsys package com.couchsubs.tv"));
        }
        Assert.False(asked);
        Assert.Equal(["shell:dumpsys package com.couchsubs.tv"], tv.Services);
    }

    [Fact]
    public async Task UnpairedComputerIsToldToPairFirst()
    {
        using var key = RSA.Create(2048);
        using var other = RSA.Create(2048);
        using var tv = new TlsAdbd(other, _ => "");
        var error = await Assert.ThrowsAsync<AndroidInstallException>(() => AdbConnection.ConnectAsync("127.0.0.1", tv.Port, key));
        Assert.Equal(AndroidInstallError.NotPaired, error.Error);
        Assert.Empty(tv.Services);
    }

    /// <summary>
    /// Mac'e gömülen yardımcının yayın (Native AOT) derlemesi de eşleşip TLS'le kurar: BouncyCastle'ın TLS 1.3'ü kırpılmış
    /// derlemede çalışıyor, kod ortam değişkeninden okunuyor ve günlüğe yazılmıyor. Yalnız COUCHSUBS_TV_HELPER yardımcının
    /// yolunu verirse çalışır (scripts/build-tv-helper.sh); yoksa hiçbir şey yapmadan geçer.
    /// </summary>
    [Fact]
    public async Task ReleaseHelperPairsAndInstallsOverTls()
    {
        if (Environment.GetEnvironmentVariable("COUCHSUBS_TV_HELPER") is not { Length: > 0 } helper || !File.Exists(helper)) return;
        var directory = Directory.CreateTempSubdirectory("couchsubs-adb").FullName;
        try
        {
            var apk = Path.Combine(directory, "tv.apk");
            await File.WriteAllBytesAsync(apk, new byte[10_000]);
            var logFile = Path.Combine(directory, "tvinstall.log");
            using var tvKey = RSA.Create(2048);
            var (pairPort, learned) = PairingServer("135790", tvKey);
            using var key = AndroidTvInstaller.LoadOrCreateKey(directory);
            using var tv = new TlsAdbd(key, service => service.StartsWith("exec:cmd package install", StringComparison.Ordinal) ? "Success\n" : "");
            var start = new System.Diagnostics.ProcessStartInfo(helper, ["android-install", "--host", "127.0.0.1", "--package", apk,
                "--version", "0.9.129", "--key-dir", directory, "--log", logFile, "--port", tv.Port.ToString(), "--pair-port", pairPort.ToString()])
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
            };
            start.Environment["COUCHSUBS_ADB_PAIR_CODE"] = "135790";
            using var process = System.Diagnostics.Process.Start(start)!;
            var output = await process.StandardOutput.ReadToEndAsync();
            await process.WaitForExitAsync();
            Assert.Contains("\"event\":\"done\"", output);
            Assert.Equal(AdbConnection.PublicKeyString(key), await learned);
            Assert.Contains(tv.Services, s => s.StartsWith("exec:cmd package install", StringComparison.Ordinal));
            var log = await File.ReadAllTextAsync(logFile);
            Assert.Contains("Eşleme tamam", log);
            Assert.DoesNotContain("135790", log + output);
        }
        finally
        {
            Directory.Delete(directory, recursive: true);
        }
    }

    /// <summary>Kurulum: önce eşleme penceresinde eşlenir, sonra bağlantı portunda TLS'le kurar; port hatırlanır.</summary>
    [Fact]
    public async Task WirelessInstallPairsOnceThenInstallsAndRemembersThePort()
    {
        var directory = Directory.CreateTempSubdirectory("couchsubs-adb").FullName;
        var apk = Path.Combine(directory, "tv.apk");
        await File.WriteAllBytesAsync(apk, new byte[10_000]);
        try
        {
            using var tvKey = RSA.Create(2048);
            var (pairPort, learned) = PairingServer("246810", tvKey);
            using (var key = AndroidTvInstaller.LoadOrCreateKey(directory))
            {
                // Eşleme penceresindeki anahtar: kurulumun bağlantı portunda sunduğu sertifika bununla aynı olmalı.
                using var tv = new TlsAdbd(key, service => service.StartsWith("exec:cmd package install", StringComparison.Ordinal)
                    ? "Success\n" : "");
                var port = tv.Port;
                var log = new List<string>();
                var installer = new AndroidTvInstaller("127.0.0.1", directory, port) { Pairing = new AdbPairingCode(pairPort, "246810") };
                var (version, installed) = await AndroidTvApp.EnsureInstalledAsync(installer, "127.0.0.1", directory, apk, "0.9.129",
                    openIfInstalled: false, null, log.Add, lane: new TvLane());
                Assert.True(installed);
                Assert.Equal("0.9.129", version);
                Assert.Equal(AdbConnection.PublicKeyString(key), await learned);
                Assert.Contains("Eşleme tamam", string.Join("\n", log));
                Assert.DoesNotContain("246810", string.Join("\n", log));
                Assert.Contains(tv.Services, s => s.StartsWith("exec:cmd package install", StringComparison.Ordinal));
                Assert.Equal(0, tv.Rejected);
                Assert.Equal(port, AdbWireless.RememberedPort(directory, "127.0.0.1"));
            }
        }
        finally
        {
            Directory.Delete(directory, recursive: true);
        }
    }
}

/// <summary>
/// SPAKE2 bilinen sonuç (şifre "482913", alice rastgeleliği i → 1+7i, bob'unki 2+7i, 64 bayt). Android
/// (AndroidTvTest.spake2KnownAnswerIsTheSameOnEveryPlatform) ve iPhone (AdbPairingTests) testleriyle aynı değerler.
/// </summary>
internal static class Spake2Vector
{
    public const string AliceMessage = "d1ed638cd9b0bfb8b1dc1fa61c4d47183db47b412df512c3468ddf7833a0f390";
    public const string BobMessage = "0155228786f88ac174f992f7371b1192cf4791e1e4c0c96c7c254a6bc7218455";
    public const string Key = "7aca324d91796bc054ae97f5d3aa697cde6d68f398a0e856e71fb1ef7f75edf4ae9a96d7a59bf8c389f64f86dd0b86ec09ca452feba2691c9e37c48fd9384fc2";
}
