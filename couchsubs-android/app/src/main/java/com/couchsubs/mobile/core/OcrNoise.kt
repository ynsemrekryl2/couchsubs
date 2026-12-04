// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

/**
 * Süslü yazı tiplerinde, solan ya da titreyen altyazıda yazı tanıma bazı sözcükleri harf, rakam ve simge karışımı
 * çöpe çevirir ("ou$3e", "waters2aljd"). Sözcük ortasında simge ya da harflerle rakamların iç içe geçtiği parçalar
 * atılır; gerçek bir sözcüğe yapışmış çöp sözcükten ayrılır. "PS5", "R2", "2nd", "100m", "$500" gibi olağan biçimler
 * korunur (Mac ve Windows'taki OcrNoise ile aynı kurallar).
 */
object OcrNoise {
    private const val SYMBOLS = "$@#%^*_=|\\~<>{}¢£¥§©®°±µ¶¤"
    private val leadingNumber = Regex("^\\d+(?:m|km|ft|yd)?[.?!:;]?$")
    private val usual = Regex(
        "^(?:[A-Za-z]{1,4}\\d{1,4}|\\d+(?:st|nd|rd|th|s|k|K|m|km|kg|cm|mm|p|x|fps|hp|HP|XP|xp|v|V|D|d)|[xX]\\d{1,3}|\\d+[.,]\\d+[A-Za-z]{0,3}|\\d{1,2}[:.]\\d{2}(?:am|pm|AM|PM)?)$"
    )

    /** [keepIdentifiers]: oyun telefonundaki kullanıcı adı ve etiketler ("@vice.305", "#NightRide", "2gether") çöp sayılmaz. */
    fun clean(line: String, keepIdentifiers: Boolean = false): String {
        val kept = mutableListOf<String>()
        val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
        for ((index, token) in tokens.withIndex()) {
            // Kumanda simgesinin yeri (ButtonIcons.MARKER) çöp değildir.
            // Telefonda ([keepIdentifiers]) tek başına para simgesi mesajın parçasıdır ("$ in your mailbox"; beta.100'de
            // listede "$" düşüyordu).
            if (token[0] == ButtonIcons.MARKER ||
                (keepIdentifiers && (GamePhoneText.containsIdentifier(token) || GamePhoneText.isWrittenChatWord(token) ||
                    (token.codePointCount(0, token.length) == 1 &&
                        Character.getType(token.codePointAt(0)) == Character.CURRENCY_SYMBOL.toInt())))) {
                kept.add(token)
                continue
            }
            val (lead, core, trail) = split(token)
            // Konuşmanın başında kesmeyle okunan "'II" "I'll"dır (isMisreadIll).
            if (trail.isEmpty() && isMisreadIll(lead, core) && index + 1 < tokens.size &&
                tokens[index + 1].firstOrNull { it.isLetter() }?.isLowerCase() == true &&
                (kept.isEmpty() || kept.last().last() in ":.?!…")
            ) {
                kept.add(lead.dropLast(1) + "I'll")
                continue
            }
            // Tek başına "l" ya da "|" çoğu zaman yanlış okunmuş "I"dır; ardından küçük harfle başlayan sözcük yoksa
            // ve token ?/! ile bitmiyorsa altyazı kutusunun kenarı olabilir.
            val pronoun = misreadI(core)
            if (pronoun != null) {
                val next = if (index + 1 < tokens.size) tokens[index + 1].firstOrNull { it.isLetter() } ?: '\u0000' else '\u0000'
                val endsQuestionOrExclamation = trail.any { it == '?' || it == '!' }
                if (pronoun != "I" || next.isLowerCase() || endsQuestionOrExclamation) kept.add(lead + pronoun + trail)
                continue
            }
            // Yalnız "?!", ".", "," gibi işaretlerden oluşan parça: satır başında ya da cümle bittikten sonra yazı tanımanın
            // uydurmasıdır; sözcükten ayrı düşmüşse sözcüğe yapışır ("going ?!").
            if (core.isEmpty() && isStrayPunctuation(token)) {
                if (kept.isNotEmpty() && kept.last().last() !in ".?!…,;:") kept[kept.size - 1] = kept.last() + token
                continue
            }
            // Harfsiz, rakamsız ve yalnız simgeden oluşan parça ("_", "~", "=") yazı tanımanın uydurmasıdır: renkli
            // sözcüğün açık zeminde kaybolan harfleri "_" okunuyordu ("Get in the _ eedboat", GitHub #854, GTA 6).
            if (isSymbolOnly(core)) {
                if (trail.isNotEmpty() && kept.isNotEmpty()) kept[kept.size - 1] = kept.last() + trail
                continue
            }
            val fixed = cleanCore(core)
            if (fixed != null) kept.add(lead + fixed + trail)
            // Atılan çöpün ardındaki noktalama cümleye aittir ("ou$3e," → virgül kalır).
            else if (trail.isNotEmpty() && kept.isNotEmpty()) kept[kept.size - 1] = kept.last() + trail
        }
        // Altyazının yanındaki göstergenin sayısı satırın başına yapışıyor ("9? We'll lose", "23m CESARE: Here!").
        if (kept.size >= 3 && leadingNumber.matches(kept[0]) && kept[1][0].isUpperCase()) kept.removeAt(0)
        val cleaned = kept.joinToString(" ")
        return if (keepIdentifiers) cleaned else withoutLeadingMark(cleaned)
    }

