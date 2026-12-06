# ArgutusJustice — architecture map

One page for agents and humans landing in this repo cold. The law
itself lives in SPEC.md (§J1–§J14); this file only says where things
are. Both build trees (`plugin-vanilla-build/`,
`plugin-hybrid-1.21.1/`) carry byte-identical sources except the
plugin.yml version line.

## Entry points

- `ArgutusJustice` (plugin class) — `onEnable` wires everything:
  constructs the six hooks, builds `JusticeManager`, registers the
  hub and the command as listeners, and binds `/justice`
  (executor + tab completer both `JusticeCommand`).
- The plugin class is also the **published cross-plugin API**
  (consumed reflectively by sibling plugins): `manager()`,
  `recordOffense`, `hasWarrant`, `custodyStatusOf`, `isImprisoned`,
  `docketExternalCase`, `companyMaySentence`. Do not rename or
  re-signature these — other plugins resolve them by name.
- Player surfaces, two legs with one rule set (the INTERFACE LAW):
  the GUI hub (`gui/JusticeHub`, an inventory listener) and the text
  command (`command/JusticeCommand`). Both call the same manager
  methods; gates live in the manager, never only in a surface.

## Manager map

`JusticeManager` is the single stateful core. Its class header is
the §-map: law codes (§J2), offenses (§J3), cases & courts (§J4),
petitions (§J5), custody & facilities (§J6), bounties (§J7), honor
classes & duels (§J8), kin feuds (§J9), Phase 9 feeds (§J10), the
§28.4 prison addendum (§J13) and trial by combat (§J14). Read the
header before editing a section.

Pure decision logic lives in `logic/` — no Bukkit, all unit-tested:
`JusticeMath` (terms, fines, credibility), `LawMath` (the §J2
article matrix), `PrisonMath` (§J6 custody/facility math),
`CombatMath` (§J14 bouts), `FlowMath` (GUI-flow render/arm rules),
`DayMath` (the §J13 day boundary), `HookRetryMath` (hook retry
decisions). If a rule can be stated without the server, it belongs
here, not in the manager.

## Seams (all reflective, all softdepend — the plugin runs degraded without any of them)

- `hook/FactionsHook` — factions, treasuries, wars, constitution,
  company charters. The load-bearing seam: without Factions the
  law/court/prison systems are disabled (see the enable warning).
- `hook/NpcsHook` — citizen records, prisoner/crime-log imports
  (§J1 migration), stores, personal-citizen pay.
- `hook/FaithHook` — state faith + tenets for the §J2 heresy
  articles, §J4 ecclesiastical courts and the §J14.1 faith overlay.
  Resolves exactly the API it calls (1.1.9).
- `hook/CoreHook`, `hook/CompaniesHook`, `hook/VaultHook` — skill
  reads, company sentencing/charters, and the economy.
- Letters carries Justice's bounties/warrants outward: Letters'
  own hook reads Justice state; on this side the seam is the
  published plugin-class API above plus the manager's bounty
  methods (§J7).
- `hook/HookRetryDriver` re-resolves late-loading hooks after
  enable; its decisions are `HookRetryMath`.

## Where state lives

- One record graph: `store/JusticeData` (lists of `model/*Rec`,
  each with a `toMap`/`fromMap` codec). Lookup helpers on the data
  class (`casesOf`, `offensesOf`, `custodyInFacility`,
  `custodyByFacility`, …) are the only sanctioned scans.
- Persistence: `store/JusticeStore` → `justice.yml` in the plugin
  data folder, saved atomically (temp file + rename). Persisted
  keys are frozen — a rename is a data migration, not a refactor.
- Law codes (§J17, 1.1.12): NOT in `justice.yml` anymore. One shard
  per faction (`store/SharedLawCodes`, `<factionUuid>.yml`) in the
  shared law dir (`laws.shared-dir`, default `shared/justice-laws`
  resolved against the server data root — the Faith-registry
  convention), on the §J15 spine (`ShardFiles`/`ShardCodec`,
  per-record lock, revision-checked merge-on-write). Reads are
  fresh via `JusticeManager.storedCode`; `JusticeData.lawCodes` is
  only a cache of the shard picture. The one-time migration out of
  `justice.yml` is `store/LawShardMigration` (pure decisions) +
  the manager's enable path (pre-shard backup, report file, the
  persisted `lawShardsMigrated` marker). Warrants cross the same
  way since §J15 (`store/SharedWarrants`); everything else —
  offenses, cases, custody, facilities, seq counters — stays local.
- The manager mutates records in place and calls `save()`; the
  daily cycle is `runDaily` (04:00 America/Detroit), which runs the
  §J13 passes — custody, facilities, contracts, imports — in order.
