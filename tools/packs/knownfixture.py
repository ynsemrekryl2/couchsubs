# Ortak "bilinen satırlar" deneme verisi: core/Tests/CouchSubsCoreTests/Fixtures/known-lines.json (Mac/iPhone, Windows
# ve Android aynı sonucu vermeli). Satırlar bu betik için yazıldı; oyun dökümünden değil. Kümenin kendisi
# (knownlines.encode, bulanık imzalarıyla) "set" alanına gzip'siz yazılır; vakalar CASES ve PIPELINE'dadır.
# Kullanım: python3 tools/packs/knownfixture.py; sonra dosyayı couchsubs-android/app/src/test/resources/fixtures/'a kopyala.
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
repo = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
import knownlines as k

# Döküm biçiminde (kategori, metin): kart etiketleri, ses notu, dil notu, sosyal medya gönderisi.
ROWS = [
    ("dialogue", "Hey! Keep your eyes open!"),
    ("dialogue", "~sl:0:2.10~That's the motel over there. Nobody saw anything.~sl:0.50~We never found the money."),
    ("dialogue", "Okay."),
    ("dialogue", "Open!"),
    ("dialogue", "You got something you want to tell me?"),
    ("dialogue", "Stay close. Backup is on the way."),
    ("dialogue", "I told you we should have taken the boat."),
    # Önceki kartın süren cümlesi gibi küçük harfle başlayan kart (CardContinuation).
    ("dialogue", "and then they took the boat."),
    ("dialogue", "~tone~[grunts] ~tone~"),
    ("dialogue", "~t~In Spanish: Move your car, idiot."),
    ("dialogue", "You think this is a game? ~rp~Look around you."),
    ("dialogue", "Welcome to Vice Beach"),
    ("dialogue", "My bad, bro!"),
    ("dialogue", "A'ight!"),
    ("dialogue", "What up?"),
    ("dialogue", "Hey, keep it down.~n~~m~You keep it down, man."),
    ("dialogue", "~tone~[sighs] ~tone~You always do this."),
    ("dialogue", "Three days for you,"),
    ("dialogue", "Wait, wait a sec-"),
    ("dialogue", "Thanks for the ride."),
    ("dialogue", "What is going on here?"),
    ("dialogue", "Nice shoes."),
    ("dialogue", "A'ight, let's roll."),
    ("dialogue", "Free refill?"),
    ("dialogue", "And that's how we do business in this town"),
    ("dialogue", "Grand opening this weekend #ViceCityEats~n~~n~~m~Image Text: GRAND OPENING"),
    ("ui", "Sale"),
    ("ui", "NO PARKING"),
    ("ui", "New message from Lucia"),
]

