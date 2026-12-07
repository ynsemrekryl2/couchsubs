// SPDX-License-Identifier: AGPL-3.0-only
// Giriş akışı Apps2Samsung'dan (MIT, Patrick Stel) uyarlandı: https://github.com/Jellyfin2Samsung/Samsung-Jellyfin-Installer

using System.Globalization;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace CouchSubs.TvInstall.Samsung;

/// <summary>Samsung hesabıyla girişten dönen bilgiler; sertifika istemek için gerekir.</summary>
public sealed record SamsungAccount(string AccessToken, string UserId, string Email);

/// <summary>
/// Samsung hesabıyla giriş. Sayfa tarayıcıda açılır; Samsung'un SignInGate sayfası jetonu bu bilgisayardaki
/// küçük bir dinleyiciye POST eder. Tizen Studio'nun sertifika eklentisi de aynı yolu kullanır.
/// </summary>
public static class SamsungLogin
{
    private const string SignInGate = "https://account.samsung.com/accounts/be1dce529476c1a6d407c4c7578c31bd/signInGate";
    private const string ClientId = "v285zxnl3h";
    private const string State = "accountcheckdogeneratedstatetext";
    public const int CallbackPort = 4794;
    internal const int MaxRequestBytes = 1024 * 1024;
    private const string CallbackPath = "/signin/callback";

    public static string AuthorizeUrl =>
        $"{SignInGate}?locale=&clientId={ClientId}" +
        $"&redirect_uri={Uri.EscapeDataString($"http://localhost:{CallbackPort}{CallbackPath}")}" +
        $"&state={State}&tokenType=TOKEN";

    /// <summary>Dinleyiciyi açar, <paramref name="openBrowser"/> ile sayfayı açtırır ve girişi bekler.
    /// <paramref name="loopbackOnly"/>: tarayıcı aynı bilgisayardaysa (Windows, Mac) yalnız 127.0.0.1 ve ::1 dinlenir.
    /// Linux sunucusunda panel başka bir cihazdan açıldığı için eski davranış (tüm arayüzler) korunur.</summary>
    public static Task<SamsungAccount> SignInAsync(Action<string> openBrowser, TimeSpan timeout,
        CancellationToken cancellationToken = default, bool loopbackOnly = true) =>
        SignInAsync((url, _) => openBrowser(url), timeout, cancellationToken, loopbackOnly);