    /** Konuşma işaretinin okunuşunda geçen dik çizgi benzeri imler ("II", "ll", "|", "1", "!"). */
    private const val STROKES = "Il|1i!¦"
    /** Konuşma işaretinin okunuşuna yapışan noktalama (";I..", ".1", "I'll"). */
    private const val MARK_PUNCTUATION = ".,;:'’`"
    /** Madde ve daire imleri. */
    private const val BULLETS = "•·●○◦▪■□►▶◆◇"
    /** İşaretin okunuşuna yapışan tire, alt çizgi ve çift tırnak (".1-", "1_•", "lil.--", "Ill..\""; #1443 beta.113). */
    private const val MARK_JUNK = "-_\"“”–—"
    /**
     * Simgenin okunuşu olan tek küçük harf ("e Please text me...", "j Your c", "b Bucke"; #1443 beta.116). Tek başına
     * sözcük olan harfler ("a", "o", "y", "u") ve "I"nın okunuşları ("i", "l") yok.
     */
    private const val GLYPH_LETTERS = "bcdefghjkmnpqrstvwxz"

    /**
     * Satır başındaki konuşma işaretinin yazıya dönmüş hali atılır: GTA 6 konuşan kişinin altyazısının soluna çubuk ya da
     * daire simgesi koyuyor, yazı tanıma onu "II", "ill .1", ";I..", "I'll", "0", "•" okuyordu ("II Let's go."). Bu hali
     * ayrı çevriliyor, TV'de cümlenin başında "II" görünüyor, aynı replik iki kez çevrilip işaretli ve işaretsiz okunuşu
     * birbirinin yerine geçiyordu (GitHub #1443). Yalnız satırın başındaki en çok üç parça ve ardından büyük harfle başlayan
     * cümle (en az bir küçük harfli sözcüğüyle; "II Fast Furious" gibi başlık kalır) varsa atılır. Satır ortasındaki "II"
     * ("Mafia II") dokunulmaz; tek başına "I" ancak renkli adın okunuşuysa atılır ([nameMark], #1576); "0"/"O"/"1" ancak cümle noktalamayla bitiyorsa işarettir. Ayrı okunan
     * işaret parçası cümleye satır birleşince yapışır; altyazı hattı birleşmiş satırda da uygular ([Reading.withoutLeadingMarks]).
     * Mac/iPhone (OcrNoise.withoutLeadingMark) ve Windows (OcrNoise.WithoutLeadingMark) aynı kuralı uygular.
     */
    fun withoutLeadingMark(line: String): String {
        val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
        // Konuşan adına yapışık açılan parantez ("[Billy: Holy shit."; #1576 beta.121): işaret adın önüne yapışmış.
        if (tokens.size > 1 && isBracketedLabel(tokens[0])) return (listOf(tokens[0].drop(1)) + tokens.drop(1)).joinToString(" ")
        var marks = if (tokens.size >= 3 && tokens[0] == "I" && tokens[1] == "I") 2 else 0
        var digit = false
        while (marks < 4 && marks < tokens.size - 1) {
            val kind = leadingMark(tokens[marks]) ?: nameMark(tokens, marks) ?: break
            digit = digit || kind
            marks++
        }
        if (marks == 0) return line
        // "Yr. Y o, what's up": adın kırıntısından sonraki "Y" küçük harfle süren sözcüğün ("Yo") baş harfidir (#1576).
        if (marks > 1 && tokens[marks - 1] == "Y" && tokens[marks].firstOrNull { it.isLetter() }?.isLowerCase() == true) marks--
        val rest = tokens.drop(marks)
        val first = rest[0]
        val letter = first.firstOrNull { it.isLetter() } ?: return line
        if (!letter.isUpperCase() || first.trimStart('"', '\'', '“', '‘', '(', '[', '¿', '¡').firstOrNull() != letter) return line
        val speaker = first.endsWith(':')
        if (!speaker && first.none { it.isLowerCase() } && first.count { it.isLetter() } > 1) return line
        if (rest.size > 1 && !speaker && rest.drop(1).none { word -> word.firstOrNull { it.isLetter() }?.isLowerCase() == true }) return line
        if (digit && !SubtitleStabilizer.endsSentence(line)) return line
        return rest.joinToString(" ")
    }

