// SPDX-License-Identifier: AGPL-3.0-only

using System.Globalization;
using System.Text.RegularExpressions;

namespace CouchSubs.Core;

/// <summary>
/// Süslü yazı tiplerinde, solan ya da titreyen altyazıda yazı tanıma bazı sözcükleri harf, rakam ve simge
/// karışımı çöpe çevirir ("ou$3e", "waters2aljd"). Bunlar hiçbir dilde sözcük değildir; çevirmen onları
/// olduğu gibi taşır. Sözcük ortasında simge ya da harflerle rakamların iç içe geçtiği parçalar atılır;
/// gerçek bir sözcüğe yapışmış çöp ("waters2aljd") sözcükten ayrılır. "PS5", "R2", "2nd", "100m", "$500"
/// gibi olağan biçimler korunur (Mac'teki OcrNoise ile aynı kurallar).
/// </summary>
public static partial class OcrNoise
{
    private const string Symbols = "$@#%^*_=|\\~<>{}¢£¥§©®°±µ¶¤";

    public static string Clean(string line) => Clean(line, false);

    internal static string Clean(string line, bool keepIdentifiers)
    {
        var kept = new List<string>();
        var tokens = line.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        for (var index = 0; index < tokens.Length; index++)
        {
            var token = tokens[index];
            // Kumanda simgesinin yeri (ButtonIcons.Marker) çöp değildir.
            // Telefonda (keepIdentifiers) tek başına para simgesi mesajın parçasıdır ("$ in your mailbox"; beta.100'de
            // listede "$" düşüyordu).
            if (token[0] == ButtonIcons.Marker || (keepIdentifiers &&
                (GamePhoneText.ContainsIdentifier(token) || GamePhoneText.IsWrittenChatWord(token)
                 || (token.Length == 1 && char.GetUnicodeCategory(token[0]) == System.Globalization.UnicodeCategory.CurrencySymbol))))
            {
                kept.Add(token);
                continue;
            }
            var (lead, core, trail) = Split(token);
            // Konuşmanın başında kesmeyle okunan "'II" "I'll"dır (IsMisreadIll).
            if (trail.Length == 0 && IsMisreadIll(lead, core) && index + 1 < tokens.Length
                && char.IsLower(tokens[index + 1].FirstOrDefault(char.IsLetter))
                && (kept.Count == 0 || ":.?!…".Contains(kept[^1][^1])))
            {
                kept.Add(lead[..^1] + "I'll");
                continue;
            }
            // Tek başına "l" ya da "|" çoğu zaman yanlış okunmuş "I"dır ("l don't know", "|'ll go"); ardından küçük
            // harfle başlayan sözcük yoksa ve token ?/! ile bitmiyorsa altyazı kutusunun kenarı olabilir.
            if (MisreadI(core) is { } pronoun)
            {
                var next = index + 1 < tokens.Length ? tokens[index + 1].FirstOrDefault(char.IsLetter) : '\0';
                var endsQuestionOrExclamation = trail.IndexOfAny(['?', '!']) >= 0;
                if (pronoun != "I" || char.IsLower(next) || endsQuestionOrExclamation) kept.Add(lead + pronoun + trail);
                continue;
            }
            // Yalnız "?!", ".", "," gibi işaretlerden oluşan parça: satır başında ya da cümle bittikten sonra yazı
            // tanımanın uydurmasıdır ("?! Where", "car. ?!"); sözcükten ayrı düşmüşse sözcüğe yapışır ("going ?!").
            if (core.Length == 0 && IsStrayPunctuation(token))
            {
                if (kept.Count > 0 && !".?!…,;:".Contains(kept[^1][^1])) kept[^1] += token;
                continue;
            }
            // Harfsiz, rakamsız ve yalnız simgeden oluşan parça ("_", "~", "=") yazı tanımanın uydurmasıdır: renkli
            // sözcüğün açık zeminde kaybolan harfleri "_" okunuyordu ("Get in the _ eedboat", GitHub #854, GTA 6).
            if (IsSymbolOnly(core))
            {
                if (trail.Length > 0 && kept.Count > 0) kept[^1] += trail;
                continue;
            }
            if (CleanCore(core) is { } fixedCore)
                kept.Add(lead + fixedCore + trail);
            else if (trail.Length > 0 && kept.Count > 0)
                // Atılan çöpün ardındaki noktalama cümleye aittir ("ou$3e," → virgül kalır).
                kept[^1] += trail;
        }
        // Altyazının yanındaki göstergenin sayısı satırın başına yapışıyor ("9? We'll lose", "100. Mac and John").
        // Mesafe işareti de öyle ("23m CESARE: Here!"). Tek başına sayı ve ardından büyük harfle başlayan cümle: sayı atılır.
        if (kept.Count >= 3 && LeadingNumber().IsMatch(kept[0]) && char.IsUpper(kept[1][0])) kept.RemoveAt(0);
        var cleaned = string.Join(' ', kept);
        return keepIdentifiers ? cleaned : WithoutLeadingMark(cleaned);
    }

