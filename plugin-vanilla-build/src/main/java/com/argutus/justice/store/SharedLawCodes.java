package com.argutus.justice.store;

import com.argutus.justice.model.LawCodeRec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * §J17: the shared LAW-CODE store — one shard per faction holding its
 * FULL law code (`<factionUuid>.yml`, locks under `locks/<uuid>.lock/`)
 * in the shared law directory (`laws.shared-dir`, Faith-registry style:
 * a relative path resolves against the server data root, so the shipped
 * default "shared/justice-laws" is /data/shared/justice-laws in the
 * containers). Same spine as the §J15 warrant store (ShardFiles +
 * ShardCodec): fresh loads, directory-scan enumeration, lock +
 * revision-checked MERGE-ON-WRITE mutation with retry-once, quarantine
 * on parse failure. Merge-on-write is the point: the mutator is applied
 * to the FRESH disk record, so two live servers amending different
 * articles of the same code never lose each other's update — only a
 * same-field race resolves last-writer-wins, under the lock.
 *
 * Shard files are FLAT typed key=value lines (ShardCodec): the nested
 * articles map flattens to an `articleIds` list plus one
 * `article.<id>.*` triple per article, so a shard round-trips through
 * the same codec the warrant shards use, with no Bukkit YAML on the
 * read path.
 */
public final class SharedLawCodes {
    private final Path root;
    private final String serverId;
    private final long staleMillis;
    private boolean up;
    private int quarantined;

    public SharedLawCodes(Path root, String serverId, int lockStaleSeconds) {
        this.root = root;
        this.serverId = serverId == null ? "" : serverId;
        this.staleMillis = Math.max(1, lockStaleSeconds) * 1000L;
    }

    public boolean init() {
        if (root == null) { up = false; return false; }
        try {
            Files.createDirectories(root);
            Files.createDirectories(locksDir());
            up = Files.isDirectory(root) && Files.isWritable(root);
        } catch (IOException e) { up = false; }
        return up;
    }

    public boolean up() { return up; }
    public String serverId() { return serverId; }
    public int quarantined() { return quarantined; }
    public Path root() { return root; }
    public Path locksDir() { return root.resolve("locks"); }

    private Path file(UUID faction) { return root.resolve(faction + ".yml"); }

    // ------------------------------------------------------------ codec

    /** Flatten a code to the shard's typed key=value map. */
    public static Map<String, Object> flatten(LawCodeRec c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("faction", String.valueOf(c.faction));
        m.put("revision", c.revision);
        m.put("writer", c.writer);
        m.put("updatedAtMillis", c.updatedAtMillis);
        m.put("lawPending", c.lawPending);
        m.put("privatePrisonBan", c.privatePrisonBan);
        m.put("combatArticleState", c.combatArticleState);
        m.put("combatEnactedAtMillis", c.combatEnactedAtMillis);
        m.put("constitutionForbidsCombat", c.constitutionForbidsCombat);
        m.put("combatPrevArticleState", c.combatPrevArticleState);
        m.put("combatPrevSet", c.combatPrevSet);
        List<String> ids = new ArrayList<>(c.articles.keySet());
        m.put("articleIds", ids);
        for (String id : ids) {
            LawCodeRec.Article a = c.articles.get(id);
            m.put("article." + id + ".enabled", a.enabled);
            m.put("article." + id + ".severity", a.severity);
            m.put("article." + id + ".enactedAtMillis", a.enactedAtMillis);
        }
        return m;
    }

    /** Rebuild a code from a decoded shard map (inverse of {@link #flatten}). */
    @SuppressWarnings("unchecked")
    public static LawCodeRec unflatten(Map<String, Object> flat) {
        if (flat == null || flat.get("faction") == null) return null;
        Map<String, Object> m = new LinkedHashMap<>(flat);
        Map<String, Object> arts = new LinkedHashMap<>();
        if (flat.get("articleIds") instanceof List<?> ids) {
            for (Object o : ids) {
                String id = String.valueOf(o);
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("enabled", flat.get("article." + id + ".enabled"));
                a.put("severity", flat.get("article." + id + ".severity"));
                a.put("enactedAtMillis", flat.get("article." + id + ".enactedAtMillis"));
                arts.put(id, a);
            }
        }
        m.put("articles", arts);
        return LawCodeRec.fromMap(m);
    }

    // ------------------------------------------------------------ io