    /** Parça konuşma işaretinin okunuşu mu: null değil; true ise rakam ya da daire ("0", "O", "1"). */
    private fun leadingMark(token: String): Boolean? {
        if (token.all { it in BULLETS }) return false
        if (token == "0" || token == "O") return true
        if (token.length == 1 && token[0] in GLYPH_LETTERS) return false
        val strokes = token.filter { it !in MARK_PUNCTUATION && it !in BULLETS && it !in MARK_JUNK }
        if (strokes.isEmpty() || strokes.length > 3 || !strokes.all { it in STROKES }) return null
        // Tek başına "I" zamirdir; önünde noktalama varsa (";I..") işarettir. Tırnakla başlayan "I" (alıntı) ve tireyle
        // kekeleyen "I-I" zamirdir.
        if (strokes == "I" && (token[0] == 'I' || token[0] == '"' || token[0] == '“')) return null
        if (isStutter(token)) return null
        // Tire, alt çizgi, tırnak ya da madde imi yapışmış "1" sayı değil işarettir (".1-", "1_•"): cümle sonu aranmaz.
        val junk = token.any { it in BULLETS || it in MARK_JUNK }
        return !junk && strokes.all { it == '1' }
    }

    /** Tireyle kekeleyen zamir ("I-I", "I-I-I,"); "II-I" kekeleme değil işarettir (#1576). */
    private fun isStutter(token: String): Boolean {
        val core = token.trimEnd('.', ',', ';', ':', '!', '?')
        if (core.length < 3 || core.length % 2 == 0) return false
        return core.withIndex().all { (i, c) -> if (i % 2 == 0) c == 'I' else c == '-' || c == '–' || c == '—' }
    }

    /**
     * Satır başında kendi başına işaret olan kırıntı: tek açılan parantez ("( Niggas..."), noktalamalı simge harfi ("h:",
     * "f.", "h'", "N'"), tek kapanan parantez ya da kesme (") What the hell", "' Eat my…"), açılan parantezli çizgi
     * ("(III"), renkli adın "Y" okunuşu ("Y", "(Y.", "yr", [isNameRemnant]) ya da başka bir işaretten sonra gelen tire
     * ("I - We can..."). En çok dört parça atılır ("k' ) N' v You a bitch…", #1576 beta.121).
     */
    private fun isLooseMark(token: String, afterMark: Boolean): Boolean {
        if (token in listOf("(", "[", ")", "]", "'", "’")) return true
        if (afterMark && token.isNotEmpty() && token.all { it == '-' || it == '–' || it == '—' }) return true
        if (isNameRemnant(token, afterMark)) return true
        // Açılan parantezli çizgi ("(III There's…") ve kesmeli büyük simge harfi ("N'"; #1576 beta.121).
        if (token.length in 3..4 && token[0] == '(' && token.drop(1).all { it in STROKES }) return true
        if (token.length == 2 && token[0].lowercaseChar() in GLYPH_LETTERS && (token[1] == '\'' || token[1] == '’')) return true
        if (token.length < 2 || token[0] !in GLYPH_LETTERS) return false
        return token.drop(1).all { it in ".,;:'’" }
    }

