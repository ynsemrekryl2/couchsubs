# Oyunun bilinen altyazı satırları kümesi ("known" dosyası): okunan satır oyunun gerçek bir konuşması mı?
# Kaynak, oyunun metin dökümüdür (GTA 6: github.com/psviethoa/gta6-text-lang, en-US.tsv). Döküm repoya konmaz,
# yerel yoldan okunur; dosyaya İngilizce metin yazılmaz, yalnız PackKey anahtarları (SHA-256'nın ilk 8 baytı) ve
# PackFuzzy imzaları (Bloom) yazılır. Uygulamalar (KnownLines.swift/.cs/.kt) bu kümede olmayan altyazı alanı okumasını
# tabela, telefon mesajı ya da HUD yazısı sayıp göstermez.
#
# Kullanım: python3 tools/packs/knownlines.py <en-US.tsv> <çıktı.json.gz> [--id gta-6-known]
#           [--title "Grand Theft Auto VI (bilinen satırlar)"]
# Dosya adı kimlikle aynı olmalı ve kimlik "-known" ile bitmeli (uygulamalar paket klasöründe böyle tanır; kimliğin
# "-known"suz hâli oyunun adıdır: "gta-6"). Paket sunucusuna diğer paketler gibi yüklenir (server/packs/README.md).
#
# Dosya: gzip'li JSON {"format":1,"kind":"known","id","title","source","count","keys","fuzzy"}
#   keys: sıralı u64 anahtarlar, her biri 8 bayt little-endian, base64. fuzzy: common.fuzzy_index (paketlerle aynı).
import argparse, base64, csv, gzip, json, os, re, sys, tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common as c

csv.field_size_limit(1 << 24)

# Satırı altyazı kartlarına bölen zaman etiketleri ("~sl:0:2.41~", "~lr:0.56~").
CARD = re.compile(r"~(?:sl|lr):[0-9.:]*~|~n~")
# Diğer biçim etiketleri ("~rp~", "~t~", "~tone~", "~b~", "~1b~").
TAG = re.compile(r"~[^~\s]{1,40}~")
# Dökümde "dialogue" sayılan ama altyazı olmayan satırlar: sosyal medya gönderisi ve içindeki resim/tabela yazısı
# ("~m~Image Text: WALKINS AVAILABLE ONLY @~n~DOMINION INK"), çok paragraflı arayüz yazısı, emoji etiketi.
# Aynı anda konuşan iki kişinin satırı tek kayıttadır ("Take it and go.~n~~m~Hey, wait a sec-"): ekranda alt alta
# iki satır olarak çıkar, altyazıdır; "~n~" kart gibi bölünür. Çift satır arası ("~n~~n~") paragraflı gönderidir.
NOT_SUBTITLE = re.compile(r"~n~\s*~n~|~BLIP_|Image Text:|(?:^|\s)[#@][A-Za-z0-9_]")
# Dil notu öneki ("~t~In Spanish: Asshole."): ekranda notlu da notsuz da görülebilir.
LANGUAGE_NOTE = re.compile(r"^In [A-Z][a-z]+(?: [A-Z][a-z]+)?:\s+")
# Kartın başındaki ya da sonundaki ses notu ("[half laughs] Dre, you play too much."): ekranda notsuz da görülebilir.
CAPTION = re.compile(r"^\s*\[[^\]]*\]\s*|\s*\[[^\]]*\]\s*$")


def unescape(text):
    """Dökümdeki kaçışlar: \\n, \\t, \\r, \\\\."""
    out, i = [], 0
    while i < len(text):
        ch = text[i]
        if ch == "\\" and i + 1 < len(text):
            nxt = text[i + 1]
            out.append({"n": "\n", "t": "\t", "r": "\r", "\\": "\\"}.get(nxt, "\\" + nxt))
            i += 2
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def tidy(text):
    return " ".join(TAG.sub(" ", text).split())


def forms(text):
    """Bir döküm satırının ekranda görülebilecek hâlleri: tamamı, her kartı, ardışık kart çiftleri ve hepsinin
    cümleleri; dil notu öneki ya da baştaki/sondaki ses notu varsa onsuz hâlleri de. Altyazı değilse boş."""
    if NOT_SUBTITLE.search(text):
        return []
    cards = [tidy(part) for part in CARD.split(text)]
    cards = [card for card in cards if card]
    if not cards:
        return []
    found = [" ".join(cards)]
    found += cards
    found += [cards[i] + " " + cards[i + 1] for i in range(len(cards) - 1)]
    for item in list(found):
        found += c.sentences(item)
    for item in list(found):
        bare = LANGUAGE_NOTE.sub("", item)
        if bare != item:
            found.append(bare)
    for item in list(found):
        bare = CAPTION.sub("", item).strip()
        if bare and bare != item:
            found.append(bare)
    seen, result = set(), []
    for item in found:
        item = item.strip()
        if item and item not in seen:
            seen.add(item)
            result.append(item)
    return result