    /// <summary>Konuşma işaretinin okunuşunda geçen dik çizgi benzeri imler ("II", "ll", "|", "1", "!").</summary>
    private const string Strokes = "Il|1i!¦";
    /// <summary>Konuşma işaretinin okunuşuna yapışan noktalama (";I..", ".1", "I'll").</summary>
    private const string MarkPunctuation = ".,;:'’`";
    /// <summary>Madde ve daire imleri.</summary>
    private const string Bullets = "•·●○◦▪■□►▶◆◇";
    /// <summary>
    /// İşaretin okunuşuna yapışan tire, alt çizgi ve çift tırnak (".1-", "1_•", "lil.--", "Ill..\""; #1443 beta.113).
    /// </summary>
    private const string MarkJunk = "-_\"“”–—";
    /// <summary>
    /// Simgenin okunuşu olan tek küçük harf ("e Please text me...", "j Your c", "b Bucke"; #1443 beta.116). Tek başına
    /// sözcük olan harfler ("a", "o", "y", "u") ve "I"nın okunuşları ("i", "l") yok.
    /// </summary>
    private const string GlyphLetters = "bcdefghjkmnpqrstvwxz";

    /// <summary>
    /// Satır başındaki konuşma işaretinin yazıya dönmüş hali atılır: GTA 6 konuşan kişinin altyazısının soluna çubuk ya da
    /// daire simgesi koyuyor, yazı tanıma onu "II", "ill .1", ";I..", "I'll", "0", "•" okuyordu ("II Let's go."). Bu hali
    /// ayrı çevriliyor, TV'de cümlenin başında "II" görünüyor, aynı replik iki kez çevrilip işaretli ve işaretsiz okunuşu
    /// birbirinin yerine geçiyordu (GitHub #1443). Yalnız satırın başındaki en çok üç parça ve ardından büyük harfle başlayan
    /// cümle (en az bir küçük harfli sözcüğüyle; "II Fast Furious" gibi başlık kalır) varsa atılır. Satır ortasındaki "II"
    /// ("Mafia II") dokunulmaz; tek başına "I" ancak renkli adın okunuşuysa atılır (<see cref="NameMark"/>, #1576); "0"/"O"/"1" ancak cümle noktalamayla bitiyorsa işarettir. Ayrı okunan
    /// işaret parçası cümleye satır birleşince yapışır; altyazı hattı birleşmiş satırda da uygular (Reading.WithoutLeadingMarks).
    /// Mac/iPhone (OcrNoise.withoutLeadingMark) ve Android (OcrNoise.withoutLeadingMark) aynı kuralı uygular.
    /// </summary>
    public static string WithoutLeadingMark(string line)
    {
        var tokens = line.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        // Konuşan adına yapışık açılan parantez ("[Billy: Holy shit."; #1576 beta.121): işaret adın önüne yapışmış.
        if (tokens.Length > 1 && IsBracketedLabel(tokens[0])) return string.Join(' ', [tokens[0][1..], .. tokens[1..]]);
        var marks = tokens.Length >= 3 && tokens[0] == "I" && tokens[1] == "I" ? 2 : 0;
        var digit = false;
        while (marks < 4 && marks < tokens.Length - 1 && (LeadingMark(tokens[marks]) ?? NameMark(tokens, marks)) is { } kind)
        {
            digit |= kind;
            marks++;
        }
        if (marks == 0) return line;
        // "Yr. Y o, what's up": adın kırıntısından sonraki "Y" küçük harfle süren sözcüğün ("Yo") baş harfidir (#1576).
        if (marks > 1 && tokens[marks - 1] == "Y" && char.IsLower(tokens[marks].FirstOrDefault(char.IsLetter))) marks--;
        var rest = tokens[marks..];
        var first = rest[0];
        var letter = first.FirstOrDefault(char.IsLetter);
        if (letter == '\0' || !char.IsUpper(letter) || first.TrimStart('"', '\'', '“', '‘', '(', '[', '¿', '¡')[0] != letter) return line;
        var speaker = first.EndsWith(':');
        if (!speaker && !first.Any(char.IsLower) && first.Count(char.IsLetter) > 1) return line;
        if (rest.Length > 1 && !speaker && !rest.Skip(1).Any(word => word.FirstOrDefault(char.IsLetter) is var c && char.IsLower(c))) return line;
        if (digit && !SubtitleStabilizer.EndsSentence(line)) return line;
        return string.Join(' ', rest);
    }

