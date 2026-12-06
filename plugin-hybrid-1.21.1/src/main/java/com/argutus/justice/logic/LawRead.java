package com.argutus.justice.logic;

import com.argutus.justice.model.LawCodeRec;

import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * §J16: the READ-ONLY law-read seam — pure verdicts over a faction's
 * enacted law code ({@link LawCodeRec}), published so sibling plugins
 * (first consumer: ArgutusSorcery, for its §6.2 Justice articles) can
 * ask what a faction's law actually forbids without touching
 * Justice's stores. This class never mutates the code it reads.
 *
 * An article counts as ENACTED for a read when ALL of these hold:
 *   - the faction HAS a code and it is not lawPending (§J1: nothing
 *     is prosecuted under a default code the faction's leader has
 *     not yet reviewed/customized);
 *   - the article is present in the code and enabled;
 *   - the article is IN FORCE at the queried moment:
 *     {@link JusticeMath#lawAppliesToOffense} — the act's time is at
 *     or after the article's enactedAtMillis, which is where §J2's
 *     enactment delay lands, so a freshly enacted article does not
 *     read as law until its delay has passed, and never for an act
 *     that predates it (no retroactivity).
 *
 * The two Sorcery articles (Sorcery DESIGN-BRIEF §6.2):
 *   - FORBIDDEN_WORKING ("forbidden-working"): the blanket article —
 *     the faction has expressly banned sorcery workings in its
 *     territory. A family-specific ban is an article whose id is
 *     "forbidden-working:" + the spell family (Sorcery's SpellBook
 *     family names, e.g. "combat", "riftwork"), normalized
 *     lower-case like every offense id in LawMath.
 *   - HARBORING_CORRUPTED_CHURCH ("harboring-corrupted-church"):
 *     the faction has banned corrupted churches in its territory —
 *     the boolean Sorcery's OffenseLogic.isHarboring verdict takes.
 *
 * These ids are read straight from the code's article map. §J16
 * itself was a read API only and deliberately did NOT add them to
 * the enactment surface; §J18 (1.1.14) closed that gap — the two
 * base ids now sit in {@link LawMath#OFFENSES} and the family form
 * is enactable via {@link LawMath#enactable}, so a faction enacts
 * them through the ordinary §J2 flow (JusticeManager.setArticle).
 * This seam's verdict law is unchanged by §J18.
 */
public final class LawRead {

    private LawRead() {}

    /** Sorcery §6.2 blanket article: sorcery workings are banned in this faction's territory. */
    public static final String FORBIDDEN_WORKING = "forbidden-working";

    /** Sorcery §6.2 article: corrupted churches are banned in this faction's territory. */
    public static final String HARBORING_CORRUPTED_CHURCH = "harboring-corrupted-church";

    /** Prefix of a family-specific Forbidden Working article: prefix + spell family. */
    public static final String FORBIDDEN_FAMILY_PREFIX = FORBIDDEN_WORKING + ":";

    private static String norm(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }

    /** True when the named article is enacted and in force in this code at atMillis (see class law). */
    public static boolean articleEnacted(LawCodeRec code, String offenseId, long atMillis) {
        if (code == null || code.lawPending) return false;
        String id = norm(offenseId);
        if (id.isEmpty()) return false;
        LawCodeRec.Article a = code.articles.get(id);
        return a != null && a.enabled && JusticeMath.lawAppliesToOffense(a.enactedAtMillis, atMillis);
    }

    /** The blanket Forbidden Working article: any sorcery working is banned in this faction's territory. */
    public static boolean forbiddenWorkingEnacted(LawCodeRec code, long atMillis) {
        return articleEnacted(code, FORBIDDEN_WORKING, atMillis);
    }

    /** The Harboring article's ban half: this faction has banned corrupted churches in its territory. */
    public static boolean corruptedChurchesBanned(LawCodeRec code, long atMillis) {
        return articleEnacted(code, HARBORING_CORRUPTED_CHURCH, atMillis);
    }

    /**
     * The spell families this code expressly bans, from its enacted
     * "forbidden-working:<family>" articles — sorted, normalized
     * lower-case family names. The BLANKET article is not a family
     * and is never listed here; read it via {@link #forbiddenWorkingEnacted}.
     */
    public static Set<String> bannedSpellFamilies(LawCodeRec code, long atMillis) {
        Set<String> out = new TreeSet<>();
        if (code == null || code.lawPending) return out;
        for (String key : code.articles.keySet()) {
            String id = norm(key);
            if (!id.startsWith(FORBIDDEN_FAMILY_PREFIX)) continue;
            String family = id.substring(FORBIDDEN_FAMILY_PREFIX.length());
            if (!family.isEmpty() && articleEnacted(code, id, atMillis)) out.add(family);
        }
        return out;
    }

    /**
     * Forbidden Working, the Sorcery §6.2 verdict: this working's spell
     * family is banned in this faction's territory — either the blanket
     * article is enacted, or a family-specific article for spellFamily
     * is. A null/blank spellFamily queries the blanket article only.
     */
    public static boolean forbidsWorking(LawCodeRec code, String spellFamily, long atMillis) {
        if (forbiddenWorkingEnacted(code, atMillis)) return true;
        String family = norm(spellFamily);
        if (family.isEmpty()) return false;
        return articleEnacted(code, FORBIDDEN_FAMILY_PREFIX + family, atMillis);
    }
}