    /**
     * Raw write of a code exactly as it stands (its revision/writer are
     * the caller's responsibility — create + migration paths). The
     * previous shard, if any, is kept as `<file>.bak` before the atomic
     * temp+rename lands, so a torn write never leaves nothing behind.
     */
    public boolean saveCode(LawCodeRec c) {
        if (!up || c == null || c.faction == null) return false;
        Path f = file(c.faction);
        try {
            if (Files.isRegularFile(f))
                Files.copy(f, f.resolveSibling(f.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            ShardFiles.writeAtomic(f, ShardCodec.encode(flatten(c)));
            return true;
        } catch (IOException e) { return false; }
    }

    public LawCodeRec loadCode(UUID faction) {
        if (!up || faction == null) return null;
        Path f = file(faction);
        Optional<String> text = ShardFiles.read(f);
        if (text.isEmpty()) return null;
        try {
            LawCodeRec c = unflatten(ShardCodec.decode(text.get()));
            if (c == null) throw new IllegalArgumentException("no record");
            return c;
        } catch (RuntimeException e) {
            if (ShardFiles.quarantine(f)) quarantined++;
            return null;
        }
    }

    public List<LawCodeRec> scanCodes() {
        List<LawCodeRec> out = new ArrayList<>();
        if (!up) return out;
        for (Path f : ShardFiles.scan(root, ".yml")) {
            String name = f.getFileName().toString();
            try {
                LawCodeRec c = loadCode(UUID.fromString(name.substring(0, name.length() - 4)));
                if (c != null) out.add(c);
            } catch (IllegalArgumentException ignored) { /* foreign file in the dir: not a faction shard */ }
        }
        return out;
    }

    public record MutateResult(boolean ok, String refusal, LawCodeRec rec, boolean lockStolen) {}

    /**
     * The revision-checked transactional write — the ONLY home of law
     * amendments once shards are up. Identical discipline to the §J15
     * warrant claim: take the per-faction lock, re-read fresh, check
     * the judged revision on the first attempt, apply the mutator to
     * the FRESH record (merge-on-write), stamp revision+1 / writer /
     * updatedAtMillis, atomic-write, release. A refusal string from
     * the mutator aborts with no write.
     */
    public MutateResult mutateCode(UUID faction, long judgedRevision, Function<LawCodeRec, String> mutator) {
        if (!up) return new MutateResult(false, "The shared law post is unreachable (§J17).", null, false);
        boolean stolen = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            LawCodeRec fresh = loadCode(faction);
            if (fresh == null) return new MutateResult(false, "No such shared law code.", null, stolen);
            ShardFiles.LockHandle lock = ShardFiles.tryLock(locksDir(), faction.toString(), serverId,
                    fresh.revision, System.currentTimeMillis(), staleMillis);
            if (lock == null) continue;
            try {
                LawCodeRec disk = loadCode(faction);
                if (disk == null) return new MutateResult(false, "No such shared law code.", null, stolen);
                if (attempt == 0 && judgedRevision != disk.revision) continue;
                if (!lock.stolenFrom().isEmpty()) stolen = true;
                String refusal = mutator.apply(disk);
                if (refusal != null && !refusal.isEmpty())
                    return new MutateResult(false, refusal, disk, stolen);
                disk.revision = disk.revision + 1;
                disk.writer = serverId;
                disk.updatedAtMillis = System.currentTimeMillis();
                if (!saveCode(disk))
                    return new MutateResult(false, "The shared law post refused the write (§J17).", disk, stolen);
                return new MutateResult(true, "", disk, stolen);
            } finally {
                ShardFiles.release(lock);
            }
        }
        return new MutateResult(false, "That law code is being amended on the other server — try again in a moment.", null, stolen);
    }

    /**
     * Create a faction's shard under its lock when none exists; when one
     * already does (the other server seeded it first), return THAT code
     * untouched — creation never overwrites a live shard. The created
     * code is stamped revision 1 / writer / updatedAtMillis.
     */
    public LawCodeRec createCode(LawCodeRec seed) {
        if (!up || seed == null || seed.faction == null) return null;
        LawCodeRec existing = loadCode(seed.faction);
        if (existing != null) return existing;
        ShardFiles.LockHandle lock = ShardFiles.tryLock(locksDir(), seed.faction.toString(), serverId,
                0, System.currentTimeMillis(), staleMillis);
        if (lock == null) return loadCode(seed.faction);
        try {
            LawCodeRec disk = loadCode(seed.faction);
            if (disk != null) return disk;
            LawCodeRec c = seed.copy();
            c.revision = 1;
            c.writer = serverId;
            c.updatedAtMillis = System.currentTimeMillis();
            return saveCode(c) ? c : null;
        } finally {
            ShardFiles.release(lock);
        }
    }
}
