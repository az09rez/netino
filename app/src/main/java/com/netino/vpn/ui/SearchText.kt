package com.netino.vpn.ui

/**
 * Text matching for the settings search. Plain Kotlin (no Android), so it can be tried on its own.
 *
 * Persian is typed in many ways: Arabic ي / ك, half-spaces or none ("وای‌فای", "وای فای", "وایفای"), آ or ا,
 * Persian or Latin digits. All of them are brought to one form before comparing.
 */
object SearchText {

    /** One spelling, lower case, words separated by single spaces; half-spaces become [half]. */
    fun normalize(s: String, half: String = " "): String {
        val out = StringBuilder(s.length)
        for (c in s.lowercase(java.util.Locale.ROOT)) when (c) {
            'ي', 'ى', 'ئ' -> out.append('ی')
            'ك' -> out.append('ک')
            'آ', 'أ', 'إ', 'ٱ' -> out.append('ا')
            'ؤ' -> out.append('و')
            'ة', 'ۀ', 'ە' -> out.append('ه')
            '\u200c', '\u200d' -> out.append(half)
            'ـ', '\u200e', '\u200f' -> {}
            in '۰'..'۹' -> out.append('0' + (c - '۰'))
            in '٠'..'٩' -> out.append('0' + (c - '٠'))
            else -> when {
                c in '\u064b'..'\u065f' || c == '\u0670' -> {}   // vowel marks, hamza above (ۀ as two characters)
                c.isLetterOrDigit() -> out.append(c)
                else -> out.append(' ')
            }
        }
        return out.toString().trim().replace(SPACES, " ")
    }

    private val SPACES = Regex(" +")

    /** Words people add around what they look for ("تنظیمات DNS"); ignored unless there is nothing else. */
    private val FILLER = setOf("تنظیم", "تنظیمات", "بخش", "گزینه", "setting", "settings", "option",
        "از", "و", "در", "به", "با", "را", "رو", "برای", "چطور", "چگونه", "کجا", "کجاست", "how", "where", "of", "the", "to", "for", "and", "vpn").map { normalize(it) }.toSet()

    /** A searchable piece of text; [parts] are separate phrases (keywords), never matched across each other. */
    class Field(parts: List<String>) {
        constructor(text: String) : this(listOf(text))

        /** Every word, with half-spaces both as spaces and as nothing. */
        private val words = parts.flatMap { p -> (normalize(p) + " " + normalize(p, "")).split(' ') }.filter { it.isNotEmpty() }.distinct()
        private val solid = parts.map { normalize(it).replace(" ", "") }

        /** 2 = a word starts with it, 1 = inside a word, 0 = not there. One or two letters only count as (the start of) a word. */
        fun word(t: String, typing: Boolean): Int = when {
            t.length <= 2 && !typing -> if (words.any { it == t }) 2 else 0
            words.any { it.startsWith(t) } -> 2
            t.length > 2 && words.any { t in it } -> 1
            else -> 0
        }

        /** The whole query without its spaces: 3 = a phrase is exactly it, 2 = starts with it, 1 = contains it. */
        fun phrase(q: String): Int = when {
            q.length < 2 -> 0
            solid.any { it == q } -> 3
            solid.any { it.startsWith(q) } -> 2
            q.length >= 4 && solid.any { q in it } -> 1
            else -> 0
        }
    }

    /** What is searched of one result: its name, other names for it, where it is, and what it does. */
    class Doc(val title: Field, val keywords: Field, val place: Field, val desc: Field)

    /** How well [doc] answers [query]; 0 = not at all. Every word must be found somewhere; with [loose], half of them. */
    fun score(query: String, doc: Doc, loose: Boolean = false): Int {
        val all = normalize(query).split(' ').filter { it.isNotEmpty() }
        val tokens = all.filter { it !in FILLER }.ifEmpty { all }
        if (tokens.isEmpty()) return 0
        val solid = tokens.joinToString("")
        val phrase = maxOf(doc.title.phrase(solid) * 40, doc.keywords.phrase(solid) * 30)
        var sum = 0
        var missing = 0
        tokens.forEachIndexed { i, t ->
            val typing = i == tokens.lastIndex
            val best = maxOf(doc.title.word(t, typing) * 10, doc.keywords.word(t, typing) * 8, doc.place.word(t, typing) * 3, doc.desc.word(t, typing) * 2)
            if (best == 0) missing++
            sum += best
        }
        if (if (loose) missing * 2 > tokens.size else missing > 0) return phrase
        return phrase + sum / tokens.size
    }
}