    internal static async Task<SamsungAccount> SignInAsync(Action<string, IReadOnlyList<EndPoint>> onListening, TimeSpan timeout,
        CancellationToken cancellationToken = default, bool loopbackOnly = true)
    {
        var listeners = loopbackOnly ? StartListeners() : StartAnyListener();
        using var limit = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        limit.CancelAfter(timeout);
        // Samsung geri döndü ama jeton yoksa (ör. hesap doğrulanmamış) zaman aşımında bu da söylenir.
        string? rejected = null;
        var pending = new List<(TcpListener Listener, Task<TcpClient> Task)>(listeners.Count);
        try
        {
            onListening(AuthorizeUrl, [.. listeners.Select(l => l.LocalEndpoint)]);
            foreach (var listener in listeners)
                pending.Add((listener, listener.AcceptTcpClientAsync(limit.Token).AsTask()));
            while (true)
            {
                var ready = await Task.WhenAny(pending.Select(entry => entry.Task));
                var slot = pending.FindIndex(entry => entry.Task == ready);
                using var client = await ready;
                pending[slot] = (pending[slot].Listener, pending[slot].Listener.AcceptTcpClientAsync(limit.Token).AsTask());
                await using var stream = client.GetStream();
                var (method, path, body) = await ReadRequestAsync(stream, limit.Token);
                var isCallback = method == "POST" && path.StartsWith(CallbackPath, StringComparison.Ordinal);
                var account = isCallback ? ParseCallback(body) : null;
                if (isCallback && account is null) rejected = CallbackProblem(body);
                await RespondAsync(stream, account is not null ? 200 : isCallback ? 400 : 404, account is not null, limit.Token);
                if (account is not null) return account;
            }
        }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new SamsungInstallException(SamsungInstallError.LoginFailed, $"giriş {timeout.TotalMinutes:0} dakika içinde tamamlanmadı" +
                (rejected is null ? "" : $"; Samsung'un geri dönüşünde hesap bilgisi yoktu ({rejected})"));
        }
        finally
        {
            foreach (var listener in listeners) listener.Stop();
            foreach (var entry in pending)
                _ = entry.Task.ContinueWith(task => _ = task.Exception, TaskContinuationOptions.OnlyOnFaulted | TaskContinuationOptions.ExecuteSynchronously);
        }
    }

    /// <summary>Tüm arayüzler (eski davranış; Linux sunucusu). Tarayıcı localhost'u ::1'e çözebilir; iki yığın da dinlenir.</summary>
    private static List<TcpListener> StartAnyListener()
    {
        var listener = new TcpListener(IPAddress.IPv6Any, CallbackPort);
        listener.Server.DualMode = true;
        try { listener.Start(); }
        catch (SocketException error)
        {
            throw new SamsungInstallException(SamsungInstallError.LoginFailed,
                $"giriş dönüşü için localhost:{CallbackPort} açılamadı (başka bir CouchSubs kurulumu açık olabilir): {error.Message}");
        }
        return [listener];
    }

    /// <summary>Yalnız bu bilgisayarın loopback arayüzleri (127.0.0.1 ve destekleniyorsa ::1); LAN'a açılmaz.</summary>
    private static List<TcpListener> StartListeners()
    {
        var listeners = new List<TcpListener>(2);
        var ipv4 = new TcpListener(IPAddress.Loopback, CallbackPort);
        try
        {
            ipv4.Start();
            listeners.Add(ipv4);
        }
        catch (SocketException error)
        {
            throw new SamsungInstallException(SamsungInstallError.LoginFailed,
                $"giriş dönüşü için localhost:{CallbackPort} açılamadı (başka bir CouchSubs kurulumu açık olabilir): {error.Message}");
        }

        if (Socket.OSSupportsIPv6)
        {
            var ipv6 = new TcpListener(IPAddress.IPv6Loopback, CallbackPort);
            try
            {
                ipv6.Start();
                listeners.Add(ipv6);
            }
            catch (SocketException error) when (error.SocketErrorCode is SocketError.AddressFamilyNotSupported or SocketError.AddressNotAvailable)
            {
                // IPv6 devre dışıysa IPv4 loopback yeterli.
            }
            catch (SocketException error)
            {
                foreach (var listener in listeners) listener.Stop();
                throw new SamsungInstallException(SamsungInstallError.LoginFailed,
                    $"giriş dönüşü için localhost:{CallbackPort} açılamadı (başka bir CouchSubs kurulumu açık olabilir): {error.Message}");
            }
        }
        return listeners;
    }

    /// <summary>Gövde: <c>code=&lt;JSON&gt;&amp;state=…</c>. JSON'da access_token, userId ve inputEmailID bulunur.</summary>
    internal static SamsungAccount? ParseCallback(string body)
    {
        string? state = null, code = null;
        foreach (var part in body.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var pair = part.Split('=', 2);
            if (pair.Length != 2) continue;
            if (pair[0] == "state") state = WebUtility.UrlDecode(pair[1]);
            if (pair[0] == "code") code = Uri.UnescapeDataString(pair[1]);
        }
        if (state != State || string.IsNullOrWhiteSpace(code)) return null;
        try
        {
            using var json = JsonDocument.Parse(code);
            var root = json.RootElement;
            string? Text(string name) => root.TryGetProperty(name, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString() : null;
            return Text("access_token") is { Length: > 0 } token && Text("userId") is { Length: > 0 } user
                ? new SamsungAccount(token, user, Text("inputEmailID") ?? "")
                : null;
        }
        catch (JsonException)
        {
            return null;
        }
    }

    /// <summary>Geri dönüşte jeton neden yok: alan adları ve Samsung'un hata alanları (jetonun kendisi yazılmaz).</summary>
    internal static string CallbackProblem(string body)
    {
        var parts = new List<string>();
        foreach (var part in body.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var pair = part.Split('=', 2);
            var name = WebUtility.UrlDecode(pair[0]);
            if (name is "error" or "error_description" or "error_code" or "state") parts.Add($"{name}={WebUtility.UrlDecode(pair.ElementAtOrDefault(1) ?? "")}");
            else parts.Add(name);
        }
        var text = string.Join(", ", parts);
        return text.Length <= 200 ? text : text[..200];
    }

    internal static async Task<(string Method, string Path, string Body)> ReadRequestAsync(Stream stream, CancellationToken cancellationToken)
    {
        var buffer = new byte[16384];
        var received = new MemoryStream();
        int headerEnd;
        while ((headerEnd = IndexOfHeaderEnd(received)) < 0)
        {
            var n = await stream.ReadAsync(buffer, cancellationToken);
            if (n <= 0 || received.Length + n > MaxRequestBytes) return ("", "", "");
            received.Write(buffer, 0, n);
        }
        var bytes = received.ToArray();
        var head = Encoding.ASCII.GetString(bytes, 0, headerEnd);
        var lines = head.Split("\r\n");
        var request = lines[0].Split(' ');
        var length = 0;
        foreach (var line in lines)
        {
            if (!line.StartsWith("Content-Length:", StringComparison.OrdinalIgnoreCase)) continue;
            if (!int.TryParse(line[15..].Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out length)
                || headerEnd + 4L + length > MaxRequestBytes)
                return ("", "", "");
        }
        var initial = Math.Min(bytes.Length - headerEnd - 4, length);
        var body = new MemoryStream(length);
        if (initial > 0) body.Write(bytes, headerEnd + 4, initial);
        while (body.Length < length)
        {
            var remaining = length - (int)body.Length;
            var n = await stream.ReadAsync(buffer.AsMemory(0, Math.Min(buffer.Length, remaining)), cancellationToken);
            if (n <= 0) break;
            body.Write(buffer, 0, n);
        }
        return (request.ElementAtOrDefault(0) ?? "", request.ElementAtOrDefault(1) ?? "", Encoding.UTF8.GetString(body.ToArray()));
    }

    private static int IndexOfHeaderEnd(MemoryStream stream)
    {
        var bytes = stream.GetBuffer();
        for (var i = 0; i + 3 < stream.Length; i++)
            if (bytes[i] == '\r' && bytes[i + 1] == '\n' && bytes[i + 2] == '\r' && bytes[i + 3] == '\n') return i;
        return -1;
    }

    private static async Task RespondAsync(NetworkStream stream, int status, bool signedIn, CancellationToken cancellationToken)
    {
        var page = signedIn
            ? "<!doctype html><meta charset=utf-8><title>CouchSubs</title><body style=\"font-family:system-ui;padding:3em\">" +
              "<h2>Giriş tamam / Signed in</h2><p>Bu sekmeyi kapatıp CouchSubs'a dönebilirsiniz.<br>You can close this tab and return to CouchSubs.</p>"
            : "Not found";
        var reason = status switch { 200 => "OK", 400 => "Bad Request", _ => "Not Found" };
        var body = Encoding.UTF8.GetBytes(page);
        var header = Encoding.ASCII.GetBytes($"HTTP/1.1 {status} {reason}\r\nContent-Type: text/html; charset=utf-8\r\n" +
                                             $"Content-Length: {body.Length}\r\nConnection: close\r\n\r\n");
        await stream.WriteAsync(header, cancellationToken);
        await stream.WriteAsync(body, cancellationToken);
    }
}