CASES = [
    {"read": "You got something you want to tell me?", "text": "You got something you want to tell me?", "how": "exact"},
    {"read": "JASON: You got something you want to tell me?", "text": "JASON: You got something you want to tell me?", "how": "exact"},
    {"read": "Okay.", "text": "Okay.", "how": "exact"},
    {"read": "Lucia: Okay.", "text": "Lucia: Okay.", "how": "exact"},
    {"read": "okay", "text": None, "why": "kısa ve noktalamasız"},
    {"read": "Open!", "text": "Open!", "how": "exact"},
    {"read": "OPEN", "text": None, "why": "kısa, büyük harfli tabela"},
    {"read": "Sale", "text": None, "why": "arayüz satırı, kümede yok"},
    {"read": "NO PARKING", "text": None, "why": "arayüz satırı, kümede yok"},
    {"read": "[grunts]", "text": "[grunts]", "how": "exact"},
    {"read": "In Spanish: Move your car, idiot.", "text": "In Spanish: Move your car, idiot.", "how": "exact"},
    {"read": "Move your car, idiot.", "text": "Move your car, idiot.", "how": "exact"},
    {"read": "We never found the money.", "text": "We never found the money.", "how": "exact"},
    {"read": "That's the motel over there. Nobody saw anything. We never found the money.",
     "text": "That's the motel over there. Nobody saw anything. We never found the money.", "how": "exact"},
    {"read": "Okay. We never found the money.", "text": "Okay. We never found the money.", "how": "sentences"},
    {"read": "I told you we should have\ntaken the boat.", "text": "I told you we should have\ntaken the boat.", "how": "exact"},
    {"read": "VICE CITY PAWN\nI told you we should have taken the boat.", "text": "I told you we should have taken the boat.",
     "dropped": ["VICE CITY PAWN"], "how": "exact"},
    {"read": "I toId you we should have taken the boat.", "text": "I toId you we should have taken the boat.", "how": "corrected"},
    {"read": "I tolcl you we shouId have taken the boal.", "text": "I tolcl you we shouId have taken the boal.", "how": "fuzzy"},
    {"read": "You think this is a game? Look around you.", "text": "You think this is a game? Look around you.", "how": "exact"},
    {"read": "Grand opening this weekend", "text": None, "why": "sosyal medya gönderisi kümeye girmez"},
    {"read": "GRAND OPENING", "text": None, "why": "resim yazısı kümeye girmez"},
    {"read": "New message from Lucia", "text": None, "why": "arayüz satırı, kümede yok"},
    {"read": "Your package will arrive tomorrow morning.", "text": None, "why": "kümede yok"},
    # Yazı tanıma satır sonundaki "!"yi "l", "I", "1" ya da "|" okuyor (canlı GTA 6 denemesi).
    {"read": "My bad, brol", "text": "My bad, brol", "how": "corrected"},
    {"read": "A'ightl", "text": "A'ightl", "how": "corrected"},
    {"read": "A'ightI", "text": "A'ightI", "how": "corrected"},
    {"read": "A'ight|", "text": "A'ight|", "how": "corrected"},
    {"read": "A'IGHTL", "text": None, "why": "büyük harfte ünlem onarımı yok"},
    # Yazı tanıma kısa satırda boşluğu ve sondaki noktalamayı birlikte yutabiliyor (canlı GTA 6 denemesi).
    {"read": "Whatup", "text": "Whatup", "how": "corrected"},
    {"read": "Free refill", "text": None, "why": "doğru okunmuş tabela: düzeltme gerekmiyor, noktalamasız"},
    {"read": "Freerefill", "text": "Freerefill", "how": "corrected"},
    {"read": "WHATUP", "text": None, "why": "büyük harfli satıra boşluk düzeltmesi yok"},
    # İki konuşmacılı satır (dökümde ~n~~m~), ses notlu kart, virgül ya da tireyle biten kart.
    {"read": "Hey, keep it down.\nYou keep it down, man.", "text": "Hey, keep it down.\nYou keep it down, man.", "how": "exact"},
    {"read": "You keep it down, man.", "text": "You keep it down, man.", "how": "exact"},
    {"read": "You always do this.", "text": "You always do this.", "how": "exact"},
    {"read": "Three days for you,", "text": "Three days for you,", "how": "exact"},
    {"read": "Wait, wait a sec-", "text": "Wait, wait a sec-", "how": "exact"},
    # Yapışık çöp kırpılır; gösterilecek yazı kırpılmış hâlidir (konuşan adı kalır).
    {"read": "Thanks for the ride. SUNSHINE", "text": "Thanks for the ride.", "how": "corrected"},
    {"read": "What is going on here 742", "text": "What is going on here", "how": "corrected"},
    {"read": "TOW - ZONE - B Thanks for the ride.", "text": "Thanks for the ride.", "how": "corrected"},
    {"read": "Thanks for the ride. Blah", "text": "Thanks for the ride.", "how": "corrected"},
    {"read": "ạThanks for the ride.", "text": "Thanks for the ride.", "how": "corrected"},
    {"read": "JASON: Thanks for the ride. 55", "text": "JASON: Thanks for the ride.", "how": "corrected"},
    {"read": "Thanks for the ride.\nGAS STATION", "text": "Thanks for the ride.", "dropped": ["GAS STATION"], "how": "exact"},
    {"read": "GAS STATION 24", "text": None, "why": "kırpınca küçük harf kalmıyor"},
    # Altyazıya komşu kırıntı satırı (canlı GTA 6 denemesi: "ALO 344 / Let's get some new clothes."): yalnız altyazı kalır.
    {"read": "BOB\nI told you we should have taken the boat.", "text": "I told you we should have taken the boat.",
     "dropped": ["BOB"], "how": "exact"},
    {"read": "I VICE - ET\nALO 344\nI told you we should have taken the boat.", "text": "I told you we should have taken the boat.",
     "dropped": ["I VICE - ET", "ALO 344"], "how": "exact"},
    {"read": "ALO 344\nThanks for the ride. SUNSHINE", "text": "Thanks for the ride.", "dropped": ["ALO 344"], "how": "corrected"},
    # Kısa konuşma satırında tek harf düzeltmesi ve noktalamalı satırda boşluk düzeltmesi.
    {"read": "Nice shocs.", "text": "Nice shocs.", "how": "corrected"},
    {"read": "Nice shocs", "text": None, "why": "kısa ve noktalamasız"},
    {"read": "Aight, let's roll.", "text": "Aight, let's roll.", "how": "corrected"},
    {"read": "Welcome to Vice Beach", "text": None, "why": "beş sözcüğe kadar noktalamasız: tabela olabilir"},
    {"read": "WELCOME TO VICE BEACH", "text": None, "why": "büyük harfli noktalamasız"},
    {"read": "Welcome to Vice Beach.", "text": "Welcome to Vice Beach.", "how": "exact"},
    {"read": "LUCIA: Welcome to Vice Beach", "text": "LUCIA: Welcome to Vice Beach", "how": "exact"},
    {"read": "And that's how we do business in this town", "text": "And that's how we do business in this town", "how": "exact"},
    {"read": "AND THAT'S HOW WE DO BUSINESS IN THIS TOWN", "text": None, "why": "büyük harfli noktalamasız"},
    # Cümle cümle bulunan satırda bir cümlenin yapışık çöpü kırpılır (canlı GTA 6: "INTWS VC8 It's complicated. …").
    {"read": "INTWS VC8 Stay close. Backup is on the way.", "text": "Stay close. Backup is on the way.", "how": "sentences"},
]