    /// <summary>Parça konuşma işaretinin okunuşu mu: null değil; true ise rakam ya da daire ("0", "O", "1").</summary>
    private static bool? LeadingMark(string token)
    {
        if (token.All(c => Bullets.Contains(c))) return false;
        if (token is "0" or "O") return true;
        if (token.Length == 1 && GlyphLetters.Contains(token[0])) return false;
        var strokes = new string(token.Where(c => !MarkPunctuation.Contains(c) && !Bullets.Contains(c) && !MarkJunk.Contains(c)).ToArray());
        if (strokes.Length is 0 or > 3 || !strokes.All(c => Strokes.Contains(c))) return null;
        // Tek başına "I" zamirdir; önünde noktalama varsa (";I..") işarettir. Tırnakla başlayan "I" (alıntı) ve tireyle
        // kekeleyen "I-I" zamirdir.
        if (strokes == "I" && (token[0] is 'I' or '"' or '“')) return null;
        if (IsStutter(token)) return null;
        // Tire, alt çizgi, tırnak ya da madde imi yapışmış "1" sayı değil işarettir (".1-", "1_•"): cümle sonu aranmaz.
        var junk = token.Any(c => Bullets.Contains(c) || MarkJunk.Contains(c));
        return !junk && strokes.All(c => c is '1');
    }

    /// <summary>Tireyle kekeleyen zamir ("I-I", "I-I-I,"); "II-I" kekeleme değil işarettir (#1576).</summary>
    private static bool IsStutter(string token)
    {
        var core = token.TrimEnd('.', ',', ';', ':', '!', '?');
        if (core.Length < 3 || core.Length % 2 == 0) return false;
        for (var i = 0; i < core.Length; i++)
            if (i % 2 == 0 ? core[i] != 'I' : core[i] is not ('-' or '–' or '—')) return false;
        return true;
    }

