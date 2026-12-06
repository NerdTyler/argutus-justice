package com.argutus.justice.store;

import com.argutus.justice.model.LawCodeRec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * §J17: the ONE-TIME law-code migration, pure over records — local
 * justice.yml codes in, the shard writes to make + the report lines
 * out. The manager owns the side effects around it (the pre-shard
 * backup of justice.yml, the report file, the persisted marker, the
 * local section's removal); this class owns ONLY the decisions, so
 * every rule is unit-pinned:
 *
 *   - no shard for the faction      -> write the local code (rev 1)
 *   - shard identical in content    -> no-op (revision/writer/stamp
 *                                      are NOT content)
 *   - shard DIFFERS                 -> the record with the later
 *                                      last-amended stamp wins
 *                                      (LawCodeRec.lastAmendedMillis);
 *                                      a tie — or a local record with
 *                                      no stamp at all — keeps the
 *                                      EXISTING SHARD. A local win is
 *                                      written at shard.revision + 1.
 *   - marker already set            -> the whole migration is a no-op
 *                                      (second boot does nothing).
 *
 * The live sets at build time are DISJOINT (hybrid: 62a99fa1…,
 * a0b08600…; vanilla: d9787768…), so the expected live outcome is a
 * clean three-faction union with zero conflicts; the conflict rule
 * exists so a surprise overlap resolves by rule, never by boot order.
 */
public final class LawShardMigration {
    private LawShardMigration() {}

    public record Outcome(boolean skipped, List<LawCodeRec> writes, List<String> report) {}

    /** Content equality for the identical rule: every law-bearing field,
     *  articles included; revision / writer / updatedAtMillis excluded. */
    public static boolean sameContent(LawCodeRec a, LawCodeRec b) {
        return canonical(a).equals(canonical(b));
    }

    private static String canonical(LawCodeRec c) {
        StringBuilder sb = new StringBuilder();
        sb.append(c.faction).append('|').append(c.lawPending).append('|').append(c.privatePrisonBan)
          .append('|').append(c.combatArticleState).append('|').append(c.combatEnactedAtMillis)
          .append('|').append(c.constitutionForbidsCombat).append('|').append(c.combatPrevArticleState)
          .append('|').append(c.combatPrevSet);
        for (String id : new TreeSet<>(c.articles.keySet())) {
            LawCodeRec.Article a = c.articles.get(id);
            sb.append('|').append(id).append('=').append(a.enabled).append(':').append(a.severity).append(':').append(a.enactedAtMillis);
        }
        return sb.toString();
    }

    /** The identifying summary the conflict rule logs for BOTH versions. */
    public static String summary(LawCodeRec c) {
        return "faction=" + c.faction + " articles=" + c.articles.size()
                + " ids=" + new TreeSet<>(c.articles.keySet())
                + " lawPending=" + c.lawPending + " revision=" + c.revision
                + " lastAmended=" + c.lastAmendedMillis();
    }

    public static Outcome migrate(List<LawCodeRec> localCodes, Map<UUID, LawCodeRec> shards,
                                  boolean alreadyMigrated, String serverId) {
        List<String> report = new ArrayList<>();
        List<LawCodeRec> writes = new ArrayList<>();
        if (alreadyMigrated) {
            report.add("SKIP: migration marker already set — nothing to do (idempotent).");
            return new Outcome(true, writes, report);
        }
        String writer = serverId == null ? "" : serverId;
        for (LawCodeRec local : localCodes) {
            if (local == null || local.faction == null) continue;
            LawCodeRec shard = shards.get(local.faction);
            if (shard == null) {
                LawCodeRec w = local.copy();
                w.revision = 1;
                w.writer = writer;
                writes.add(w);
                report.add("WRITE (no shard): " + summary(local) + " -> shard rev 1.");
            } else if (sameContent(local, shard)) {
                report.add("NO-OP (identical shard): " + summary(shard));
            } else if (local.lastAmendedMillis() > shard.lastAmendedMillis()) {
                LawCodeRec w = local.copy();
                w.revision = shard.revision + 1;
                w.writer = writer;
                writes.add(w);
                report.add("CONFLICT (local newer, local kept): local[" + summary(local)
                        + "] shard[" + summary(shard) + "] -> shard rev " + w.revision + ".");
            } else {
                report.add("CONFLICT (shard kept): local[" + summary(local)
                        + "] shard[" + summary(shard) + "] -> existing shard stands.");
            }
        }
        if (localCodes.isEmpty()) report.add("NOTHING TO MIGRATE: local justice.yml holds no law codes.");
        return new Outcome(false, writes, report);
    }
}