# Altyazı hattı: küme kapısı açıkken (known) bilinmeyen okuma ne pakete ne motora gider; bilinen satır paketten ya da
# motordan gelir; bilinmeyen satırlar ortak havuza önerilmez. gate=false: kapı yok (bugünkü davranış).
PIPELINE = [
    {"name": "kapı açık: kümede olmayan satır atılır, bilinen satır pakette yoksa motora gider",
     "gate": True, "pack": {"Okay.": "Tamam."}, "frameMs": 100,
     "reads": [{"text": "Okay.", "times": 4}, {"text": "Your package will arrive tomorrow morning.", "times": 4},
               {"text": "Stay close. Backup is on the way.", "times": 4}],
     "expect": {"engineCalls": ["Stay close. Backup is on the way."],
                "shown": ["Tamam.", "Stay close. Backup is on the way."],
                "poolOffers": ["Stay close. Backup is on the way."], "minClears": 1, "skippedLog": True}},
    {"name": "kapı açık: altyazıyla aynı bloğa düşen tabela satırı atılır, altyazı çevrilir",
     "gate": True, "pack": {}, "frameMs": 100,
     "reads": [{"text": "VICE CITY PAWN\nI told you we should have taken the boat.", "times": 4}],
     "expect": {"engineCalls": ["I told you we should have taken the boat."],
                "shown": ["I told you we should have taken the boat."],
                "poolOffers": ["I told you we should have taken the boat."], "minClears": 0, "skippedLog": False}},
    {"name": "kapı açık: pakette olup kümede olmayan satır da gösterilmez",
     "gate": True, "pack": {"Your package will arrive tomorrow morning.": "Paketiniz yarın sabah gelecek."}, "frameMs": 100,
     "reads": [{"text": "Your package will arrive tomorrow morning.", "times": 4}],
     "expect": {"engineCalls": [], "shown": [], "poolOffers": [], "minClears": 0, "skippedLog": True}},
    {"name": "kapı açık: yapışık çöp kırpılır, motora kırpılmış yazı gider",
     "gate": True, "pack": {}, "frameMs": 100,
     "reads": [{"text": "Thanks for the ride. SUNSHINE", "times": 8}],
     "expect": {"engineCalls": ["Thanks for the ride."], "shown": ["Thanks for the ride."],
                "poolOffers": ["Thanks for the ride."], "minClears": 0, "skippedLog": False}},
    {"name": "kapı ve Yalnızca Oyun Paketi açık: oyun metnindeki satır pakette olmasa da motora gider",
     "gate": True, "packOnly": True, "pack": {"Okay.": "Tamam."}, "frameMs": 100,
     "reads": [{"text": "Okay.", "times": 4}, {"text": "Stay close. Backup is on the way.", "times": 4},
               {"text": "Your package will arrive tomorrow morning.", "times": 4}],
     "expect": {"engineCalls": ["Stay close. Backup is on the way."],
                "shown": ["Tamam.", "Stay close. Backup is on the way."],
                "poolOffers": ["Stay close. Backup is on the way."], "minClears": 1, "skippedLog": True}},
    {"name": "kapı yok, Yalnızca Oyun Paketi açık: pakette olmayan satır bugünkü gibi atılır",
     "gate": False, "packOnly": True, "pack": {"Okay.": "Tamam."}, "frameMs": 100,
     "reads": [{"text": "Okay.", "times": 4}, {"text": "Stay close. Backup is on the way.", "times": 4}],
     "expect": {"engineCalls": [], "shown": ["Tamam."],
                "poolOffers": ["Stay close. Backup is on the way."], "minClears": 1, "skippedLog": False}},
    {"name": "kapı açık: cümle cümle bulunan satırın yapışık çöpü motora gitmez",
     "gate": True, "pack": {}, "frameMs": 100,
     "reads": [{"text": "INTWS VC8 Stay close. Backup is on the way.", "times": 10}],
     "expect": {"engineCalls": ["Stay close. Backup is on the way."], "shown": ["Stay close. Backup is on the way."],
                "poolOffers": ["Stay close. Backup is on the way."], "minClears": 0, "skippedLog": False}},
    {"name": "kapı açık: ekrandaki satırın tanınmayan bozuk okunuşu ekrandaki çeviriyi silmez",
     "gate": True, "pack": {}, "frameMs": 100,
     "reads": [{"text": "Stay close. Backup is on the way.", "times": 4},
               {"text": "Stay clse Bckup is on th wy KEMUKAW Stay close. Backup is on the way.", "times": 4}],
     "expect": {"engineCalls": ["Stay close. Backup is on the way."],
                "shown": ["Stay close. Backup is on the way."],
                "poolOffers": ["Stay close. Backup is on the way."], "minClears": 0, "skippedLog": False,
                "maxClears": 0, "logContains": "ekrandaki çeviri kaldı"}},
    {"name": "kapı açık: atılan tabela sonraki kartın süren cümlesi sayılıp onunla çevrilmez",
     "gate": True, "pack": {}, "frameMs": 100,
     "reads": [{"text": "USED LEONIDA AUTO GREAT", "times": 4}, {"text": "and then they took the boat.", "times": 4}],
     "expect": {"engineCalls": ["and then they took the boat."], "shown": ["and then they took the boat."],
                "poolOffers": ["and then they took the boat."], "minClears": 0, "skippedLog": True}},
    {"name": "kapı yok: bütün satırlar bugünkü gibi çevrilir",
     "gate": False, "pack": {"Okay.": "Tamam."}, "frameMs": 100,
     "reads": [{"text": "Okay.", "times": 4}, {"text": "Your package will arrive tomorrow morning.", "times": 4}],
     "expect": {"engineCalls": ["Your package will arrive tomorrow morning."],
                "shown": ["Tamam.", "Your package will arrive tomorrow morning."],
                "poolOffers": ["Your package will arrive tomorrow morning."], "minClears": 0, "skippedLog": False}},
]


