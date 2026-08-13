package dev.glyphifier.app.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic — no Robolectric needed. */
class RuleMatcherTest {

    private fun rule(id: String, trigger: Trigger, enabled: Boolean = true) =
        Rule(id = id, name = id, trigger = trigger, gifId = "gif-$id", enabled = enabled)

    private fun event(
        pkg: String = "com.whatsapp",
        title: String? = null,
        text: String? = null,
        category: String? = null,
    ) = NotificationEvent(key = "k|$pkg", packageName = pkg, title = title, text = text, category = category)

    @Test
    fun `no rules means no match`() {
        assertNull(RuleMatcher.match(event(), emptyList()))
    }

    @Test
    fun `app rule matches only its own package`() {
        val rules = listOf(rule("wa", Trigger.Keyword(packageNames = listOf("com.whatsapp"))))
        assertEquals("wa", RuleMatcher.match(event(pkg = "com.whatsapp"), rules)?.id)
        assertNull(RuleMatcher.match(event(pkg = "com.slack"), rules))
    }

    @Test
    fun `call rule matches the call category from any app`() {
        val rules = listOf(rule("call", Trigger.IncomingCall()))
        val dialer = event(pkg = "com.google.android.dialer", category = NotificationEvent.CATEGORY_CALL)
        val whatsapp = event(pkg = "com.whatsapp", category = NotificationEvent.CATEGORY_CALL)

        assertEquals("call", RuleMatcher.match(dialer, rules)?.id)
        assertEquals("call", RuleMatcher.match(whatsapp, rules)?.id)
        assertNull(RuleMatcher.match(event(category = "msg"), rules))
    }

    @Test
    fun `a call beats a catch-all even when the catch-all was created first`() {
        // The ordering guarantee that means the user never has to reorder rules by hand.
        val rules = listOf(rule("any", Trigger.Any), rule("call", Trigger.IncomingCall()))
        val call = event(category = NotificationEvent.CATEGORY_CALL)
        assertEquals("call", RuleMatcher.match(call, rules)?.id)
    }

    @Test
    fun `specificity order is call then app-keyword then keyword then app then any`() {
        val rules = listOf(
            rule("any", Trigger.Any),
            rule("app", Trigger.Keyword(packageNames = listOf("com.whatsapp"))),
            rule("keyword", Trigger.Keyword(texts = listOf("urgent"))),
            rule("appKeyword", Trigger.Keyword(texts = listOf("urgent"), packageNames = listOf("com.whatsapp"))),
        )
        val e = event(pkg = "com.whatsapp", title = "URGENT: build broken")

        assertEquals("appKeyword", RuleMatcher.match(e, rules)?.id)
        assertEquals("keyword", RuleMatcher.match(e, rules - rules[3])?.id)
        assertEquals("app", RuleMatcher.match(e, listOf(rules[0], rules[1]))?.id)
        assertEquals("any", RuleMatcher.match(e, listOf(rules[0]))?.id)
    }

