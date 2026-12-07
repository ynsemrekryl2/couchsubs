// SPDX-License-Identifier: AGPL-3.0-only

using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using CouchSubs.Shell;

namespace CouchSubs.Linux;

/// <summary>
/// Uygulamanın kalıcı klasörü. <c>COUCHSUBS_DATA</c> verilmişse orası (Docker'da /data), yoksa
/// <c>~/.local/share/CouchSubs</c>.
/// </summary>
public static class AppPaths
{
    public static string Data { get; } = Environment.GetEnvironmentVariable("COUCHSUBS_DATA") is { Length: > 0 } custom
        ? custom
        : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "CouchSubs");

    public static string Models { get; } = Path.Combine(Data, "models");

    public static string Folder(string name) => Path.Combine(Data, name);
}

/// <summary>
/// Hesap kimliği, PS5 anahtarları ve TV anahtarı. Linux'ta Windows'un DPAPI'sinin karşılığı her kurulumda yoktur
/// (ekransız sunucuda anahtarlık çalışmaz); dosya yalnız sahibinin okuyabileceği izinle (0600) tutulur.
/// </summary>
public sealed class FileAppStore(string path) : IAppStore
{
    private readonly object gate = new();

    public static FileAppStore Default { get; } = new(Path.Combine(AppPaths.Data, "secure.json"));

    public void Save<T>(string key, T value)
    {
        lock (gate)
        {
            var all = ReadAll();
            all[key] = JsonSerializer.SerializeToNode(value);
            WriteAll(all);
        }
    }

    public T? Load<T>(string key)
    {
        lock (gate)
        {
            var node = ReadAll()[key];
            if (node is null) return default;
            try { return node.Deserialize<T>(); } catch (JsonException) { return default; }
        }
    }

    public void Remove(string key)
    {
        lock (gate)
        {
            var all = ReadAll();
            if (all.Remove(key)) WriteAll(all);
        }
    }

    private JsonObject ReadAll()
    {
        if (!File.Exists(path)) return [];
        try { return JsonNode.Parse(File.ReadAllText(path)) as JsonObject ?? []; }
        catch (Exception error) when (error is JsonException or IOException or UnauthorizedAccessException) { return []; }
    }

    private void WriteAll(JsonObject all)
    {
        if (Path.GetDirectoryName(path) is { Length: > 0 } directory) Directory.CreateDirectory(directory);
        var temporary = path + ".tmp";
        // Sırrı içeren geçici dosya da daha en baştan yalnızca 0600 izniyle oluşturulur; File.Move öncesi pencere bırakılmaz.
        if (File.Exists(temporary)) File.Delete(temporary);
        var options = new FileStreamOptions
        {
            Mode = FileMode.CreateNew,
            Access = FileAccess.Write,
            Share = FileShare.None,
        };
        if (!OperatingSystem.IsWindows())
            options.UnixCreateMode = UnixFileMode.UserRead | UnixFileMode.UserWrite;
        using (var writer = new StreamWriter(temporary, new UTF8Encoding(false), options))
            writer.Write(all.ToJsonString());
        File.Move(temporary, path, overwrite: true);
    }
}

/// <summary>
/// Sıradan ayarlar: veri klasöründe settings.json. Atomik kayıt, .bak yedeği, bozuk dosyayı yana alma ve tanınmayan
/// değerde alan bazlı varsayılan Windows ile ortaktır (<see cref="SettingsFile"/>; #1598).
/// </summary>
public sealed class FileSettingsStore : ISettingsStore
{
    private readonly SettingsFile file = new(Path.Combine(AppPaths.Data, "settings.json"), line =>
    {
        Console.Error.WriteLine(line);
        CouchSubs.Core.SubtitleLog.Write(line);
    });

    public UserSettings Load() => file.Load();

    public void Save(UserSettings settings) => file.Save(settings);
}

/// <summary>Sunucu uykuya geçmez; yapılacak bir şey yok.</summary>
public sealed class NoSleepGuard : ISleepGuard
{
    public void Begin(bool keepDisplayOn) { }
    public void End() { }
}
