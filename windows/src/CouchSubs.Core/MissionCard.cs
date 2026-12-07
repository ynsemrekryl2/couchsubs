// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>
/// GTA 6 haritasında bir göreve ya da konuma basınca açılan bilgi kartı: BÜYÜK HARFLİ görev adı, altında (varsa) kısa
/// alt başlık satırları, bir iki cümlelik açıklama ve en altta kısa ayrıntı satırları (ödül, uzaklık). Kart yazıların
/// dizilişinden tanınır: başlığın hemen altında, aynı sol kenarda başlayan cümle satırları; kart ekranın bir parçası
/// kadar dardır, yardım kutularının durduğu sol üst köşede değildir ve (kare varsa) düz bir panelin üstündedir.
///
/// Tanınan kartın parçaları ayrı ayrı çevrilir ve kendi yerlerinde, özgün stilde çizilir (başlık büyük harfle): başlık
/// açıklamanın ilk cümlesine katılmaz, uzun başlık da ayrı kalır. Otomatik ekran yazısında kart "Görev ve hedef yazısı"
/// türündendir (<see cref="ScreenTextKind.Mission"/>), menüde açılsa da. Mac/iPhone (MissionCard.swift) ve Android
/// (MissionCard.kt) aynı kuralları ve eşikleri uygular; ortak deneme dosyası Fixtures/mission-card.json.
/// </summary>
internal static class MissionCard
{
    /// <summary>Başlık en çok bu kadar sözcük.</summary>
    internal const int TitleWords = 7;
    /// <summary>Açıklamanın ilk satırı başlığın altından en çok başlık yüksekliğinin bu katı aşağıda başlar.</summary>
    internal const double TitleGap = 1.4;
    /// <summary>Açıklama satırları arasında en çok satır yüksekliğinin bu katı boşluk; paragraf arası <see cref="ParagraphGap"/>.</summary>
    internal const double LineGap = 1.0, ParagraphGap = 2.2;
    /// <summary>Ayrıntı satırları (ödül, uzaklık) açıklamanın altından en çok bu kat aşağıda ve en çok <see cref="DetailWords"/> sözcük.</summary>
    internal const double DetailGap = 1.8;
    internal const int DetailWords = 5;
    /// <summary>Sol kenarların hizası, satır yüksekliğinin bu katı (kare 16:9 sayılır; yatayda ~1 harf).</summary>
    internal const double Alignment = 0.9;
    /// <summary>Kart ekranın en çok bu kadarı genişliğindedir (tam genişlik yazı kart değildir).</summary>
    internal const double MaxWidth = 0.55;
    /// <summary>Açıklama en az bu kadar sözcük.</summary>
    internal const int BodyWords = 6;
    /// <summary>Başlığın solundaki görev resmi en çok başlık yüksekliğinin bu katı genişliktedir; açıklama resmin altından başlar.</summary>
    internal const double PictureWidth = 2.5;
    /// <summary>Alt başlığın başındaki simge (GTA 6 harita kartı: "? New activity", "★ Ultimate Edition exclusive") yazı
    /// tanımada okunmayınca satır başlıktan en çok başlık yüksekliğinin bu katı sağda başlar (#1717, Windows: 0,019-0,029).</summary>
    internal const double IconIndent = 2.0;
    /// <summary>Açıklamanın ilk satırı başlıktan en çok bu kat uzun okunabilir (Vision kırpılmış alanda başlığı kısa ölçüyor, #1717).</summary>
    internal const double TallLine = 1.4;
    /// <summary>Yarı saydam kartın arkasındaki harita yazısı ("istrict") kartın yazısından alçaktır: başlık yüksekliğinin en çok bu katı.</summary>
    internal const double FaintHeight = 0.65;