    @Test
    fun `keyword matching is case-insensitive and spans title and text`() {
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("Deploy Failed"))))
        assertEquals("k", RuleMatcher.match(event(title = "CI: deploy failed"), rules)?.id)
        assertEquals("k", RuleMatcher.match(event(text = "the DEPLOY FAILED again"), rules)?.id)
        assertNull(RuleMatcher.match(event(title = "deploy succeeded"), rules))
    }

    @Test
    fun `keyword narrowed to an app ignores other apps`() {
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("urgent"), packageNames = listOf("com.whatsapp"))))
        assertEquals("k", RuleMatcher.match(event(pkg = "com.whatsapp", title = "urgent"), rules)?.id)
        assertNull(RuleMatcher.match(event(pkg = "com.slack", title = "urgent"), rules))
    }

    @Test
    fun `a blank keyword never matches`() {
        // Otherwise a half-finished rule would silently become a catch-all.
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("   "))))
        assertNull(RuleMatcher.match(event(title = "anything"), rules))
    }

    @Test
    fun `disabled rules are skipped and let the next one win`() {
        val rules = listOf(
            rule("call", Trigger.IncomingCall(), enabled = false),
            rule("any", Trigger.Any),
        )
        val call = event(category = NotificationEvent.CATEGORY_CALL)
        assertEquals("any", RuleMatcher.match(call, rules)?.id)
    }

    @Test
    fun `ties within one tier are broken by list order`() {
        val rules = listOf(
            rule("first", Trigger.Keyword(packageNames = listOf("com.whatsapp"))),
            rule("second", Trigger.Keyword(packageNames = listOf("com.whatsapp"))),
        )
        assertEquals("first", RuleMatcher.match(event(), rules)?.id)
    }

    @Test
    fun `a ringing call and a connected call both still match the call trigger`() {
        // isRinging distinguishes them for *stopping*; matching itself is unchanged.
        val rules = listOf(rule("call", Trigger.IncomingCall()))
        val ringing = event(category = NotificationEvent.CATEGORY_CALL).copy(isRinging = true)
        val connected = event(category = NotificationEvent.CATEGORY_CALL).copy(isRinging = false)

        assertEquals("call", RuleMatcher.match(ringing, rules)?.id)
        assertEquals("call", RuleMatcher.match(connected, rules)?.id)
    }

    @Test
    fun `a caller-specific call rule beats the generic one`() {
        val rules = listOf(
            rule("anyCall", Trigger.IncomingCall()),
            rule("alice", Trigger.IncomingCall(names = listOf("Alice"))),
        )
        val fromAlice = event(title = "Alice", category = NotificationEvent.CATEGORY_CALL)
        val fromBob = event(title = "Bob", category = NotificationEvent.CATEGORY_CALL)

        assertEquals("alice", RuleMatcher.match(fromAlice, rules)?.id)
        assertEquals("anyCall", RuleMatcher.match(fromBob, rules)?.id)
    }

    @Test
    fun `caller matches case-insensitively and on part of the name`() {
        val rules = listOf(rule("mum", Trigger.IncomingCall(names = listOf("mum"))))
        val call = event(title = "Mum (mobile)", category = NotificationEvent.CATEGORY_CALL)
        assertEquals("mum", RuleMatcher.match(call, rules)?.id)
    }

    @Test
    fun `caller is found whether the dialer puts the name in the title or the body`() {
        // Some dialers use title="Alice"; others title="Incoming call", text="Alice".
        val rules = listOf(rule("alice", Trigger.IncomingCall(names = listOf("Alice"))))
        val inTitle = event(title = "Alice", text = "Incoming call", category = NotificationEvent.CATEGORY_CALL)
        val inBody = event(title = "Incoming call", text = "Alice", category = NotificationEvent.CATEGORY_CALL)

        assertEquals("alice", RuleMatcher.match(inTitle, rules)?.id)
        assertEquals("alice", RuleMatcher.match(inBody, rules)?.id)
    }

    @Test
    fun `a caller rule ignores non-call notifications from the same name`() {
        val rules = listOf(rule("alice", Trigger.IncomingCall(names = listOf("Alice"))))
        val message = event(title = "Alice", text = "hi", category = "msg")
        assertNull(RuleMatcher.match(message, rules))
    }

    @Test
    fun `a blank caller behaves as any caller and does not outrank a named rule`() {
        val rules = listOf(
            rule("blank", Trigger.IncomingCall(names = listOf("   "))),
            rule("alice", Trigger.IncomingCall(names = listOf("Alice"))),
        )
        val fromAlice = event(title = "Alice", category = NotificationEvent.CATEGORY_CALL)
        val fromBob = event(title = "Bob", category = NotificationEvent.CATEGORY_CALL)

        assertEquals("alice", RuleMatcher.match(fromAlice, rules)?.id)
        assertEquals("blank", RuleMatcher.match(fromBob, rules)?.id)
    }

    @Test
    fun `several callers match any one of them, not all of them`() {
        // The opposite quantifier to keywords, and the reason this is a list at all. A call has
        // one caller, so "all" semantics would make a two-name rule impossible to fire.
        val rules = listOf(rule("family", Trigger.IncomingCall(names = listOf("Mum", "Dad"))))

        assertEquals(
            "family",
            RuleMatcher.match(event(title = "Mum", category = NotificationEvent.CATEGORY_CALL), rules)?.id,
        )
        assertEquals(
            "family",
            RuleMatcher.match(event(title = "Dad", category = NotificationEvent.CATEGORY_CALL), rules)?.id,
        )
        assertNull(
            RuleMatcher.match(event(title = "Bob", category = NotificationEvent.CATEGORY_CALL), rules)
        )
    }

    @Test
    fun `a named caller list still outranks the generic rule`() {
        // Specificity reads the derived list, so several names are as specific as one.
        val rules = listOf(
            rule("anyCall", Trigger.IncomingCall()),
            rule("family", Trigger.IncomingCall(names = listOf("Mum", "Dad"))),
        )
        val fromDad = event(title = "Dad", category = NotificationEvent.CATEGORY_CALL)
        assertEquals("family", RuleMatcher.match(fromDad, rules)?.id)
    }

    @Test
    fun `a legacy single caller still matches without migration`() {
        // RuleStore folds `caller` into `names` on load, but the matcher must not depend on that
        // having happened — the same guarantee Keyword.keywords gives, for the same reason.
        val rules = listOf(rule("alice", Trigger.IncomingCall(caller = "Alice")))
        val call = event(title = "Alice", category = NotificationEvent.CATEGORY_CALL)
        assertEquals("alice", RuleMatcher.match(call, rules)?.id)
        // ...and it is specific, not generic.
        assertNull(
            RuleMatcher.match(event(title = "Bob", category = NotificationEvent.CATEGORY_CALL), rules)
        )
    }

    @Test
    fun `legacy and new callers combine rather than one shadowing the other`() {
        val trigger = Trigger.IncomingCall(names = listOf("Mum"), caller = "Dad")
        assertEquals(listOf("Mum", "Dad"), trigger.callers)
        val rules = listOf(rule("both", trigger))
        assertEquals(
            "both",
            RuleMatcher.match(event(title = "Dad", category = NotificationEvent.CATEGORY_CALL), rules)?.id,
        )
    }

    @Test
    fun `callers can be regular expressions, and still only one need match`() {
        // Same treatment keywords get, with the call branch's own quantifier: any, not all.
        val rules = listOf(
            rule("fam", Trigger.IncomingCall(names = listOf("^Mum\\b", "Dad|Papa"), isRegex = true))
        )
        assertEquals("fam", RuleMatcher.match(
            event(title = "Mum mobile", category = NotificationEvent.CATEGORY_CALL), rules)?.id)
        assertEquals("fam", RuleMatcher.match(
            event(title = "Papa", category = NotificationEvent.CATEGORY_CALL), rules)?.id)
        // Anchored, so a name merely containing "Mum" does not match.
        assertNull(RuleMatcher.match(
            event(title = "Grandmum", category = NotificationEvent.CATEGORY_CALL), rules))
    }

    @Test
    fun `an unparseable caller pattern never matches rather than throwing`() {
        // The listener runs in the background, where an exception would be invisible.
        val rules = listOf(rule("bad", Trigger.IncomingCall(names = listOf("("), isRegex = true)))
        assertNull(RuleMatcher.match(
            event(title = "Alice", category = NotificationEvent.CATEGORY_CALL), rules))
    }

    @Test
    fun `a caller number matches for unknown callers`() {
        val rules = listOf(rule("num", Trigger.IncomingCall(names = listOf("555 0123"))))
        val call = event(title = "+1 555 0123", category = NotificationEvent.CATEGORY_CALL)
        assertEquals("num", RuleMatcher.match(call, rules)?.id)
    }

    @Test
    fun `a regex keyword matches anywhere in the notification`() {
        val rules = listOf(rule("re", Trigger.Keyword(texts = listOf("(?:build|deploy)\\s+failed"), isRegex = true)))

        assertEquals("re", RuleMatcher.match(event(title = "CI: deploy failed on main"), rules)?.id)
        assertEquals("re", RuleMatcher.match(event(text = "the build   failed"), rules)?.id)
        assertNull(RuleMatcher.match(event(title = "deploy succeeded"), rules))
    }

    @Test
    fun `a regex keyword is case-insensitive`() {
        val rules = listOf(rule("re", Trigger.Keyword(texts = listOf("^urgent"), isRegex = true)))
        assertEquals("re", RuleMatcher.match(event(title = "URGENT: server down"), rules)?.id)
    }

    @Test
    fun `a regex can use character classes that plain lowercasing would break`() {
        // rawText, not searchableText: matching a lowercased haystack would make this never fire.
        val rules = listOf(rule("shout", Trigger.Keyword(texts = listOf("\\b[A-Z]{4,}\\b"), isRegex = true)))
        assertEquals("shout", RuleMatcher.match(event(title = "ALERT from prod"), rules)?.id)
    }

    @Test
    fun `an invalid regex never matches instead of throwing`() {
        // The listener runs in the background, where an exception would be invisible.
        val rules = listOf(rule("bad", Trigger.Keyword(texts = listOf("(unclosed"), isRegex = true)))
        assertNull(RuleMatcher.match(event(title = "(unclosed"), rules))
    }

    @Test
    fun `the same text behaves differently as regex and as plain text`() {
        val literal = listOf(rule("lit", Trigger.Keyword(texts = listOf("a.c"), isRegex = false)))
        val regex = listOf(rule("re", Trigger.Keyword(texts = listOf("a.c"), isRegex = true)))
        val abc = event(title = "abc")

        assertNull("a dot is literal in plain mode", RuleMatcher.match(abc, literal))
        assertEquals("re", RuleMatcher.match(abc, regex)?.id)
    }

    @Test
    fun `a regex keyword can still be narrowed to one app`() {
        val rules = listOf(rule("re", Trigger.Keyword(texts = listOf("failed"), packageNames = listOf("com.slack"), isRegex = true)))
        assertEquals("re", RuleMatcher.match(event(pkg = "com.slack", title = "failed"), rules)?.id)
        assertNull(RuleMatcher.match(event(pkg = "com.whatsapp", title = "failed"), rules))
    }

    @Test
    fun `regex validity is reported for the editor`() {
        assertTrue(RuleMatcher.isValidRegex("(?:a|b)+"))
        assertFalse(RuleMatcher.isValidRegex("(unclosed"))
    }

    @Test
    fun `a keyword rule with apps but no text matches everything those apps post`() {
        val rules = listOf(rule("chat", Trigger.Keyword(packageNames = listOf("com.whatsapp", "org.telegram.messenger"))))

        assertEquals("chat", RuleMatcher.match(event(pkg = "com.whatsapp", title = "anything"), rules)?.id)
        assertEquals("chat", RuleMatcher.match(event(pkg = "org.telegram.messenger"), rules)?.id)
        assertNull(RuleMatcher.match(event(pkg = "com.slack"), rules))
    }

    @Test
    fun `text narrows within the selected apps only`() {
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("urgent"), packageNames = listOf("com.whatsapp", "com.slack"))))

        assertEquals("k", RuleMatcher.match(event(pkg = "com.slack", title = "urgent!"), rules)?.id)
        assertNull("wrong app", RuleMatcher.match(event(pkg = "com.discord", title = "urgent!"), rules))
        assertNull("right app, wrong text", RuleMatcher.match(event(pkg = "com.slack", title = "calm"), rules))
    }

    @Test
    fun `text plus apps beats text alone which beats apps alone`() {
        val rules = listOf(
            rule("appsOnly", Trigger.Keyword(packageNames = listOf("com.whatsapp"))),
            rule("textOnly", Trigger.Keyword(texts = listOf("urgent"))),
            rule("both", Trigger.Keyword(texts = listOf("urgent"), packageNames = listOf("com.whatsapp"))),
        )
        val e = event(pkg = "com.whatsapp", title = "urgent")

        assertEquals("both", RuleMatcher.match(e, rules)?.id)
        assertEquals("textOnly", RuleMatcher.match(e, rules - rules[2])?.id)
        assertEquals("appsOnly", RuleMatcher.match(e, listOf(rules[0]))?.id)
    }

    @Test
    fun `a keyword rule with neither text nor apps matches nothing`() {
        // Such a rule is rejected by the editor; if one reaches the matcher it must not
        // behave as a catch-all.
        assertNull(RuleMatcher.match(event(), listOf(rule("empty", Trigger.Keyword()))))
    }

    @Test
    fun `every keyword must appear, in any order`() {
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("deploy", "failed"))))

        // Order-independence is the whole reason this is a list rather than one field: a single
        // box searches for the words adjacent and in sequence, which misses both of these.
        assertEquals("k", RuleMatcher.match(event(text = "deploy of api failed"), rules)?.id)
        assertEquals("k", RuleMatcher.match(event(text = "failed to deploy"), rules)?.id)

        // All of them, not any: one word alone is not the rule the user described.
        assertNull(RuleMatcher.match(event(text = "deploy succeeded"), rules))
        assertNull(RuleMatcher.match(event(text = "backup failed"), rules))
    }

    @Test
    fun `keywords are matched case-insensitively and trimmed`() {
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("  Deploy  ", "FAILED"))))
        assertEquals("k", RuleMatcher.match(event(text = "the deploy failed"), rules)?.id)
    }

    @Test
    fun `a blank keyword is dropped rather than matching everything`() {
        // "" is a substring of every string, so keeping it would turn a one-keyword rule into a
        // match-anything rule the moment an empty entry slipped in.
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("urgent", "   "))))
        assertEquals("k", RuleMatcher.match(event(text = "urgent thing"), rules)?.id)
        assertNull(RuleMatcher.match(event(text = "nothing here"), rules))
    }

    @Test
    fun `the legacy single keyword still matches without migration`() {
        // RuleStore folds `text` into `texts` on load, but the matcher must not depend on that
        // having happened — a rule built in code, or read by an older path, still has to work.
        val rules = listOf(rule("k", Trigger.Keyword(text = "urgent")))
        assertEquals("k", RuleMatcher.match(event(text = "urgent thing"), rules)?.id)
    }

    @Test
    fun `legacy and new keywords combine rather than one shadowing the other`() {
        val rules = listOf(rule("k", Trigger.Keyword(texts = listOf("deploy"), text = "failed")))
        assertEquals("k", RuleMatcher.match(event(text = "deploy failed"), rules)?.id)
        assertNull(RuleMatcher.match(event(text = "deploy started"), rules))
    }

    @Test
    fun `matchesNothing agrees with the matcher about an unfireable rule`() {
        // The editor refuses to save a rule this reports true for, so the two definitions have to
        // stay in step. They did not: the editor tested the legacy `text` field, which it never
        // sets, so a keywords-only rule was rejected as empty and could not be saved at all.
        val empty = Trigger.Keyword()
        assertTrue(empty.matchesNothing)
        assertNull(RuleMatcher.match(event(text = "anything"), listOf(rule("e", empty))))

        // Keywords and no apps is a perfectly good rule, and is the one that was refused.
        val keywordsOnly = Trigger.Keyword(texts = listOf("deploy"))
        assertFalse(keywordsOnly.matchesNothing)
        assertEquals("k", RuleMatcher.match(event(text = "deploy done"), listOf(rule("k", keywordsOnly)))?.id)

        // Apps and no keywords is the other valid half.
        assertFalse(Trigger.Keyword(packageNames = listOf("com.slack")).matchesNothing)
        // A blank keyword is not a keyword — "" is a substring of everything.
        assertTrue(Trigger.Keyword(texts = listOf("  ")).matchesNothing)
    }

    @Test
    fun `every pattern must match when the rule is a regular expression`() {
        val rules = listOf(
            rule("re", Trigger.Keyword(texts = listOf("depl\\w+", "fail(?:ed|ure)"), isRegex = true))
        )
        assertEquals("re", RuleMatcher.match(event(text = "deploying: failure"), rules)?.id)
        assertNull(RuleMatcher.match(event(text = "deploying fine"), rules))
    }

    @Test
    fun `one unparseable pattern kills the whole rule rather than being skipped`() {
        // Skipping it would silently widen the rule to whatever the remaining patterns match.
        val rules = listOf(rule("re", Trigger.Keyword(texts = listOf("urgent", "["), isRegex = true)))
        assertNull(RuleMatcher.match(event(text = "urgent"), rules))
    }
}
