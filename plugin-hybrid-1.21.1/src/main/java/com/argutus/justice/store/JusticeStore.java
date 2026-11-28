package com.argutus.justice.store;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** YAML persistence for JusticeData (justice.yml) — house pattern, mirrors CrownStore. */
public final class JusticeStore {
    private final File file;

    public JusticeStore(File dataFolder) { this.file = new File(dataFolder, "justice.yml"); }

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
        for (Map.Entry<String, Object> e : m.entrySet()) y.set(e.getKey(), e.getValue());
        file.getParentFile().mkdirs();
        y.save(file);
    }
}
