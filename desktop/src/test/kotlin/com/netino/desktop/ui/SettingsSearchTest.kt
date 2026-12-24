package com.netino.desktop.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsSearchTest {
    @Test fun spellingsAndDigitsFold() {
        val card = both("اشتراک گوشی کانفیگ پورت 10811", "share phone port 10811")
        assertTrue(matches("كانفيگ", card), "Arabic kaf and yeh find the Persian spelling")
        assertTrue(matches("۱۰۸۱۱", card), "Persian digits find Latin ones")
        assertTrue(matches("PHONE", card))
        assertTrue(matches("", card))
        assertFalse(matches("تونل", card))
        assertTrue(matches("گوشی پورت", card), "every word must appear")
        assertFalse(matches("گوشی تونل", card))
    }

    /** Every indexed setting is on a card that exists, in the category it claims; and every card can be found by one. */
    @Test fun indexMatchesTheCards() {
        val cards = settingCards {}
        val bad = SETTINGS_INDEX.filter { e -> cards.none { it.id == e.card && it.cat == e.cat } }.map { it.en }
        assertEquals(emptyList(), bad)
        assertEquals(emptyList(), cards.map { it.id }.filter { id -> SETTINGS_INDEX.none { it.card == id } })
        assertEquals(cards.size, cards.map { it.id }.toSet().size, "ids are unique")
        assertEquals(emptyList(), (SETTINGS_CATS.map { it.id } + MAIN).filter { c -> cards.none { it.cat == c } })
    }

    /** The palette (Ctrl+K) lists every setting too, also the rows of the main settings page, which have no page of their own. */
    @Test fun paletteListsEverySetting() {
        assertEquals(SETTINGS_INDEX.filter { it.shown() }.map { it.title }, settingItems().map { it.label })
        val keys = (paletteItems {} + settingItems()).map { it.label + it.where }
        assertEquals(keys.toSet().size, keys.size, "the list's keys are unique")
    }

    /** What people type for the things they ask about finds them, in both languages. */
    @Test fun findsWhatPeopleType() {
        fun found(q: String) = SETTINGS_INDEX.filter { matches(q, it.keys) }.map { it.card }
        mapOf("وایرگارد" to "smart", "wireguard" to "smart", "دی ان اس" to "privacy", "dns" to "privacy", "روتینگ" to "split", "kill" to "system", "قطع امن" to "system",
            "ipv6" to "privacy", "mtu" to "smart", "رمز" to "privacy", "پینگ" to "smart", "تبلیغات" to "privacy", "آفلاین" to "offline",
            "فرگمنت" to "anti", "هات‌اسپات" to "route", "10811" to "route", "آپدیت" to "about", "wipe" to "more").forEach { (q, card) ->
            assertTrue(card in found(q), "$q → ${found(q)}")
        }
    }

    /** Picking a setting in the search opens the page with its card on it. */
    @Test fun pickedTitleShowsItsCard() = SETTINGS_INDEX.forEach { e ->
        assertTrue(matches(e.fa, indexKeys(e.card) + e.keys) && matches(e.en, e.keys), e.en)
    }
}