    /** Büyük harfle başlayıp iki noktayla biten tek sözcüklü ad ("Lucia:", "Bae-Luxe:"). */
    private fun isBareLabel(token: String): Boolean {
        if (token.length < 3 || token.last() != ':' || !token[0].isUpperCase()) return false
        val body = token.substring(1, token.length - 1)
        return body.all { it.isLetter() || it in "'’.-" } && body.any { it.isLowerCase() }
    }

    /** Açılan parantez yapışmış konuşan adı ("[Billy:", "(Lucia:"); kapanan parantez yok. */
    private fun isBracketedLabel(token: String): Boolean =
        token.length >= 4 && (token[0] == '[' || token[0] == '(') && isBareLabel(token.drop(1))

    /**
     * Renkli konuşan adının (Roxy, Bae-Luxe…) "Y", "Y.", "(Y.", "yr", "Yr." okunuşu (#1576 beta.121, GTA 6: "Y Stupid-ass
     * nigga.", "yr Stupid-ass nigga.", "(Y. He gonna have to…", "h' y Ay, real-ass…"). Küçük "y" yalnız başka bir işaretten
     * sonra kırıntıdır ("y" İspanyolcada sözcüktür). Ardından küçük harfle süren okuma ("Y o, I got…", "Y up.", "Y ago:")
     * adın ya da sözcüğün bölünmüş halidir; withoutLeadingMark onu büyük harf koşuluyla korur. Mac/iPhone
     * (OcrNoise.isNameRemnant) ve Windows (OcrNoise.IsNameRemnant) aynı kuralı uygular.
     */
    private fun isNameRemnant(token: String, afterMark: Boolean): Boolean {
        val core = token.trimStart('(').trimEnd('.', ',', ';', ':', '\'', '’')
        return core == "Y" || core == "Yr" || core == "yr" || (afterMark && token == "y")
    }

    /**
     * Renkli konuşan adının "I", "I.", "I:", "I.-", "I," okunuşu (#1576 beta.120, GTA 6: "I. How you know...", "I: Yeah,
     * all the way...", "I - They gotta be tracking it!", "I Them sneakers sold out..."). Ardından (başka işaretler atlanarak)
     * büyük harfle başlayan ve zamir "I" olmayan sözcük gelirse işarettir; "I," ancak hemen ardından işaret gelirse ("I,
     * Ili. You see..."; "I, for one" ve "I, Jason" kalır). Kekeleyen "I-I" ve "I - I don't know." dokunulmaz.
     * Mac/iPhone (OcrNoise.nameMark) ve Windows (OcrNoise.NameMark) aynı kuralı uygular.
     */
    private fun nameMark(tokens: List<String>, index: Int): Boolean? {
        val token = tokens[index]
        if (isLooseMark(token, index > 0)) return false
        // Konuşan adının önündeki tek büyük simge harfi ("J Lucia: All that,"; #1576 beta.121).
        if (token.length == 1 && token[0].isUpperCase() && token[0].lowercaseChar() in GLYPH_LETTERS &&
            index + 1 < tokens.size && isBareLabel(tokens[index + 1])) return false
        // Renkli adın "It:" okunuşu ("It: Oh, fuck."; #1677 beta.122, GTA 6): ardından büyük harfle başlayan sözcük
        // gelirse işarettir. Ad sanılınca TV'de cümlenin başında "It:" görünüyordu.
        if (token == "It:" || token == "lt:") {
            val first = tokens.getOrNull(index + 1)?.trimStart('"', '\'', '“', '‘')?.firstOrNull() ?: return null
            return if (first.isLetter() && first.isUpperCase()) false else null
        }
        if (token[0] != 'I' || !token.drop(1).all { it in ".,;:-–—" }) return null
        var next = index + 1
        while (next < tokens.size && (leadingMark(tokens[next]) != null || isLooseMark(tokens[next], true))) next++
        if (next >= tokens.size) return null
        if (token == "I," && next == index + 1) return null
        val word = tokens[next]
        if (word == "I" || listOf("I'", "I’", "I-", "I–", "I—").any { word.startsWith(it) }) return null
        val letter = word.trimStart('"', '\'', '“', '‘').firstOrNull() ?: return null
        return if (letter.isLetter() && letter.isUpperCase()) false else null
    }