def main():
    order, english, _ = k.build(ROWS)
    known = k.encode(order, english, "gta-6-known", "Grand Theft Auto VI (bilinen satırlar)", "knownfixture.py")
    about = ("Bilinen satırlar kapısı (KnownLines): GTA 6'da altyazı alanında okunan yazı oyun dökümünün diyalog "
             "satırlarında yoksa gösterilmez. set: tools/packs/knownfixture.py ile ROWS'tan üretilen küme "
             "(knownlines.py biçimi, gzip'siz). cases: KnownLines.check(read) → text (null: atılır), dropped (atılan "
             "satırlar, yoksa boş), how (exact/sentences/corrected/fuzzy). pipeline: PackOnly testindeki gibi okumalar; "
             "gate doğruysa hat küme kapısıyla kurulur; poolOffers: ortak havuza önerilen satırlar; skippedLog: günlükte "
             "'oyun metninde yok, atlandı'; maxClears (varsa): en çok ekran temizleme; logContains (varsa): günlükte geçen yazı. Mac/iPhone KnownLinesTests.swift, Windows KnownLinesTests.cs ve Android "
             "KnownLinesTest.kt bu dosyayı okur.")
    out = os.path.join(repo, "core", "Tests", "CouchSubsCoreTests", "Fixtures", "known-lines.json")
    with open(out, "w", encoding="utf-8") as f:
        json.dump({"about": about, "set": known, "cases": CASES, "pipeline": PIPELINE}, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print(f"{len(order)} anahtar, {len(CASES)} vaka, {len(PIPELINE)} hat vakası → {out}")


if __name__ == "__main__":
    main()