    /// <summary>
    /// Satır başında kendi başına işaret olan kırıntı: tek açılan parantez ("( Niggas..."), noktalamalı simge harfi ("h:",
    /// "f.", "h'", "N'"), tek kapanan parantez ya da kesme (") What the hell", "' Eat my…"), açılan parantezli çizgi
    /// ("(III"), renkli adın "Y" okunuşu ("Y", "(Y.", "yr", <see cref="IsNameRemnant"/>) ya da başka bir işaretten sonra
    /// gelen tire ("I - We can..."). En çok dört parça atılır ("k' ) N' v You a bitch…", #1576 beta.121).
    /// </summary>
    private static bool IsLooseMark(string token, bool afterMark)
    {
        if (token is "(" or "[" or ")" or "]" or "'" or "’") return true;
        if (afterMark && token.Length > 0 && token.All(c => c is '-' or '–' or '—')) return true;
        if (IsNameRemnant(token, afterMark)) return true;
        // Açılan parantezli çizgi ("(III There's…") ve kesmeli büyük simge harfi ("N'"; #1576 beta.121).
        if (token.Length is 3 or 4 && token[0] == '(' && token.Skip(1).All(c => Strokes.Contains(c))) return true;
        if (token.Length == 2 && GlyphLetters.Contains(char.ToLowerInvariant(token[0])) && token[1] is '\'' or '’') return true;
        if (token.Length < 2 || !GlyphLetters.Contains(token[0])) return false;
        return token.Skip(1).All(c => ".,;:'’".Contains(c));
    }

    /// <summary>Büyük harfle başlayıp iki noktayla biten tek sözcüklü ad ("Lucia:", "Bae-Luxe:").</summary>
    private static bool IsBareLabel(string token) =>
        token.Length >= 3 && token[^1] == ':' && char.IsUpper(token[0])
        && token[1..^1].All(c => char.IsLetter(c) || c is '\'' or '’' or '.' or '-') && token[1..^1].Any(char.IsLower);

    /// <summary>Açılan parantez yapışmış konuşan adı ("[Billy:", "(Lucia:"); kapanan parantez yok.</summary>
    private static bool IsBracketedLabel(string token) => token.Length >= 4 && token[0] is '[' or '(' && IsBareLabel(token[1..]);

    /// <summary>
    /// Renkli konuşan adının (Roxy, Bae-Luxe…) "Y", "Y.", "(Y.", "yr", "Yr." okunuşu (#1576 beta.121, GTA 6: "Y Stupid-ass
    /// nigga.", "yr Stupid-ass nigga.", "(Y. He gonna have to…", "h' y Ay, real-ass…"). Küçük "y" yalnız başka bir işaretten
    /// sonra kırıntıdır ("y" İspanyolcada sözcüktür). Ardından küçük harfle süren okuma ("Y o, I got…", "Y up.", "Y ago:")
    /// adın ya da sözcüğün bölünmüş halidir; WithoutLeadingMark onu büyük harf koşuluyla korur. Mac/iPhone
    /// (OcrNoise.isNameRemnant) ve Android (OcrNoise.isNameRemnant) aynı kuralı uygular.
    /// </summary>
    private static bool IsNameRemnant(string token, bool afterMark)
    {
        var core = token.TrimStart('(').TrimEnd('.', ',', ';', ':', '\'', '’');
        return core is "Y" or "Yr" or "yr" || (afterMark && token == "y");
    }