    /// <summary>Bulunan kart: satırların sırası (verilen listede), yukarıdan aşağı.</summary>
    /// <param name="Place">Konum kartı (#1391: dükkân, garaj; başlığı yer adı, <see cref="IsPlaceTitle"/>): başlık çevrilmez,
    /// açıklama tek paragraf.</param>
    internal sealed record Card(IReadOnlyList<int> Title, IReadOnlyList<int> Subtitles, IReadOnlyList<int> Body,
                                IReadOnlyList<int> Details, bool Place = false)
    {
        public IReadOnlyList<int> All => [.. Title, .. Subtitles, .. Body, .. Details];
    }

    /// <summary>
    /// Satırlardaki kartlar. <paramref name="lines"/> kareye oranla yerleşmiş (kutusu olmayan satır atlanır);
    /// <paramref name="place"/> verilirse kutular o alana oranlıdır ve önce kareye taşınır.
    /// </summary>
    internal static List<Card> Find(IReadOnlyList<TextLine> lines, TextBox? place = null)
    {
        var boxes = lines.Select(line => line.Box is { } b ? (place is { } p ? b.PlacedIn(p) : b) : (TextBox?)null).ToList();
        var order = Enumerable.Range(0, lines.Count).Where(i => boxes[i] is not null)
            .OrderBy(i => boxes[i]!.Value.Top).ToList();
        var used = new HashSet<int>();
        var cards = new List<Card>();
        TextBox B(int i) => boxes[i]!.Value;
        double Height(int i) => B(i).Bottom - B(i).Top;
        bool Aligned(int i, int j, double h) => Math.Abs(B(i).Left - B(j).Left) <= h * Alignment * 9 / 16;
        for (var position = 0; position < order.Count; position++)
        {
            var start = order[position];
            if (used.Contains(start) || !IsTitle(lines[start].Text)) continue;
            var title = new List<int> { start };
            var subtitles = new List<int>();
            var details = new List<int>();
            // Kartın sütunu: başlığın sol kenarının tümüyle solunda biten ya da kart genişliğinden sağda başlayan satır
            // (haritada kartın yanındaki uzaklık "124 ft", simge kırıntısı, yan menü) karta ait değildir; kartın satırları
            // arasına girip kartı bölüyordu (X: chiaki, harita kartı tanınmıyor, çevirisi sola kayıyordu).
            bool InColumn(int i) => B(i).Right > B(start).Left && B(i).Left < B(start).Left + MaxWidth;
            var rest = new Queue<int>(order.Skip(position + 1).Where(i => !used.Contains(i) && InColumn(i)));
            // Kartın yanındaki yazı: kartın şimdiye dek bulunan satırlarının tümüyle sağında başlayan satır (haritada kartın
            // sağındaki yer adı "Vice Beach", "Ocean") karta ait değildir; kartın satırları arasına girip kartı bölüyordu
            // (#1717, Xbox: kart tanınmıyor, başlık açıklamayla tek örtü). Böyle satır atlanır, kartı bitirmez.
            var reach = B(start).Right;
            bool Beside(int i) => B(i).Left > reach + Height(start) * 9 / 16;
            // Kart yarı saydamdır: arkasındaki haritanın yer adı kırıntısı ("istrict", 0,019 boy; başlık 0,035) başlıkla
            // alt başlık arasına girip kartı bölüyordu (#1717, CS-C95UME). Açıklama başlamadan önce, başlığın simge payından
            // da sağda başlayan alçak bir iki sözcük karta ait değildir.
            var opened = false;
            bool Faint(int i) => !opened && Height(i) <= Height(start) * FaintHeight && Words(lines[i].Text) <= 2
                                 && B(i).Left - B(start).Left > Height(start) * IconIndent * 9 / 16;
            bool Front(out int next)
            {
                while (rest.TryPeek(out next) && (Beside(next) || Faint(next))) rest.Dequeue();
                return rest.TryPeek(out next);
            }
            void Take(int i)
            {
                reach = Math.Max(reach, B(i).Right);
                rest.Dequeue();
            }
            // Açıklamanın ilk satırı: cümle satırı ya da sözcükleri cümle gibi yazılmış kısa satır ("Nautical-themed
            // souvenir") ki altında küçük harfle süren cümle satırı var; böyle satır alt başlık değildir.
            bool OpensBody(int i, int? after)
            {
                // Fiyatla başlayan kısa satır ("$150 - Collectibles to sell") alt başlıktır: açıklamaya katılıp cümleyi bozuyordu (#1391).
                if (StartsWithPrice(lines[i].Text) && Words(lines[i].Text) <= DetailWords) return false;
                // "ⓘ Safe code: 1680" bilgi satırıdır, açıklamayı açmaz (#1717).
                if (IsInfoLine(lines[i].Text)) return false;
                if (IsSentence(lines[i].Text)) return true;
                return SentenceCased(lines[i].Text, 2) && after is { } next && Aligned(next, i, Height(i))
                       && lines[next].Text.Length > 0 && char.IsLower(lines[next].Text[0]) && IsSentence(lines[next].Text)
                       && Math.Abs(Height(next) - Height(i)) <= Height(i) * 0.3
                       && B(next).Top - B(i).Bottom <= Height(i) * LineGap;
            }
            int? Second() => rest.Skip(1).Where(i => !Beside(i)).Select(i => (int?)i).FirstOrDefault();
            // Başlık iki satıra sarılmış olabilir.
            if (Front(out var wrapped) && IsTitle(lines[wrapped].Text) && Aligned(wrapped, start, Height(start))
                && B(wrapped).Top - B(start).Bottom <= Height(start) * 0.6)
            {
                title.Add(wrapped);
                Take(wrapped);
            }
            var last = title[^1];
            var titleHeight = Height(start);
            // Başlığın solunda görev resmi (portre) olabilir: açıklama resmin altından, başlıktan daha solda başlar (#856).
            bool UnderTitle(int i) => Aligned(i, start, titleHeight)
                || (B(i).Left < B(start).Left && B(start).Left - B(i).Left <= titleHeight * PictureWidth * 9 / 16);
            // Simgeli alt başlık ("? New activity", "★ No vehicle to sell"): simge okunmayınca satır başlıktan simge payı kadar
            // sağda başlar ve cümle gibi yazılmış olabilir; açıklama başlıkla hizalı başladığı için alt başlıktır. Hizalı
            // sayılmadığı için kart tanınmıyor, kartın bütün yazısı tek, iri örtüde çiziliyordu (#1717, CS-C95UME: dört kart).
            bool IconLed(int i)
            {
                var indent = B(i).Left - B(start).Left;
                return indent > titleHeight * Alignment * 9 / 16 && indent <= titleHeight * IconIndent * 9 / 16;
            }
            // Alt başlık başlıkla hizalı; portreli kartta "ⓘ Safe code: 1680" bilgi satırı portrenin altından başlar (#1717).
            while (Front(out var next) && Words(lines[next].Text) <= DetailWords && !IsTitle(lines[next].Text)
                   && (IconLed(next) || (!OpensBody(next, Second())
                       && (Aligned(next, start, titleHeight) || (IsInfoLine(lines[next].Text) && UnderTitle(next)))))
                   && B(next).Top - B(last).Bottom <= titleHeight * TitleGap)
            {
                subtitles.Add(next);
                last = next;
                Take(next);
            }
            // Yazı tanıma açıklamanın ilk satırının kutusunu bazen alttaki satıra binecek kadar uzun ölçüyor (#1717, Vision:
            // 0,054 boyunda satır, altındaki 0,023): satırın boyu o zaman kutusu binen, hizalı devam satırınınkidir. Başlıktan
            // TallLine katına kadar uzun okunan satır kendi boyundadır (#1717, otomatik alanda başlık 0,028, satır 0,037).
            double? LineHeight(int i)
            {
                if (Height(i) <= titleHeight * TallLine) return Height(i);
                return Second() is { } next && B(next).Top < B(i).Bottom && Aligned(next, i, Height(next))
                       && Height(next) <= titleHeight * 1.1 ? Height(next) : null;
            }
            if (!Front(out var first) || !OpensBody(first, Second()) || !UnderTitle(first)
                || B(first).Top - B(last).Bottom > titleHeight * TitleGap || LineHeight(first) is not { } line) continue;
            var body = new List<int> { first };
            last = first;
            opened = true;
            Take(first);
            // Alt satır cümlenin devamı: yazı boyu benzer; küçük harfle başlayan kısa son satır ("treasure.") harfleri kısa
            // diye daha alçak okunabilir. Sıradaki görevin BÜYÜK HARFLİ başlığı açıklamaya katılmaz (görev listesi).
            // Bitmemiş cümlenin altındaki bir iki sözcüklük kısa satır ("No", "and") harfleri kısa diye daha alçak okunsa da
            // cümlenin devamıdır: ayrıntı sanılıp tek başına çevriliyordu ("Hayır!", #1391).
            bool ShortTail(int next) => Words(lines[next].Text) <= TailWords && Height(next) >= line * 0.5
                                        && Height(next) <= line * 1.5 && !SubtitleStabilizer.EndsSentence(lines[last].Text.Trim());
            // Yazı tanıma cümlenin sonraki iki üç satırını tek satır kutusunda okuyabiliyor (#1717, Xbox: "Dimez perform their
            // new track at the / Jack of Hearts." 2,9 satır boyunda): bitmemiş cümlenin altındaki, MultiRows satıra kadar
            // uzun cümle satırı da devamdır; açıklama ilk satırında kesilip kalanı ayrı çevriliyordu.
            bool MultiRow(int next) => Height(next) <= line * MultiRows && IsSentence(lines[next].Text)
                                       && !SubtitleStabilizer.EndsSentence(lines[last].Text.Trim());
            while (Front(out var next) && Aligned(next, first, line) && !IsTitle(lines[next].Text)
                   && (Math.Abs(Height(next) - line) <= line * 0.3 || ShortTail(next) || MultiRow(next)
                       || (lines[next].Text.Length > 0 && char.IsLower(lines[next].Text[0]) && Height(next) <= line * 1.5
                           && !SubtitleStabilizer.EndsSentence(lines[last].Text.Trim()))))
            {
                var gap = B(next).Top - B(last).Bottom;
                // Satır ya cümlenin devamı (dar boşluk) ya da yeni bir açıklama paragrafı: daha geniş boşluk, önceki satır
                // cümleyi bitirmiş ve yeni satır ayrıntı satırından uzun bir cümle ("Distance 2.4 mi" ayrıntıdır).
                var paragraph = gap <= line * ParagraphGap && IsSentence(lines[next].Text) && Words(lines[next].Text) > 3
                                && SubtitleStabilizer.EndsSentence(lines[last].Text.Trim());
                if (!(gap <= line * LineGap || paragraph)) break;
                body.Add(next);
                last = next;
                Take(next);
            }
            var right = body.Max(i => B(i).Right);
            // Altında cümle olan BÜYÜK HARFLİ satır ayrıntı değil, sıradaki görevin başlığıdır.
            bool NextTitle(int i)
            {
                if (!IsTitle(lines[i].Text)) return false;
                var after = order.Where(j => B(j).Top > B(i).Bottom - 1e-9 && j != i).Select(j => (int?)j).FirstOrDefault();
                return after is { } a && IsSentence(lines[a].Text) && B(a).Top - B(i).Bottom <= Height(i) * TitleGap;
            }
            while (Front(out var next) && !NextTitle(next) && Words(lines[next].Text) <= DetailWords && Height(next) <= line * 1.3
                   && B(next).Top - B(last).Bottom <= line * DetailGap
                   && (Aligned(next, first, line) || Math.Abs(B(next).Right - right) <= line * Alignment * 9 / 16))
            {
                details.Add(next);
                last = next;
                Take(next);
            }
            var card = new Card(title, subtitles, body, details,
                IsPlaceTitle(string.Join(' ', title.Select(i => lines[i].Text))));
            var span = card.All.Select(B).ToList();
            if (body.Sum(i => Words(lines[i].Text)) < BodyWords || span.Max(b => b.Right) - span.Min(b => b.Left) > MaxWidth) continue;
            used.UnionWith(card.All);
            cards.Add(card);
        }
        return cards;
    }