    /** Bir okumanın ne kadar sözcük gibi göründüğü; aynı karenin iki okumasından iyisini seçmek için. */
    fun score(text: String): Int {
        var score = 0
        for (token in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val core = split(token).second
            val letters = core.filter { it.isLetter() }
            if (letters.isEmpty()) continue
            val clean = cleanCore(core) == core && normalCase(core) && core.none { it in "[]()" } && !vowelless(letters)
            score += if (clean) letters.length else -2 * letters.length
        }
        return score
    }

    /**
     * Okuma çöp gibi mi: harflerinin altıda birinden çoğu bozuk sözcüklerde (karışık büyük-küçük harf, simge, ünlüsüz
     * "Gtt"). Altyazılar geçişte birbirinin üstüne solarken yazı tanıma iki satırı karıştırıp noktayla biten bir çöp
     * okuyabiliyor ("Gtt solkolfege."); nokta yüzünden ilk karede çevrilmesin (Mac: OcrNoise.looksGarbled).
     */
    fun looksGarbled(text: String): Boolean {
        var good = 0
        var bad = 0
        for (token in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val core = split(token).second
            val letters = core.filter { it.isLetter() }
            if (letters.isEmpty()) continue
            val clean = cleanCore(core) == core && normalCase(core) && core.none { it in "[]()" } && !vowelless(letters)
            if (clean) good += letters.length else bad += letters.length
        }
        return bad * 6 > good + bad
    }

    /**
     * Kapanmayan köşeli ya da normal parantezle bölünmüş okuma ("One [Ikan Ipufl", "ne [Ikan Ipufla"): yazı tanıma Türkçe
     * "Ç"yi "[" ya da "(" okuyor (PS5'in Türkçe menüsü "Öne Çıkan İpuçları"). Satırda karşılığı olmayan, büyük harfle
     * başlayan sözcüğe yapışık açılış parantezi taşıyan sözcük bozuk sayılır; eşik [looksGarbled] ile aynıdır (harflerin
     * altıda birinden çoğu bozuk sözcüklerde). Kapanan parantez ("[Laughs] Come here.") etkilenmez. Yalnız çevirmene
     * gidecek kararlı satırda kullanılır (Mac: OcrNoise.looksBracketGarbled, Windows: LooksBracketGarbled).
     */
    fun looksBracketGarbled(text: String): Boolean {
        val trimmed = text.trim()
        var good = 0
        var bad = 0
        var bracketed = false
        for (token in trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val core = split(token).second
            val letters = core.filter { it.isLetter() }
            if (letters.isEmpty()) continue
            val open = token.length > 1 && (token[0] == '[' || token[0] == '(') && token[1].isLetter() && token[1].isUpperCase() &&
                !trimmed.contains(if (token[0] == '[') ']' else ')')
            if (open) bracketed = true
            val clean = !open && cleanCore(core) == core && normalCase(core) && core.none { it in "[]()" } && !vowelless(letters)
            if (clean) good += letters.length else bad += letters.length
        }
        return bracketed && bad * 6 > good + bad
    }

    /** Parça yalnız simgelerden mi oluşuyor (harf ve rakam yok, en az bir [SYMBOLS] imi). */
    private fun isSymbolOnly(core: String) =
        core.isNotEmpty() && core.none { it.isLetter() || TextMatch.isNumber(it) } && core.any { it in SYMBOLS }

