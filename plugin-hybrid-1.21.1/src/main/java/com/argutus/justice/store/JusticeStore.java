package com.argutus.justice.store;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/** YAML persistence for JusticeData (justice.yml) — house pattern, mirrors CrownStore. */
public final class JusticeStore {
    private final File file;

    public JusticeStore(File dataFolder) { this.file = new File(dataFolder, "justice.yml"); }

    /** The live justice.yml file (the §J17 pre-shard backup copies it). */
    public File file() { return file; }

    public JusticeData load() {
        if (!file.exists()) return new JusticeData();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        Map<String, Object> m = new LinkedHashMap<>();
        for (String key : new String[]{"lawCodes", "offenses", "cases", "custody",
                "facilities", "petitions", "oaths", "contracts"}) m.put(key, y.getMapList(key));
        var sec = y.getConfigurationSection("oathBreaks");
        Map<String, Object> oathBreaks = new LinkedHashMap<>();
        if (sec != null) for (String k : sec.getKeys(false)) oathBreaks.put(k, sec.get(k));
        m.put("oathBreaks", oathBreaks);
        for (String key : new String[]{"ledger", "deathsLedger", "importedKeys"})
            m.put(key, y.getStringList(key));
        m.put("lastDailyDate", y.getString("lastDailyDate", ""));
        m.put("catchUpDone", y.getBoolean("catchUpDone", false));
        m.put("lawShardsMigrated", y.getBoolean("lawShardsMigrated", false));
        m.put("offenseSeq", y.getInt("offenseSeq", 0));
        m.put("caseSeq", y.getInt("caseSeq", 0));
        m.put("custodySeq", y.getInt("custodySeq", 0));
        m.put("facilitySeq", y.getInt("facilitySeq", 0));
        m.put("petitionSeq", y.getInt("petitionSeq", 0));
        m.put("contractSeq", y.getInt("contractSeq", 0));
        return JusticeData.fromMap(m);
    }

    public void save(JusticeData d) throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        Map<String, Object> m = d.toMap();
        // §J17: once the migration marker is set, law codes live ONLY in
        // the shared shards — the local section is written EMPTY (the
        // marker key rides along via toMap) so a stale local copy can
        // never resurrect a diverged code. Pre-migration saves (and the
        // degraded no-shard fallback) write the section as before.
        if (d.lawShardsMigrated) m.put("lawCodes", new java.util.ArrayList<>());
        for (Map.Entry<String, Object> e : m.entrySet()) y.set(e.getKey(), e.getValue());
        file.getParentFile().mkdirs();
        // Audit sweep 1.1.1 (MED-8): temp file + atomic rename — a crash
        // or power loss mid-save can no longer tear the live justice.yml
        // (previously y.save(file) wrote directly onto the only copy).
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        y.save(tmp);
        try {
            Files.move(tmp.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
