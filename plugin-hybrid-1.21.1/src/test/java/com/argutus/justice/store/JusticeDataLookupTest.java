package com.argutus.justice.store;

import com.argutus.justice.model.CustodyRec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 1.1.9 code-quality pins: custodyByFacility (the one-pass grouping
 * the daily passes and prison panels now read) must return, for
 * every facility id, exactly what the per-facility scan
 * custodyInFacility returned before — same records, same order.
 */
class JusticeDataLookupTest {

    private static CustodyRec held(String id, String facilityId, String status) {
        CustodyRec c = new CustodyRec(id, "k:" + id, id, false, UUID.randomUUID(), "CRIME", 1, 0);
        c.facilityId = facilityId;
        c.status = status;
        return c;
    }

    @Test
    void groupingMatchesPerFacilityScanExactly() {
        JusticeData d = new JusticeData();
        d.custody.add(held("CU-1", "F-1", "HELD"));
        d.custody.add(held("CU-2", "F-2", "HELD"));
        d.custody.add(held("CU-3", "F-1", "ESCAPED"));
        d.custody.add(held("CU-4", "F-1", "HELD"));
        d.custody.add(held("CU-5", null, "HELD"));

        Map<String, List<CustodyRec>> grouped = d.custodyByFacility();
        for (String fid : new String[]{"F-1", "F-2", "F-absent"}) {
            assertEquals(d.custodyInFacility(fid), grouped.getOrDefault(fid, List.of()),
                    "grouping must equal the per-facility scan for " + fid);
        }
        // The null-facility record groups under the null key, where no
        // facility lookup reads — custodyInFacility(null) stays empty.
        assertEquals(List.of(d.custody.get(4)), grouped.get(null));
        assertTrue(d.custodyInFacility(null).isEmpty());
    }

    @Test
    void groupingOfEmptyDataIsEmpty() {
        assertTrue(new JusticeData().custodyByFacility().isEmpty());
    }
}
