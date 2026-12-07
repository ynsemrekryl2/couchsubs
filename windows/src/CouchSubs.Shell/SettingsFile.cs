// SPDX-License-Identifier: AGPL-3.0-only

using System.Globalization;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace CouchSubs.Shell;

/// <summary>
/// Ayar dosyasını (settings.json) güvenle okur ve yazar (#1598 "ayarlarım sürekli sıfırlanıyor"):
/// <list type="bullet">
/// <item>Kayıt atomiktir: önce aynı klasördeki geçici dosyaya yazılıp diske indirilir, sonra asıl dosyanın yerine geçer.
/// Kayıt sırasında çökme ya da elektrik kesilmesi asıl dosyayı yarım bırakmaz. Bir önceki iyi dosya <c>.bak</c> olarak
/// kalır.</item>
/// <item>Dosya kilitliyse (antivirüs, eşitleme) okuma kısa aralarla yeniden denenir.</item>
/// <item>Dosya bozuksa <c>.bak</c>'tan okunur; o da yoksa varsayılanla başlanır. Bozuk ya da okunamayan dosya silinmez,
/// üstüne yazılmadan önce <c>settings.bozuk-&lt;tarih&gt;.json</c> olarak yana alınır.</item>
/// <item>Tanınmayan tek bir değer (yeni sürümün yazdığı bir motor adı gibi) bütün dosyayı geçersiz kılmaz: o alan
/// varsayılana döner, öbürleri korunur (<see cref="TolerantSettings"/>).</item>
/// </list>
/// Durum değişiklikleri <c>log</c>'a yazılır (günlükte "Ayarlar okunamadı, yedekten yüklendi" gibi).
/// </summary>
public sealed class SettingsFile(string path, Action<string>? log = null)
{
    internal const int ReadAttempts = 5;
    internal static TimeSpan ReadRetryDelay = TimeSpan.FromMilliseconds(150);

    /// <summary>
    /// Başarısız okumadan sonra (deneme sırası verilir) bir sonraki denemeden önce çağrılır; varsayılanı
    /// <see cref="ReadRetryDelay"/> kadar bekler. Testler burada kilidi bırakır: zamanlayıcıyla bırakılan kilit CI'de iş
    /// parçacığı havuzu tıkanınca bütün denemeler bitene dek bırakılmıyor, test rastgele düşüyordu.
    /// </summary>
    internal Action<int> BeforeRetry { get; init; } = _ => Thread.Sleep(ReadRetryDelay);

    private readonly object gate = new();
    /// <summary>Asıl dosya okunup çözülebildi ya da bu süreç ona yazdı: yerine geçerken .bak olmaya layık.</summary>
    private bool mainIsGood;
    /// <summary>Asıl dosya var ama okunamadı ya da bozuk; üstüne yazmadan önce yana alınmalı.</summary>
    private bool preserveBeforeOverwrite;

    public string FilePath => path;
    public string BackupPath => path + ".bak";
    private string TempPath => path + ".tmp";

    public UserSettings Load()
    {
        lock (gate)
        {
            mainIsGood = false;
            preserveBeforeOverwrite = false;
            string text;
            try
            {
                text = ReadWithRetry(path);
            }
            catch (Exception error) when (error is FileNotFoundException or DirectoryNotFoundException)
            {
                // İlk açılış (ya da dosya yok): varsayılan, yedekten kurtarma denenir.
                return FromBackup("ayar dosyası yok", quietWithoutBackup: true) ?? Defaults();
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                // Kilitli kaldı: dosya yerinde ve büyük olasılıkla sağlam; üstüne körlemesine yazılmamalı.
                preserveBeforeOverwrite = true;
                return FromBackup($"ayar dosyası açılamadı ({error.GetType().Name}: {error.Message})") ?? Defaults();
            }

            try
            {
                var settings = TolerantSettings.Load(text, out var dropped);
                mainIsGood = true;
                if (dropped.Count > 0)
                    Log($"Ayarlar: tanınmayan değerler varsayılana döndü, öbür ayarlar korundu: {string.Join(", ", dropped)}");
                return settings;
            }
            catch (JsonException error)
            {
                var kept = PreserveCorrupt();
                preserveBeforeOverwrite = kept is null;
                return FromBackup($"ayar dosyası bozuk ({error.Message}){(kept is null ? "" : $"; {Path.GetFileName(kept)} olarak saklandı")}")
                    ?? Defaults();
            }
        }
    }