def read_rows(path):
    """(kategori, metin) satırları; arayüz sayılan ama altyazısı ekranda okunan TV/reklam tablolarının satırları
    (speech_tables) "dialogue" olarak döner."""
    with open(path, encoding="utf-8", newline="") as stream:
        reader = csv.reader(stream, delimiter="\t")
        header = next(reader)
        group, table, category, text = (header.index(name) for name in ("group", "table", "category", "text"))
        rows = [(row[group], row[table], row[category], unescape(row[text]))
                for row in reader if len(row) > max(group, table, category, text)]
    spoken = speech_tables(rows)
    for g, t, cat, txt in rows:
        yield ("dialogue" if cat == "ui" and (g, t) in spoken else cat), txt


# Oyun içi televizyon haberleri, reklamlar ve radyo programları ekranda altyazıyla gösterilir ("Weazel News' Hannah Garcia
# caught up with him."), ama döküm bu tabloları "ui" sayar. Tablo bunlardansa: "core" dışında (oyunun ayar menüsü
# açıklamaları core'dadır), en az MIN_TABLE satır, satırların en az SPEECH_SHARE'i konuşma gibi (küçük harf, en az iki
# sözcük, biçim etiketi yok) ve en az FLOW_SHARE'i cümle akışında (noktalama ya da virgülle biter, ya da küçük harfle
# başlar). Eşya, hayvan ve kıyafet adı listeleri, görev hedefleri bu şartları tutmaz.
MIN_TABLE, SPEECH_SHARE, FLOW_SHARE = 5, 0.8, 0.6


def speech_tables(rows):
    tables = {}
    for g, t, cat, txt in rows:
        if cat == "ui" and g != "core":
            tables.setdefault((g, t), []).append(txt)

    def speech(txt):
        return "~" not in txt and "\n" not in txt and any(ch.islower() for ch in txt) and len(txt.split()) >= 2 \
            and len(txt) < 160

    def flow(txt):
        txt = txt.strip().rstrip("\"'”’)]♪ ")
        return bool(txt) and (txt[-1] in ".,!?…;:-—" or txt[0].islower())

    return {key for key, texts in tables.items() if len(texts) >= MIN_TABLE
            and sum(map(speech, texts)) >= SPEECH_SHARE * len(texts) and sum(map(flow, texts)) >= FLOW_SHARE * len(texts)}


def build(rows):
    """rows: (category, text). Döner: (sıralı anahtarlar, anahtar -> İngilizce [yalnız imza için], sayaçlar)."""
    english, stats = {}, {"rows": 0, "dialogue": 0, "skipped": 0}
    for category, text in rows:
        stats["rows"] += 1
        if category != "dialogue":
            continue
        stats["dialogue"] += 1
        variants = forms(text)
        if not variants:
            stats["skipped"] += 1
            continue
        for item in variants:
            k = c.key(item)
            if k is None:
                continue
            number = int(k, 16)
            # Aynı anahtarda en uzun metnin imzası kalır (canon aynı; fark yalnız noktalama).
            if number not in english or len(item) > len(english[number]):
                english[number] = item
    order = sorted(english)
    return order, english, stats


def encode(order, english, pack_id, title, source):
    keys = b"".join(k.to_bytes(8, "little") for k in order)
    return {"format": 1, "kind": "known", "id": pack_id, "title": title, "source": source, "count": len(order),
            # Uygulamalar MIN_LEN'den kısa satırda bulanık arama yapmaz; daha kısa imza yalnız dosyayı büyütür.
            "keys": base64.b64encode(keys).decode(), "fuzzy": c.fuzzy_index(order, english, c.MIN_LEN)}


def write(path, obj):
    data = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    output = os.fspath(path)
    directory = os.path.dirname(os.path.abspath(output))
    fd, staged = tempfile.mkstemp(prefix="." + os.path.basename(output) + ".", suffix=".tmp", dir=directory)
    try:
        with os.fdopen(fd, "wb") as stream:
            with gzip.GzipFile(filename=output, mode="wb", fileobj=stream, compresslevel=9, mtime=0) as f:
                f.write(data)
        os.replace(staged, output)
    finally:
        if os.path.exists(staged):
            os.unlink(staged)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dump", help="oyun metni dökümü (en-US.tsv)")
    parser.add_argument("out", help="çıktı (.json.gz)")
    parser.add_argument("--id", default="gta-6-known")
    parser.add_argument("--title", default="Grand Theft Auto VI (bilinen satırlar)")
    parser.add_argument("--source", default="gta6-text-lang en-US.tsv (Xbox 1.0.2.1)")
    args = parser.parse_args(argv)
    if not args.id.endswith("-known") or os.path.basename(args.out) != args.id + ".json.gz":
        parser.error("kimlik '-known' ile bitmeli ve dosya adı <kimlik>.json.gz olmalı")
    order, english, stats = build(read_rows(args.dump))
    write(args.out, encode(order, english, args.id, args.title, args.source))
    print(f"{stats['rows']} satır, {stats['dialogue']} diyalog, {stats['skipped']} altyazı değil; "
          f"{len(order)} anahtar → {args.out} ({os.path.getsize(args.out) / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()
