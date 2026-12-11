package com.argutus.justice.store;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 1.1.15 route-all-sinks: justice funds + payout queue codec. */
class RouteAllSinksTest {
    @Test void fundsAndQueueRoundTrip() {
        JusticeData d = new JusticeData();
        d.creditFund("works:abc", 12); d.creditFund("guard:F1", 40); d.creditFund("guard:F1", 25);
        d.queuePayout("FUND", "heir:npc:x", 250, "faction-uuid", "champion comp", 9);
        d.queuePayout("PLAYER", "uuid", 10, "", "held payout", 9);
        JusticeData back = JusticeData.fromMap(d.toMap());
        assertEquals(12, back.fundOf("works:abc"));
        assertEquals(65, back.fundOf("guard:F1"));
        assertEquals(2, back.pendingPayouts.size());
        assertTrue(back.pendingPayouts.get(0).startsWith("FUND|heir:npc:x|250.0|faction-uuid|"));
    }
    @Test void oldSaveLoadsEmpty() {
        JusticeData back = JusticeData.fromMap(new java.util.LinkedHashMap<>());
        assertTrue(back.justiceFunds.isEmpty());
        assertTrue(back.pendingPayouts.isEmpty());
    }
}