    /// <summary>
    /// Ayarları atomik yazar. Dosya o an yazılamıyorsa (kilitli) istisna fırlatır; çağıran ayarı bellekte tutup sonraki
    /// kayıtta yeniden dener.
    /// </summary>
    /// <exception cref="IOException">Yazılamadı.</exception>
    /// <exception cref="UnauthorizedAccessException">Yazma izni yok.</exception>
    public void Save(UserSettings settings)
    {
        lock (gate)
        {
            var folder = Path.GetDirectoryName(Path.GetFullPath(path));
            if (!string.IsNullOrEmpty(folder)) Directory.CreateDirectory(folder);
            if (preserveBeforeOverwrite && File.Exists(path))
            {
                // Okunamamış asıl dosya varsayılanlarla ezilmez: önce yana alınır; alınamazsa (hâlâ kilitli) kayıt
                // bu sefer yapılmaz.
                if (PreserveCorrupt() is null)
                    throw new IOException("Okunamayan ayar dosyası yedeklenemedi; üstüne yazılmadı");
            }
            preserveBeforeOverwrite = false;

            var bytes = new UTF8Encoding(false).GetBytes(JsonSerializer.Serialize(settings));
            using (var stream = new FileStream(TempPath, FileMode.Create, FileAccess.Write, FileShare.None))
            {
                stream.Write(bytes);
                stream.Flush(flushToDisk: true);
            }
            try
            {
                if (mainIsGood && File.Exists(path))
                {
                    try
                    {
                        File.Replace(TempPath, path, BackupPath, ignoreMetadataErrors: true);
                    }
                    catch (Exception error) when (error is IOException or PlatformNotSupportedException)
                    {
                        // Bazı dosya sistemlerinde Replace yok; yedek kopyalanıp yer değiştirilir.
                        File.Copy(path, BackupPath, overwrite: true);
                        File.Move(TempPath, path, overwrite: true);
                    }
                }
                else
                {
                    File.Move(TempPath, path, overwrite: true);
                }
                mainIsGood = true;
            }
            catch
            {
                try { File.Delete(TempPath); } catch (Exception error) when (error is IOException or UnauthorizedAccessException) { }
                throw;
            }
        }
    }

    private string ReadWithRetry(string file)
    {
        for (var attempt = 1; ; attempt++)
        {
            try
            {
                return File.ReadAllText(file);
            }
            catch (IOException error) when (error is not FileNotFoundException and not DirectoryNotFoundException
                                            && attempt < ReadAttempts)
            {
                BeforeRetry(attempt);
            }
        }
    }

    private UserSettings? FromBackup(string reason, bool quietWithoutBackup = false)
    {
        if (!File.Exists(BackupPath))
        {
            if (!quietWithoutBackup) Log($"Ayarlar okunamadı, yedek yok, varsayılanla başlandı: {reason}");
            return null;
        }
        try
        {
            var settings = TolerantSettings.Load(ReadWithRetry(BackupPath), out _);
            Log($"Ayarlar okunamadı, yedekten yüklendi: {reason}");
            return settings;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException or JsonException)
        {
            Log($"Ayarlar okunamadı, yedek de okunamadı ({error.Message}), varsayılanla başlandı: {reason}");
            return null;
        }
    }

    private static UserSettings Defaults() => new();