    /// <summary>
    /// Bilgi satırı (#1717, GTA 6 haritasında portreli görev kartı: "ⓘ Safe code: 1680"): başında simge kırıntısı olabilen
    /// (yazı tanıma ⓘ'yi "i", "®", "(i)" okuyor ya da hiç okumuyor) kısa "Etiket: değer" satırı. Açıklamayı açmaz, alt
    /// başlıktır: açıklamaya katılıp başlıkla birlikte tek örtüde çiziliyordu. Etiket bir üç sözcük, satır en çok
    /// <see cref="DetailWords"/> sözcük. Mac/iPhone ve Android aynı.
    /// </summary>
    internal static bool IsInfoLine(string text)
    {
        var parts = IconText.Plain(text).Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).ToList();
        if (parts.Count > 1 && (InfoIcons.Contains(parts[0]) || !parts[0].Any(char.IsLetter))) parts.RemoveAt(0);
        var joined = string.Join(' ', parts);
        var colon = joined.IndexOf(':');
        if (parts.Count > DetailWords || colon < 0) return false;
        var label = joined[..colon].Split(' ', StringSplitOptions.RemoveEmptyEntries);
        var value = joined[(colon + 1)..];
        return label.Length is >= 1 and <= 3 && label.All(word => word.All(char.IsLetter)) && value.Any(char.IsLetterOrDigit);
    }

    /// <summary>Bilgi simgesinin (ⓘ) okunuşları.</summary>
    internal static readonly HashSet<string> InfoIcons = ["i", "I", "(i)", "ⓘ", "®", "©", "@", "0", "O", "o"];

    /// <summary>
    /// Başlık: en az üç harf, harflerinin çoğu büyük, en çok <see cref="TitleWords"/> sözcük, nokta ile bitmez; noktalı
    /// kısaltmayla biten işletme adı ("HIT DONOVAN BANKS &amp; CO.", #1717) başlıktır.
    /// </summary>
    internal static bool IsTitle(string text)
    {
        var plain = IconText.Plain(text).Trim();
        return plain.Count(char.IsLetter) >= 3 && TextStyleSampler.IsUpper(plain) && Words(plain) is >= 1 and <= TitleWords
               && (!plain.EndsWith('.') || TitleAbbreviations.Contains(plain.Split(' ')[^1].ToUpperInvariant()));
    }

    /// <summary>Başlığın sonundaki noktalı kısaltmalar (işletme adı).</summary>
    internal static readonly HashSet<string> TitleAbbreviations = ["CO.", "INC.", "LTD.", "CORP.", "BROS.", "JR.", "SR."];

    /// <summary>
    /// Cümle satırı: en az üç sözcük, harflerinin en az %40'ı küçük ve ilkinden sonra küçük harfle başlayan bir sözcüğü
    /// var (her sözcüğü büyük harfle başlayan "Lucia · Story Mission" alt başlıktır).
    /// </summary>
    internal static bool IsSentence(string text) => SentenceCased(text, 3);

    /// <summary>En az <paramref name="words"/> sözcük, harflerin en az %40'ı küçük, ilkinden sonra küçük harfle başlayan sözcük var.</summary>
    internal static bool SentenceCased(string text, int words)
    {
        var letters = text.Where(char.IsLetter).ToList();
        var parts = text.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries);
        return parts.Length >= words && letters.Count > 0 && letters.Count(char.IsLower) >= 0.4 * letters.Count
               && parts.Skip(1).Any(part => char.IsLower(part[0]));
    }

    private static int Words(string text) => text.Split((char[]?)null, StringSplitOptions.RemoveEmptyEntries).Length;

    /// <summary>Açıklamanın sonuna katılan kısa satır en çok bu kadar sözcük.</summary>
    internal const int TailWords = 2;

    /// <summary>Tek kutuda okunan birkaç satırlık açıklama devamı en çok satır yüksekliğinin bu katı boydadır.</summary>
    internal const double MultiRows = 4.5;

    /// <summary>Satır fiyatla başlıyor ("$150 - Collectibles to sell", "150$").</summary>
    internal static bool StartsWithPrice(string text)
    {
        var first = IconText.Plain(text).Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries).FirstOrDefault();
        return first is { Length: > 0 } && ("$€£".Contains(first[0]) || char.IsDigit(first[0])) && first.Any(char.IsDigit);
    }

    /// <summary>
    /// Konum kartının başlığı bir yer adıdır (#1391, GTA 6 haritası: "PAY 'N' SPRAY - PORT GELLHORN", "BUCK'S JEWELRY &
    /// PAWN", "PAWN GUN - PORT GELLHORN"): çevrilmez, özgün yazı görünür kalır. Motor yer adını sözcük sözcük çeviriyor
    /// ("LİMAN GELLHORN"), başlığı açıklamayla bir tutup kartın üstüne taşan tek kutu çiziyordu. Görev başlığı ("STEAL
    /// VEHICLES FOR MOSES", fiille başlar) değildir. Yer adı: "AD - SEMT", iyelik ("BUCK'S"), "&", "'N'" ya da son sözcüğü
    /// işletme/yer türü. Mac/iPhone ve Android aynı.
    /// </summary>
    internal static bool IsPlaceTitle(string text)
    {
        var plain = IconText.Plain(text).Trim();
        if (!TextStyleSampler.IsUpper(plain)) return false;
        var tokens = plain.Split(' ', StringSplitOptions.RemoveEmptyEntries).Select(t => t.ToUpperInvariant()).ToList();
        if (tokens.Count == 0 || MissionVerbs.Contains(tokens[0])) return false;
        if (tokens.Any(t => t is "-" or "–" or "&" or "'N'" or "’N’")) return true;
        if (tokens.Any(t => t.Length > 2 && (t.EndsWith("'S", StringComparison.Ordinal) || t.EndsWith("’S", StringComparison.Ordinal)))) return true;
        return PlaceNouns.Contains(tokens[^1]);
    }

    /// <summary>Görev başlığını açan fiiller (BÜYÜK HARFLİ başlıkta; <c>UiCommands</c> görev fiilleri ve haritadaki görev türleri).</summary>
    internal static readonly HashSet<string> MissionVerbs =
    [
        "HIT", "ROB", "MEET", "VISIT", "FIND", "CHECK", "GO", "HEAD", "RETURN", "CALL", "FOLLOW", "STEAL", "PROTECT", "CHASE",
        "RESCUE", "DEFEND", "EXPLORE", "INVESTIGATE", "PICK", "HELP", "DELIVER", "COLLECT", "ESCAPE", "KILL", "TAKE", "GET",
        "LOSE", "DESTROY", "DRIVE", "BUY", "SELL", "WIN", "SURVIVE",
    ];

    /// <summary>Konum kartı başlığının son sözcüğü olan işletme ve yer türleri.</summary>
    internal static readonly HashSet<string> PlaceNouns =
    [
        "PAWN", "GARAGE", "CABARET", "CLUB", "BAR", "DINER", "MOTEL", "HOTEL", "SHOP", "STORE", "BANK", "MARKET", "SALON", "GYM",
        "CLINIC", "HOSPITAL", "DEALERSHIP", "CUSTOMS", "LOUNGE", "CASINO", "MARINA", "PIER", "MALL", "PLAZA", "MOTORS", "AUTOS",
        "TATTOO", "BARBER", "CAFE", "RESTAURANT", "NIGHTCLUB", "THEATER", "THEATRE", "ARCADE", "AMMU-NATION", "SPRAY", "BOWLING",
        "LIQUOR", "PHARMACY",
    ];

    /// <summary><see cref="Trace"/>: en çok bu kadar satır ve blok yazılır; satırın metni en çok <see cref="TraceText"/> karakter.</summary>
    internal const int TraceRows = 10, TraceText = 20;

    /// <summary>
    /// Harita kartının tanı satırı (#1717, Windows beta.123, Xbox): kart satırlarının karedeki kutuları (oranla x,y g×y),
    /// her satırın kartta ne olduğu (B başlık, A alt başlık, G açıklama, Y ayrıntı, - kart dışı), kartın tanınıp tanınmadığı
    /// ve çizilen blokların kutuları. Günlükte yalnız çizilen kutuların boyu vardı; açıklamanın örtüsü kartın solundan
    /// haritaya taşıyor, portreli başlık açıklamanın üstüne biniyordu, satırların yeri bilinmediği için neden bulunamıyordu.
    /// Kart bulunmadığında da başlık ve cümle satırı birlikteyse (kart adayı) yazılır; öbür okumalarda null. Satır metninin
    /// yalnız ilk <see cref="TraceText"/> karakteri. Kutular <paramref name="place"/> verilirse önce kareye taşınır. Mac/iPhone
    /// (MissionCard.trace) ve Android (MissionCard.trace) aynı biçim.
    /// </summary>
    internal static string? Trace(IReadOnlyList<TextLine> lines, IReadOnlyList<Card> cards,
                                  IReadOnlyList<ScreenTranslation.Group> groups, TextBox? place = null)
    {
        if (lines.Count == 0 || lines.Any(line => line.Box is null)) return null;
        if (cards.Count == 0 && !(lines.Any(line => IsTitle(line.Text)) && lines.Any(line => IsSentence(line.Text)))) return null;
        static string N(double value) => value.ToString("0.000", System.Globalization.CultureInfo.InvariantCulture);
        TextBox Placed(TextBox box) => place is { } p ? box.PlacedIn(p) : box;
        static string Box(TextBox b) => $"{N(b.Left)},{N(b.Top)} {N(b.Right - b.Left)}×{N(b.Bottom - b.Top)}";
        static string Short(string text)
        {
            var plain = IconText.Plain(text).Replace('"', '\'').Trim();
            return plain.Length <= TraceText ? plain : plain[..TraceText].TrimEnd();
        }
        var roles = new string[lines.Count];
        Array.Fill(roles, "-");
        foreach (var card in cards)
        {
            foreach (var i in card.Title) roles[i] = "B";
            foreach (var i in card.Subtitles) roles[i] = "A";
            foreach (var i in card.Body) roles[i] = "G";
            foreach (var i in card.Details) roles[i] = "Y";
        }
        var order = Enumerable.Range(0, lines.Count).OrderBy(i => lines[i].Box!.Value.Top).ToList();
        var head = cards.Count > 0 ? lines[cards[0].Title[0]].Text : (order.Select(i => lines[i].Text).FirstOrDefault(IsTitle) ?? lines[order[0]].Text);
        var state = cards.Count == 0 ? "kart tanınmadı"
            : $"kart tanındı ×{cards.Count}{(cards.Any(card => card.Place) ? " (konum kartı)" : "")}";
        var rows = string.Join(" | ", order.Take(TraceRows).Select(i => $"{roles[i]} \"{Short(lines[i].Text)}\" {Box(Placed(lines[i].Box!.Value))}"));
        var more = order.Count > TraceRows ? $" | +{order.Count - TraceRows}" : "";
        var blocks = groups.Count == 0 ? "" : ": " + string.Join(" | ", groups.Take(TraceRows).Select(group => Box(Placed(group.Box))))
            + (groups.Count > TraceRows ? $" | +{groups.Count - TraceRows}" : "");
        return $"kart izi \"{Short(head)}\": {state}; satırlar {lines.Count}: {rows}{more}; bloklar {groups.Count}{blocks}";
    }

    /// <summary>Kartın kutusu yardım kutularının durduğu sol üst köşede mi (oradaki başlıklı kutu bir ipucudur, görev kartı değil).</summary>
    internal static bool InHelpCorner(TextBox box) => box.Left < 0.25 && box.Top < 0.3;

    /// <summary>Kart paneli düz zemin sayılırken izin verilen sapma, düz zemin eşiğinin bu katı.</summary>
    internal const double PanelSlack = 1.5;

    /// <summary>
    /// Kartın yazıları düz bir panelin üstünde mi (harita ya da oyun dünyasının dokulu zemininde duran yazı kart değildir).
    /// Harita kartı yarı saydamdır: arkadaki harita zemini satırdan satıra biraz değiştirir, sıkıştırılmış görüntüde harf
    /// kenarları da zemine karışır; kart bu yüzden düz zemin eşiğinin <see cref="PanelSlack"/> katına kadar paneldir
    /// (X: chiaki, harita kartı tanınmıyordu). Dokulu dünya zemini bu sınırın çok üstündedir.
    /// </summary>
    internal static bool OnPanel(Frame frame, IReadOnlyList<TextLine> lines)
    {
        var boxes = lines.Where(line => line.Box is not null).Select(line => line.Box!.Value).ToList();
        if (boxes.Count == 0) return false;
        var box = boxes.Skip(1).Aggregate(boxes[0], (a, b) => a.Union(b));
        return TextStyleSampler.Sample(frame, box, lines, string.Join(' ', lines.Select(line => line.Text)),
            TextStyleSampler.FlatDeviation * PanelSlack).Look.Flat;
    }

    /// <summary>Kartın çeviri grupları: başlık (sarılmışsa tek parça), alt başlıklar ve ayrıntılar tek tek, açıklama paragraflarıyla.</summary>
    internal static List<ScreenTranslation.Group> Groups(Card card, IReadOnlyList<TextLine> lines)
    {
        ScreenTranslation.Group Make(IReadOnlyList<int> indices, bool joined)
        {
            var own = indices.Select(i => lines[i]).ToList();
            var boxes = own.Select(line => line.Box!.Value).ToList();
            var heights = boxes.Select(b => b.Bottom - b.Top).Order().ToList();
            var icons = ScreenTranslation.ParagraphIcons(own);
            IReadOnlyList<string> paragraphs = joined ? [string.Join(' ', own.Select(line => line.Text.Trim(' ')))]
                : ScreenTranslation.Paragraphs(own);
            IReadOnlyList<IReadOnlyList<IconSlot>> slots = joined ? [icons.SelectMany(list => list).ToList()] : icons;
            return new ScreenTranslation.Group(paragraphs, boxes.Skip(1).Aggregate(boxes[0], (a, b) => a.Union(b)),
                heights[heights.Count / 2], slots.Any(list => list.Count > 0) ? slots : null) { Rows = ScreenTranslation.Rows(own) };
        }
        // Konum kartında başlık (yer adı) çevrilmez; açıklamanın sarılmış satırları tek cümle olarak birlikte çevrilir ve
        // tek blokta çizilir (#1391: satır satır bölünüp yarısı çevriliyordu).
        List<ScreenTranslation.Group> title = card.Place ? [] : [Make(card.Title, true)];
        return [.. title, .. card.Subtitles.Select(i => Make([i], true)), Make(card.Body, card.Place),
                .. card.Details.Select(i => Make([i], true))];
    }
}
