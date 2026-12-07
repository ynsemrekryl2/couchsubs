// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.RegularExpressions;

namespace CouchSubs.Shell;

/// <summary>
/// Windows yazı tanıma (OCR) paketini kuracak PowerShell komutu. Ayar dosyasından gelen dil kodu yükseltilmiş
/// kabuğa girmeden önce sıkı ASCII BCP-47 biçimiyle doğrulanır.
/// </summary>
public static partial class OcrCapability
{
    private const int MaxLanguageLength = 32;

    [GeneratedRegex(@"^[A-Za-z]{2,3}(?:-[A-Za-z0-9]{1,8})*$")]
    private static partial Regex TagPattern();

    public static string? InstallScript(string? language)
    {
        if (string.IsNullOrWhiteSpace(language)) return null;
        var trimmed = language.Trim();
        if (trimmed.Length is < 2 or > MaxLanguageLength || !TagPattern().IsMatch(trimmed)) return null;
        return $"Get-WindowsCapability -Online | Where-Object {{ $_.Name -like 'Language.OCR~~~{trimmed}-*' -and $_.State -ne 'Installed' }} | Select-Object -First 1 | Add-WindowsCapability -Online";
    }
}