    /**
     * Satır bir okuma kırıntısı mı: altyazı ya da görev değil, ekrandaki küçük bir göstergenin ya da solan satırın yazı
     * tanımadan kalan parçası ("one ready.", "ar.", "kulak"). En çok üç sözcüklü ve küçük harfle (ya da harf dışı bir
     * imle) başlayan, ya da hiç gerçek sözcük (en az iki harfli, ünlü taşıyan) taşımayan, ya da çöp gibi okunan satır.
     * Büyük harfle başlayan kısa konuşma ("Go!", "Okay.") kırıntı değildir. Kırıntı yanındaki uzun konuşmayı "eski"
     * gösterip altyazıdan attırmaz, görev satırı da sayılmaz ([StickyRows], [MissionLine]; GitHub #854, #882).
     * Mac/iPhone (OcrNoise.isCrumb) ve Windows (OcrNoise.IsCrumb) aynı kuralı uygular.
     */
    fun isCrumb(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return true
        if (looksGarbled(trimmed)) return true
        val words = trimmed.split(Regex("\\s+")).filter { word -> word.any { it.isLetter() } }
        if (words.size > 3) return false
        val first = trimmed.firstOrNull { it.isLetter() || TextMatch.isNumber(it) }
        if (first != null && !(first.isLetter() && first.isUpperCase())) return true
        return words.none { word ->
            val letters = word.filter { it.isLetter() }.lowercase()
            letters.length >= 2 && letters.any { it in "aeiouyäöüıàáâèéêìíîòóôùúû" }
        }
    }

    /**
     * Sözcük (harfleri) İngilizcede bir sözcük olamaz: ünlüsüz ([vowelless]), İngilizcede hiç yan yana gelmeyen iki harf
     * taşıyor ("ijz": "jz") ya da harf-rakam/simge karışık. Yalnız aynı satırın iki okumasından hangisinin bozuk olduğuna
     * karar verirken kullanılır ([SubtitleStabilizer]); tek başına satır atmaz.
     */
    fun isNonWord(word: String): Boolean {
        val core = split(word).second
        val letters = core.filter { it.isLetter() }
        if (letters.length < 2) return false
        if (cleanCore(core) != core || vowelless(letters)) return true
        return letters.lowercase().zipWithNext { a, b -> "$a$b" }.any { it in impossiblePairs }
    }

    /** İngilizce sözcüklerde yan yana gelmeyen harf çiftleri (yazı tanımanın "lives" → "Ijz" gibi uydurmalarında çıkar). */
    private val impossiblePairs = setOf(
        "bx", "cj", "cv", "cx", "dx", "fq", "fx", "gq", "gx", "hx", "jc", "jf", "jg", "jq", "js", "jv", "jw", "jx", "jz",
        "kq", "kx", "mx", "px", "pz", "qb", "qc", "qd", "qf", "qg", "qh", "qj", "qk", "ql", "qm", "qn", "qp", "qr", "qs",
        "qt", "qv", "qw", "qx", "qy", "qz", "sx", "vb", "vf", "vh", "vj", "vm", "vp", "vq", "vw", "vx", "wx", "xj", "xx",
        "zj", "zq", "zx",
    )

    /** Üç ve daha çok harfli, ünlüsüz ve kısaltma olmayan (tümü büyük harf değil) sözcük: İngilizcede olmaz ("Gtt", "rnnk"). */
    private fun vowelless(letters: String): Boolean =
        letters.length >= 3 && !letters.all { it.isUpperCase() } && letters.lowercase().none { it in "aeiouyäöüıàáâèéêìíîòóôùúû" } &&
            collapsed(letters.lowercase()) !in interjections

    /** Ünlüsüz ama gerçek ünlemler ("Hmm", "Shh", "Brr", "Grr", "Psst", "Pfft", "Mmm", "Zzz", "Tsk"); art arda tekrarlar tek harf sayılır. */
    private val interjections = setOf("hm", "m", "sh", "br", "gr", "pst", "pft", "tsk", "hrm", "z", "pht")

    private fun collapsed(text: String): String {
        val result = StringBuilder()
        for (character in text) if (result.isEmpty() || result.last() != character) result.append(character)
        return result.toString()
    }

    private fun normalCase(core: String): Boolean {
        val letters = core.filter { it.isLetter() }
        if (letters.all { it.isUpperCase() } || letters.drop(1).all { it.isLowerCase() }) return true
        return letters.drop(1).count { it.isUpperCase() } == 1 && letters.count { it.isLowerCase() } >= 2
    }