    /// <summary>
    /// Renkli konuşan adının "I", "I.", "I:", "I.-", "I," okunuşu (#1576 beta.120, GTA 6: "I. How you know...", "I: Yeah,
    /// all the way...", "I - They gotta be tracking it!", "I Them sneakers sold out..."). Ardından (başka işaretler atlanarak)
    /// büyük harfle başlayan ve zamir "I" olmayan sözcük gelirse işarettir; "I," ancak hemen ardından işaret gelirse ("I,
    /// Ili. You see..."; "I, for one" ve "I, Jason" kalır). Kekeleyen "I-I" ve "I - I don't know." dokunulmaz.
    /// Mac/iPhone (OcrNoise.nameMark) ve Android (OcrNoise.nameMark) aynı kuralı uygular.
    /// </summary>
    private static bool? NameMark(string[] tokens, int index)
    {
        var token = tokens[index];
        if (IsLooseMark(token, index > 0)) return false;
        // Konuşan adının önündeki tek büyük simge harfi ("J Lucia: All that,"; #1576 beta.121).
        if (token.Length == 1 && char.IsUpper(token[0]) && GlyphLetters.Contains(char.ToLowerInvariant(token[0]))
            && index + 1 < tokens.Length && IsBareLabel(tokens[index + 1])) return false;
        // Renkli adın "It:" okunuşu ("It: Oh, fuck."; #1677 beta.122, GTA 6): ardından büyük harfle başlayan sözcük
        // gelirse işarettir. Ad sanılınca TV'de cümlenin başında "It:" görünüyordu.
        if (token is "It:" or "lt:")
            return index + 1 < tokens.Length && tokens[index + 1].TrimStart('"', '\'', '“', '‘').FirstOrDefault() is var first
                   && char.IsLetter(first) && char.IsUpper(first) ? false : null;
        if (token[0] != 'I' || !token.Skip(1).All(c => ".,;:-–—".Contains(c))) return null;
        var next = index + 1;
        while (next < tokens.Length && (LeadingMark(tokens[next]) is not null || IsLooseMark(tokens[next], true))) next++;
        if (next >= tokens.Length) return null;
        if (token == "I," && next == index + 1) return null;
        var word = tokens[next];
        if (word == "I" || new[] { "I'", "I’", "I-", "I–", "I—" }.Any(word.StartsWith)) return null;
        var letter = word.TrimStart('"', '\'', '“', '‘').FirstOrDefault();
        return char.IsLetter(letter) && char.IsUpper(letter) ? false : null;
    }

    [GeneratedRegex(@"^\d+(?:m|km|ft|yd)?[.?!:;]?$")]
    private static partial Regex LeadingNumber();