    /// <summary>Asıl dosyayı <c>settings.bozuk-&lt;tarih&gt;.json</c> olarak kopyalar; kopyalanamazsa null.</summary>
    private string? PreserveCorrupt()
    {
        var folder = Path.GetDirectoryName(Path.GetFullPath(path)) ?? ".";
        var stem = Path.GetFileNameWithoutExtension(path);
        var stamp = DateTime.Now.ToString("yyyyMMdd-HHmmss", CultureInfo.InvariantCulture);
        var target = Path.Combine(folder, $"{stem}.bozuk-{stamp}.json");
        for (var n = 2; File.Exists(target); n++) target = Path.Combine(folder, $"{stem}.bozuk-{stamp}-{n}.json");
        try
        {
            File.Copy(path, target);
            return target;
        }
        catch (Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    private void Log(string line)
    {
        try { log?.Invoke(line); } catch (Exception) { /* günlük yazılamasa da ayar yüklenir */ }
    }
}

/// <summary>
/// Ayar metnini alan alan hoşgörüyle çözer: System.Text.Json tek bir tanınmayan değerde (bilinmeyen enum adı, yanlış
/// türde değer) bütün nesneyi reddeder. Hatanın yolu (<see cref="JsonException.Path"/>) bulunur, o alan çıkarılıp (ya da
/// listedeki o öğe atlanıp) yeniden denenir; çıkarılan alan varsayılanla açılır.
/// </summary>
public static class TolerantSettings
{
    private const int MaxDrops = 64;

    /// <exception cref="JsonException">Metin JSON değilse ya da hata bir alana indirgenemiyorsa.</exception>
    public static UserSettings Load(string json, out IReadOnlyList<string> dropped)
    {
        var removed = new List<string>();
        dropped = removed;
        if (JsonNode.Parse(json) is not JsonObject root) return new UserSettings();
        var order = ExtraAreaMigration.UpgradeAll(root);
        while (true)
        {
            try
            {
                return ExtraAreaMigration.Finish(root.Deserialize<UserSettings>() ?? new UserSettings(), order);
            }
            catch (JsonException error) when (removed.Count < MaxDrops && error.Path is { Length: > 2 } at && Remove(root, at))
            {
                removed.Add(at[2..]);
            }
        }
    }

    /// <summary>
    /// JSON yolundaki ("$.Style.NameColorMode", "$.Hotkeys[2].Action", "$['Ad']") düğümü siler. Yaprağın sahibi bir
    /// listenin öğesiyse öğenin tamamı atlanır (yarım bir kısayol başka bir işe bağlanmasın); değilse yalnız alan
    /// çıkar. Silinecek düğüm bulunamazsa false.
    /// </summary>
    internal static bool Remove(JsonObject root, string jsonPath)
    {
        if (Segments(jsonPath) is not { Count: > 0 } segments) return false;
        // Son adımın sahibine kadar inilir; yoldaki her kap (nesne ya da liste) var olmalı.
        var containers = new List<JsonNode> { root };
        for (var k = 0; k < segments.Count - 1; k++)
        {
            JsonNode? next = (containers[^1], segments[k]) switch
            {
                (JsonObject obj, string name) => obj[name],
                (JsonArray array, int index) when index < array.Count => array[index],
                _ => null,
            };
            if (next is null) return false;
            containers.Add(next);
        }
        var owner = containers[^1];
        // Sahibi liste öğesiyse öğeyi at.
        if (owner is JsonObject && containers.Count >= 2 && containers[^2] is JsonArray list && segments[^2] is int element)
        {
            list.RemoveAt(element);
            return true;
        }
        return (owner, segments[^1]) switch
        {
            (JsonObject obj, string name) => obj.Remove(name),
            (JsonArray array, int index) => RemoveAt(array, index),
            _ => false,
        };
    }

    private static bool RemoveAt(JsonArray array, int index)
    {
        if (index >= array.Count) return false;
        array.RemoveAt(index);
        return true;
    }

    /// <summary>"$.A.B[2]['c d']" → ["A", "B", 2, "c d"]; çözülemezse null.</summary>
    public static List<object>? Segments(string jsonPath)
    {
        if (!jsonPath.StartsWith('$')) return null;
        var segments = new List<object>();
        var i = 1;
        while (i < jsonPath.Length)
        {
            if (jsonPath[i] == '.')
            {
                var end = i + 1;
                while (end < jsonPath.Length && jsonPath[end] is not '.' and not '[') end++;
                if (end == i + 1) return null;
                segments.Add(jsonPath[(i + 1)..end]);
                i = end;
            }
            else if (jsonPath.AsSpan(i).StartsWith("['"))
            {
                var end = jsonPath.IndexOf("']", i + 2, StringComparison.Ordinal);
                if (end < 0) return null;
                segments.Add(jsonPath[(i + 2)..end]);
                i = end + 2;
            }
            else if (jsonPath[i] == '[')
            {
                var end = jsonPath.IndexOf(']', i);
                if (end < 0 || !int.TryParse(jsonPath[(i + 1)..end], NumberStyles.None, CultureInfo.InvariantCulture, out var index))
                    return null;
                segments.Add(index);
                i = end + 1;
            }
            else return null;
        }
        return segments;
    }
}