    /**
     * Kesmeyle başlayan iki ya da üç dik çizgi ("'II", "'ll", "'Il", "’lI", "'III"; #1576 beta.121):
     * yazı tanıma "I'll"ın baştaki "I"sını kaçırıp kesmeden
     * sonraki "ll"yi "II" okuyor ("Stranger: 'II bet you did.", GitHub #1443, beta.113 Windows günlüğü). Yalnız konuşmanın
     * başında (satır başı, konuşan adından ya da cümle sonundan sonra), ardında küçük harfle başlayan sözcük varsa "I'll"
     * yazılır; kesmesiz "II"/"Il" ("Il est", "Mafia II") ve büyük harfle süren satır (konuşma işareti,
     * [withoutLeadingMark]) dokunulmaz. Mac/iPhone (OcrNoise.isMisreadIll) ve Windows (OcrNoise.IsMisreadIll) aynı.
     */
    private fun isMisreadIll(lead: String, core: String): Boolean =
        lead.isNotEmpty() && (lead.last() == '\'' || lead.last() == '’') && core.length in 2..3 &&
            core.all { it == 'I' || it == 'l' || it == '|' }

    /** "l", "|", "l'm", "|'ll" → "I", "I'm", "I'll" (null: böyle bir okuma değil). */
    private fun misreadI(core: String): String? {
        if (core.isEmpty() || (core[0] != 'l' && core[0] != '|')) return null
        if (core.length == 1) return "I"
        if ((core[1] != '\'' && core[1] != '’') || core.substring(2) !in setOf("m", "ll", "ve", "d")) return null
        return "I" + core.substring(1)
    }

    /** Yalnız ? ! . , ; : işaretlerinden oluşan parça; üç nokta ("...") gerçek noktalamadır. */
    private fun isStrayPunctuation(token: String) =
        token.isNotEmpty() && token.all { it in "?!.,;:" } && !(token.length >= 2 && token.all { it == '.' })

    /** Sözcüğün kendisi; null ise tamamen çöptür. */
    private fun cleanCore(core: String): String? {
        val letters = core.count { it.isLetter() }
        val digits = core.count(TextMatch::isNumber)
        val hasSymbol = core.any { it in SYMBOLS }
        if (letters == 0) return core
        if (!hasSymbol && digits == 0) return core
        if (!hasSymbol && isUsualMix(core)) return core
        // Gerçek sözcüğe yapışmış çöp: baştaki en az 3 harf korunur ("waters2aljd" → "waters").
        val prefix = core.takeWhile { it.isLetter() || it == '\'' || it == '’' || it == '-' }
        return if (prefix.count { it.isLetter() } >= 3) prefix else null
    }

    private fun isUsualMix(core: String) = core.split('-').all { part -> part.none(TextMatch::isNumber) || usual.matches(part) }

    /** .NET'teki char.IsPunctuation / char.IsSymbol. */
    private fun isEdge(c: Char): Boolean {
        if (c in SYMBOLS) return false
        val type = Character.getType(c).toByte()
        val punctuation = type == Character.CONNECTOR_PUNCTUATION || type == Character.DASH_PUNCTUATION ||
            type == Character.START_PUNCTUATION || type == Character.END_PUNCTUATION ||
            type == Character.INITIAL_QUOTE_PUNCTUATION || type == Character.FINAL_QUOTE_PUNCTUATION ||
            type == Character.OTHER_PUNCTUATION
        val symbol = type == Character.MATH_SYMBOL || type == Character.CURRENCY_SYMBOL ||
            type == Character.MODIFIER_SYMBOL || type == Character.OTHER_SYMBOL
        return punctuation || symbol || c in "\"'“”‘’«»()[]"
    }

    private fun split(token: String): Triple<String, String, String> {
        var start = 0
        var end = token.length
        while (start < end && isEdge(token[start])) start++
        while (end > start && isEdge(token[end - 1])) end--
        return Triple(token.substring(0, start), token.substring(start, end), token.substring(end))
    }
}