    /// <summary>
    /// Bir okumanın ne kadar sözcük gibi göründüğü: düzgün sözcüklerin harfleri artı, çöp ve karışık büyük-küçük
    /// harfli parçalar ("CESAREiVJütt'h") eksi sayılır. Aynı karenin iki okumasından iyisini seçmek için.
    /// </summary>
    public static int Score(string text)
    {
        var score = 0;
        foreach (var token in text.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries))
        {
            var core = Split(token).Core;
            var letters = new string(core.Where(char.IsLetter).ToArray());
            if (letters.Length == 0) continue;
            // Sözcük ortasındaki parantez ("the[lil") de okuma karışıklığıdır.
            var clean = CleanCore(core) == core && NormalCase(core) && core.IndexOfAny(['[', ']', '(', ')']) < 0 && !Vowelless(letters);
            score += clean ? letters.Length : -2 * letters.Length;
        }
        return score;
    }

    /// <summary>
    /// Okuma çöp gibi mi: harflerinin altıda birinden çoğu bozuk sözcüklerde (karışık büyük-küçük harf, simge, ünlüsüz
    /// "Gtt"). Altyazılar geçişte birbirinin üstüne solarken yazı tanıma iki satırı karıştırıp ("Gtt solkolfege.")
    /// noktayla biten bir çöp okuyordu; nokta yüzünden ilk karede çevriliyor, TV'de anlamsız bir cümle beliriyordu (Mac ile aynı).
    /// </summary>
    public static bool LooksGarbled(string text)
    {
        int good = 0, bad = 0;
        foreach (var token in text.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries))
        {
            var core = Split(token).Core;
            var letters = new string(core.Where(char.IsLetter).ToArray());
            if (letters.Length == 0) continue;
            var clean = CleanCore(core) == core && NormalCase(core) && core.IndexOfAny(['[', ']', '(', ')']) < 0 && !Vowelless(letters);
            if (clean) good += letters.Length; else bad += letters.Length;
        }
        return bad * 6 > good + bad;
    }

    /// <summary>
    /// Kapanmayan köşeli ya da normal parantezle bölünmüş okuma ("One [Ikan Ipufl", "ne [Ikan Ipufla"): yazı tanıma Türkçe
    /// "Ç"yi "[" ya da "(" okuyor (PS5'in Türkçe menüsü "Öne Çıkan İpuçları"). Satırda karşılığı olmayan, büyük harfle
    /// başlayan sözcüğe yapışık açılış parantezi taşıyan sözcük bozuk sayılır; eşik <see cref="LooksGarbled"/> ile aynıdır
    /// (harflerin altıda birinden çoğu bozuk sözcüklerde). Kapanan parantez ("[Laughs] Come here.") etkilenmez. Yalnız
    /// çevirmene gidecek kararlı satırda kullanılır (Mac: OcrNoise.looksBracketGarbled, Android: looksBracketGarbled).
    /// </summary>
    public static bool LooksBracketGarbled(string text)
    {
        var trimmed = text.Trim();
        int good = 0, bad = 0;
        var bracketed = false;
        foreach (var token in trimmed.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries))
        {
            var core = Split(token).Core;
            var letters = new string(core.Where(char.IsLetter).ToArray());
            if (letters.Length == 0) continue;
            var open = token.Length > 1 && (token[0] == '[' || token[0] == '(') && char.IsLetter(token[1]) && char.IsUpper(token[1])
                && !trimmed.Contains(token[0] == '[' ? ']' : ')');
            if (open) bracketed = true;
            var clean = !open && CleanCore(core) == core && NormalCase(core) && core.IndexOfAny(['[', ']', '(', ')']) < 0 && !Vowelless(letters);
            if (clean) good += letters.Length; else bad += letters.Length;
        }
        return bracketed && bad * 6 > good + bad;
    }

    /// <summary>Parça yalnız simgelerden mi oluşuyor (harf ve rakam yok, en az bir <see cref="Symbols"/> imi).</summary>
    private static bool IsSymbolOnly(string core) =>
        core.Length > 0 && !core.Any(c => char.IsLetter(c) || char.IsNumber(c)) && core.Any(c => Symbols.Contains(c));

    /// <summary>
    /// Satır bir okuma kırıntısı mı: altyazı ya da görev değil, ekrandaki küçük bir göstergenin ya da solan satırın yazı
    /// tanımadan kalan parçası ("one ready.", "ar.", "kulak"). En çok üç sözcüklü ve küçük harfle (ya da harf dışı bir
    /// imle) başlayan, ya da hiç gerçek sözcük (en az iki harfli, ünlü taşıyan) taşımayan, ya da çöp gibi okunan satır.
    /// Büyük harfle başlayan kısa konuşma ("Go!", "Okay.") kırıntı değildir. Kırıntı yanındaki uzun konuşmayı "eski"
    /// gösterip altyazıdan attırmaz, görev satırı da sayılmaz (<see cref="StickyRows"/>, <see cref="MissionLine"/>; GitHub
    /// #854, #882). Mac/iPhone (OcrNoise.isCrumb) ve Android (OcrNoise.isCrumb) aynı kuralı uygular.
    /// </summary>
    public static bool IsCrumb(string text)
    {
        var trimmed = text.Trim();
        if (trimmed.Length == 0) return true;
        if (LooksGarbled(trimmed)) return true;
        var words = trimmed.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).Where(w => w.Any(char.IsLetter)).ToList();
        if (words.Count > 3) return false;
        var first = trimmed.FirstOrDefault(c => char.IsLetter(c) || char.IsNumber(c));
        if (first != '\0' && !(char.IsLetter(first) && char.IsUpper(first))) return true;
        return !words.Any(word =>
        {
            var letters = new string(word.Where(char.IsLetter).ToArray()).ToLowerInvariant();
            return letters.Length >= 2 && letters.IndexOfAny("aeiouyäöüıàáâèéêìíîòóôùúû".ToCharArray()) >= 0;
        });
    }

    /// <summary>
    /// Sözcük (harfleri) İngilizcede bir sözcük olamaz: ünlüsüz (<see cref="Vowelless"/>), İngilizcede hiç yan yana
    /// gelmeyen iki harf taşıyor ("ijz": "jz") ya da harf-rakam/simge karışık. Yalnız aynı satırın iki okumasından
    /// hangisinin bozuk olduğuna karar verirken kullanılır (<see cref="SubtitleStabilizer"/>); tek başına satır atmaz.
    /// </summary>
    public static bool IsNonWord(string word)
    {
        var core = Split(word).Core;
        var letters = new string(core.Where(char.IsLetter).ToArray());
        if (letters.Length < 2) return false;
        if (CleanCore(core) != core || Vowelless(letters)) return true;
        var lower = letters.ToLowerInvariant();
        for (var i = 0; i + 1 < lower.Length; i++)
            if (ImpossiblePairs.Contains(lower.Substring(i, 2))) return true;
        return false;
    }

    /// <summary>İngilizce sözcüklerde yan yana gelmeyen harf çiftleri (yazı tanımanın "lives" → "Ijz" gibi uydurmalarında çıkar).</summary>
    private static readonly HashSet<string> ImpossiblePairs =
    [
        "bx", "cj", "cv", "cx", "dx", "fq", "fx", "gq", "gx", "hx", "jc", "jf", "jg", "jq", "js", "jv", "jw", "jx", "jz",
        "kq", "kx", "mx", "px", "pz", "qb", "qc", "qd", "qf", "qg", "qh", "qj", "qk", "ql", "qm", "qn", "qp", "qr", "qs",
        "qt", "qv", "qw", "qx", "qy", "qz", "sx", "vb", "vf", "vh", "vj", "vm", "vp", "vq", "vw", "vx", "wx", "xj", "xx",
        "zj", "zq", "zx",
    ];

    /// <summary>Üç ve daha çok harfli, ünlüsüz ve kısaltma olmayan (tümü büyük harf değil) sözcük: İngilizcede olmaz ("Gtt", "rnnk").</summary>
    private static bool Vowelless(string letters) =>
        letters.Length >= 3 && !letters.All(char.IsUpper) && letters.ToLowerInvariant().IndexOfAny("aeiouyäöüıàáâèéêìíîòóôùúû".ToCharArray()) < 0
        && !Interjections.Contains(Collapsed(letters.ToLowerInvariant()));

    /// <summary>Ünlüsüz ama gerçek ünlemler ("Hmm", "Shh", "Brr", "Grr", "Psst", "Pfft", "Mmm", "Zzz", "Tsk"); art arda tekrarlar tek harf sayılır.</summary>
    private static readonly HashSet<string> Interjections = ["hm", "m", "sh", "br", "gr", "pst", "pft", "tsk", "hrm", "z", "pht"];

    private static string Collapsed(string text)
    {
        var result = new System.Text.StringBuilder();
        foreach (var character in text)
            if (result.Length == 0 || result[^1] != character) result.Append(character);
        return result.ToString();
    }

    /// <summary>"word", "WORD", "Word", "McDonald", "don't": büyük harf yalnız başta ya da baştan bir dizi.</summary>
    private static bool NormalCase(string core)
    {
        var letters = core.Where(char.IsLetter).ToArray();
        if (letters.All(char.IsUpper) || letters.Skip(1).All(char.IsLower)) return true;
        // Tek iç büyük harf ("McDonald", "iPhone") olağan; daha fazlası OCR karışıklığıdır.
        return letters.Skip(1).Count(char.IsUpper) == 1 && letters.Count(char.IsLower) >= 2;
    }

    /// <summary>
    /// Kesmeyle başlayan iki ya da üç dik çizgi ("'II", "'ll", "'Il", "’lI", "'III"; #1576 beta.121):
    /// yazı tanıma "I'll"ın baştaki "I"sını kaçırıp kesmeden
    /// sonraki "ll"yi "II" okuyor ("Stranger: 'II bet you did.", GitHub #1443, beta.113 Windows günlüğü). Yalnız konuşmanın
    /// başında (satır başı, konuşan adından ya da cümle sonundan sonra), ardında küçük harfle başlayan sözcük varsa "I'll"
    /// yazılır; kesmesiz "II"/"Il" ("Il est", "Mafia II") ve büyük harfle süren satır (konuşma işareti,
    /// <see cref="WithoutLeadingMark"/>) dokunulmaz. Mac/iPhone (OcrNoise.isMisreadIll) ve Android aynı.
    /// </summary>
    private static bool IsMisreadIll(string lead, string core) =>
        lead.Length > 0 && lead[^1] is '\'' or '’' && core.Length is 2 or 3 && core.All(c => c is 'I' or 'l' or '|');

    /// <summary>"l", "|", "l'm", "|'ll" → "I", "I'm", "I'll" (null: böyle bir okuma değil).</summary>
    private static string? MisreadI(string core)
    {
        if (core.Length == 0 || core[0] is not ('l' or '|')) return null;
        if (core.Length == 1) return "I";
        if (core[1] is not ('\'' or '’') || core[2..] is not ("m" or "ll" or "ve" or "d")) return null;
        return "I" + core[1..];
    }

    /// <summary>Yalnız ? ! . , ; : işaretlerinden oluşan parça; üç nokta ("...") gerçek noktalamadır.</summary>
    private static bool IsStrayPunctuation(string token) =>
        token.Length > 0 && token.All(c => "?!.,;:".Contains(c)) && !(token.Length >= 2 && token.All(c => c == '.'));

    /// <summary>Sözcüğün kendisi; null ise tamamen çöptür.</summary>
    private static string? CleanCore(string core)
    {
        var letters = core.Count(char.IsLetter);
        var digits = core.Count(char.IsNumber);
        var hasSymbol = core.Any(c => Symbols.Contains(c));
        if (letters == 0) return core;  // "24", "$500", "…"
        if (!hasSymbol && digits == 0) return core;
        if (!hasSymbol && IsUsualMix(core)) return core;
        // Gerçek sözcüğe yapışmış çöp: baştaki en az 3 harf korunur ("waters2aljd" → "waters").
        var prefix = new string(core.TakeWhile(c => char.IsLetter(c) || c is '\'' or '’' or '-').ToArray());
        return prefix.Count(char.IsLetter) >= 3 ? prefix : null;
    }

    /// <summary>"PS5", "R2", "MK2", "2nd", "100m", "4K", "60fps", "x2", "1980s", "R2-D2": olağan harf-rakam karışımları.</summary>
    private static bool IsUsualMix(string core) =>
        core.Split('-').All(part => !part.Any(char.IsNumber) || Usual().IsMatch(part));

    [GeneratedRegex(@"^(?:[A-Za-z]{1,4}\d{1,4}|\d+(?:st|nd|rd|th|s|k|K|m|km|kg|cm|mm|p|x|fps|hp|HP|XP|xp|v|V|D|d)|[xX]\d{1,3}|\d+[.,]\d+[A-Za-z]{0,3}|\d{1,2}[:.]\d{2}(?:am|pm|AM|PM)?)$")]
    private static partial Regex Usual();

    private static bool IsEdge(char c) =>
        !Symbols.Contains(c) && (char.IsPunctuation(c) || char.IsSymbol(c) || "\"'“”‘’«»()[]".Contains(c));

    private static (string Lead, string Core, string Trail) Split(string token)
    {
        int start = 0, end = token.Length;
        while (start < end && IsEdge(token[start])) start++;
        while (end > start && IsEdge(token[end - 1])) end--;
        return (token[..start], token[start..end], token[end..]);
    }
}
