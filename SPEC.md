# ArgutusJustice — SPEC (Tyler, 2026-11-27: "add it in as a separate module" + "add a criminal justice system")

A FIFTH stack addon: law codes, evidence, courts, sentences and
prisons for the Argutus Minecraft stack. Separate jar, house
architecture: softdepend ArgutusFactions / ArgutusCore /
ArgutusNPCs / ArgutusFaith / Vault, graceful degradation,
GUI-first (`/justice` hub + the `/f` Justice page hook), every
number in config.

**Build slot: AFTER the ArgutusNPCs v1.1 + ArgutusFaith release
verifies live, BEFORE Phase 9.** Phase 9's purges, coups and
courts-martial sentence INTO this module — it must exist first.
Status at spec time: **spec-complete; pure math shipped and
tested** (`PrisonMath` 13 tests + `JusticeMath` 10 tests, both
variants, green — verified standalone against JUnit 5.11; the
plugin skeleton/build is the build slot's work, per Tyler's
"spec-complete beats code-partial" call for this module).

## J1. Architecture & install-order independence

The stack is install-order-independent (the FAITH-SPEC §F12
principle, applied again): Justice detects pre-existing state and
offers catch-up instead of assuming a green-field world.

- **First-run migration:** on Justice's first enable against
  existing Factions data, every existing faction receives its
  government **default law code** (§J2) and is flagged
  `law-pending`: the leader gets a settlement-style prompt in the
  `/f` Justice page (highlighted, un-nagged, no penalties) to
  review/customize the code. Nothing is auto-prosecuted under a
  code the faction hasn't seen.
- **Existing holds migrate:** POW and criminal holds recorded by
  ArgutusNPCs (its prisoner store) are imported as Justice
  holding records (offense class POW/CRIME, original capture day
  preserved); NPCs' minimal stockade holding remains the fallback
  when Justice is absent, and Justice SUPERSEDES it when present
  (integration hooks, not duplication — NPCs checks for Justice
  the way it checks for Faith).
- **Degradation matrix:** no NPCs → no citizens to prosecute, but
  player crime/courts/prisons work at the faction level; no Faith
  → heresy/apostasy articles cannot be enabled (no faith data);
  no Factions → Justice does not enable its faction systems (law
  needs a lawgiver) and says so in console; no Core → skill-based
  ransom-value inputs read zero.
- Stores: Justice owns `justice.yml` (evidence, docket,
  sentences/records, facilities, custody ledger — and, until
  1.1.11, the law codes). Since §J17 (1.1.12) law codes live in
  per-faction shared shards and warrants in §J15 shared records;
  both cross servers, everything else in `justice.yml` stays
  local. NPCs keeps its prisoner store as the pre-Justice
  record; after migration, Justice is authoritative for holds.

## J2. Laws — the law code

Each faction has a **LAW CODE**, chosen/customized in the `/f`
Justice page (law editor with constitutional greying EXPLAINED —
a greyed article shows WHY it is greyed). The offense list is
drawn from the world:

theft · assault · murder-of-civilian (mirrors the NPCs atrocity
ledger — a recorded atrocity is automatically an offense record)
· trespass · smuggling · toll evasion · tax evasion · vandalism ·
desertion (military interlock) · oath-breaking · bribery.

Each article: enabled/disabled + severity band (MINOR / MODERATE
/ SERIOUS / CAPITAL, `JusticeMath.sentenceBand`).

**Government-locked articles (the limits ARE the flavor):**
- **Theocracy** may add **heresy** and **apostasy** (Faith
  interlock — needs ArgutusFaith; the faith's own records supply
  the offense evidence).
- **Fascist / Junta** may add **sedition**.
- **Republic CANNOT enable status offenses** (heresy / sedition /
  apostasy greyed out with the reason shown: rule-of-law identity
  — `JusticeMath.statusOffenseEnabled`).
- **Anarchist** codes are **restitution-only**: no imprisonment
  articles exist to enable (`JusticeMath.imprisonmentAllowed` =
  false); every sentence is restitution, labor-by-agreement, or
  exile-by-vote.
- Defaults per government ship sane (the §J2 table lives in
  config; Republic defaults exclude status offenses because they
  must, Fascist defaults include sedition, etc.).

**Enactment:** law changes are public record (gazette) with an
**enactment delay** (config hours; Fascist/Junta shorter, still
delayed) and **NO RETROACTIVITY anywhere** — an offense predating
a law's enactment cannot be charged under it
(`JusticeMath.lawAppliesToOffense`); ex post facto prosecution
attempts are an infamy input against the prosecutor.

## J3. Crime & evidence

Crimes generate **EVIDENCE records**: witnesses (citizens/players
present — presence sampled at the offense event), physical traces
at the scene (strength decays on a half-life,
`JusticeMath.traceFreshness`), and guard observations. Evidence
strength is a single number the court sees
(`JusticeMath.evidenceStrength`: witnesses dominate, traces add,
guard observations are steady).

- **Investigations ledger:** unsolved crimes sit open; guard
  patrols and a **Sheriff/Investigator desk** (NPCs desk
  interlock — a citizen or an enlisted soldier assigned) slowly
  build cold cases (`JusticeMath.coldCaseProgress`).
- **Warrants:** at the evidence threshold (config, default 50) a
  warrant issues: guards arrest on sight in-claim; a **bounty**
  posts for everyone else (bounty board in `/f` + market towns).
  Below threshold, guards may watch but not arrest.
- **Arrest** uses the NPCs capture machinery (surrender prompt
  for players; citizens comply or flee by trait). **Resisting
  arrest** is its own offense. **Arresting without a warrant or
  record** is itself actionable: grievance for the victim's side;
  in a Republic it triggers an automatic investigation of the
  arrester.
- **Bounty hunters:** players may take warrant bounties —
  capture, not kill: delivering the wanted ALIVE pays full, dead
  pays half and raises questions (`JusticeMath.bountyPayout`).

## J4. Courts

Sentencing above minor fines requires a **HEARING** — GUI trial
panel: the charge, the evidence strength (shown, not hidden),
the accused's plea: **guilty** (sentence discount, config 25%),
**not guilty** (trial roll on the evidence,
`JusticeMath.convicted` against the court's lean), **no-contest**
(threshold −10). Court flavor by government:

- **Republic — jury of citizens:** composition math; **player
  members may be called as jurors and vote** (suffrage interlock,
  NPCs §25.10: one juror one vote, no privilege — a player juror
  is one vote among the panel, `JusticeMath.juryConvicts` strict
  majority). Hardest court to convict in (threshold 65).
- **Fascist — tribunal:** fast, prosecution-weighted (threshold 40).
- **Theocracy — ecclesiastical court:** priests judge; faith
  offenses are theirs alone.
- **Collective — people's court:** assembly vote for major cases.
- **Monarchy — royal justice:** the leader or an appointed judge;
  the pardon power lives here.
- **Feudal — lord's court:** the claim-holder judges offenses in
  their claim.
- **Warband — TRIAL BY COMBAT:** for eligible offenses the accused
  may demand it: fight the faction champion in an arena plot;
  **win = acquitted, lose = sentence stands** (no doubling —
  `JusticeMath.trialByCombatAcquits`).
- **Junta — courts-martial** for the enlisted (military
  interlock: desertion and duty offenses; officer court per the
  Military System).
- **Anarchist — restorative circle:** victim + accused agree
  restitution; no agreement → exile vote.

**Wrongful conviction:** a conviction on evidence below the
warrant threshold is wrongful on its face
(`JusticeMath.wrongfulConviction`) — acquittal-on-appeal +
compensation from the treasury + the prosecutor's record stains
(a standing flag officials can see). Witness bribery exists
(corruption interlock, §J6) and is how evidence gets fabricated —
and discovered fabrications stain twice.

## J5. Sentences

The menu, constitution-gated (bands in `JusticeMath`):
**fines** · **restitution** (pay the victim — the Anarchist
default and available everywhere) · **labor terms** (the prisoner
labor machinery: rate below free workers, food only, no wages,
never Jobs/Skills credit) · **jail/prison terms** (§J6) ·
**probation** (free but recorded; violation = the original
sentence executes) · **exile** (banishment from the faction's
claims for a term; returning = trespass arrest) · **execution**
(the existing atrocity/execution rules govern — executing a
prisoner is the worst atrocity class, NPCs §28.4) · **outlawry**
(existing system).

Sentences are **public ledger records**. Criminal **records
persist** (rap sheet viewable by officials); expungement only via
pardon/amnesty (§J8). Player sentences are real-time with
**OFFLINE TIME COUNTING** toward the term — prison is never a
logout ban (`PrisonMath.playerReleaseAt`).

## J6. Prisons (the prison system, homed here wholesale)

The full prison design from Tyler's 2026-11-27 briefs lives in
this module (it was descoped from ArgutusNPCs v1.1, which keeps
only minimal POW stockade holding):

- **Facilities, one holding system, three tiers** (`PrisonMath`):
  **JAIL** — small holding designated in any faction claim (cell
  area + door point designated in GUI like chests/beds), capacity
  ~4, short sentences + pre-trial/pre-ransom holding + crime
  catches. **PRISON** — Town-tier+ dedicated building in the town
  building set (real materials, NPC builders raise it), capacity
  ~16+, required for long sentences and POW camps at scale;
  staffing from the Guard desk / military garrison pool.
  **STOCKADE** — the wartime field variant: cheap, fast, low
  security, POWs only. Anarchist factions **cannot build prisons**
  (jail max 24h holds, then release/exile/ransom — resolve fast,
  it's their flavor).
- **Cells are physical:** citizen prisoners are teleport-confined
  to the cell area; player prisoners are boundary-confined
  (confinement radius, `prison.confinement-radius`).
- **Who's inside:** criminals (from §J3/J4), POWs (until ransom/
  exchange/war end; facility tier sets capacity/security),
  outlaws captured in-claim (serve the term or pay the
  reparations balance), debtors/heretics/political prisoners —
  government-gated (Theocracy heresy, Fascist/Junta sedition —
  Phase 9 feeds these; Republic FORBIDS imprisonment without a
  crime/POW record: the sentencing GUI requires a linked offense
  record, `PrisonMath.sentenceAllowed`; Collective sentences add
  REEDUCATION — ideology drift on the prisoner during the term;
  Monarchy adds royal pardon events; Warband converts to thralls
  instead of terms).
- **Terms:** real-time for players (config caps: minor 30 min,
  major 2 h, POW = war duration; offline counts), day-based for
  citizens. Good behavior/prison labor shortens terms
  (`PrisonMath.termRemaining`). **Bail** (money, skips pre-trial
  holding), **parole** (release with a conduct window; reoffense
  = full term + enhancement), **leader pardon** (political cost
  where the offense was public: atrocity pardons spike grievance;
  amnesties are gazette-posted events).
- **Operation:** prisoners eat from the faction food chest, fed
  LAST after citizens — starving prisoners = mortality + riot
  pressure + grievance evidence. Guard staffing ratio per tier
  modifies security (`PrisonMath.staffingFactor`).
- **Escapes — a project, not a roll:** methods TUNNELING (slow,
  labor/tool access speeds it, spoil matters, discovery resets +
  solitary), GUARD BRIBERY (a bribed guard IS a door at shift
  change), WALKOUT (disguise/work-detail exit at shift changes
  and musters), RIOT DIVERSION (opportunistic spike), OUTSIDE
  HELP (smuggled tools via VISITS raise progress; a wartime raid
  is the rescue path below). Progress is hidden from the captor;
  DISCOVERY rolls run on staffing/rounds (`PrisonMath.
  discoveryChance`); discovered = attempt fails, solitary (no
  labor, no visits), term enhancement; repeat attempts face a
  facility **alertness** state that decays over weeks. Success =
  ESCAPED + captor-funded bounty; the escapee must LEAVE the
  captor's territory (recapture in-claim within the window =
  straight back, enhanced). Escaping is NEVER an atrocity and
  carries no infamy — captors who execute recaptured escapees eat
  the normal execution rules.
- **Riots:** overcrowding + starvation + Dread accumulate riot
  pressure (`PrisonMath.riotPressure`); a riot is a guards-vs-
  prisoners event (facility damage from the prison's own build
  manifest, mass-escape chance, bridge-posted). Suppression
  choices: feed them (costs food, ends it), concede labor terms,
  or force (prisoner deaths in suppression are ledgered;
  civilian-class prisoners killed = atrocity rules apply).
- **Rescue:** wartime raids reaching the cells in a declared war
  free their people (mass release, grievance-free — it's war);
  peacetime jailbreak assistance = crime + grievance.
- **Records:** the prison ledger (`/f` Justice page: current
  prisoners, terms, release dates) and the **deaths-in-custody
  ledger** — deaths in custody are ALWAYS ledgered with cause; a
  faction whose prisoners keep dying acquires grievance/infamy
  exposure (thresholds by government flavor in config).
- **The three release paths are first-class in the prisoner's
  own "Your Case" GUI** (offense, term, time served, honest odds
  and prices shown): ESCAPE (above), PURCHASE, NEGOTIATION.
  - **PURCHASE — commutation (official):** buy out the remaining
    term at an escalating per-day rate (`PrisonMath.
    commutationPrice`) paid to the captor treasury, government-
    gated (`PrisonMath.commutationAllowed`): Republic — fines/
    minor only, serious terms are NOT purchasable (the GUI
    refuses); Oligarchy — everything at a discount
    (`commutationPriceFactor` 0.75); Fascist/Junta — framed as a
    discretionary "treasury donation" the leader approves;
    Theocracy — penance-payment set by priests; Collective —
    minor only (buying out while others serve is an unrest
    input); Warband — weregild, respected absolutely.
    **Self/family/faction ransom** runs on the prisoner VALUE
    model (`PrisonMath.ransomValue`: rank — officers and Generals
    are expensive, feeding the military capture incentives —
    skills, citizenship). **Bribery (unofficial):** offer a
    specific guard money to look away or misfile a release date;
    acceptance math is wage-discipline (`PrisonMath.
    bribeAccepted` — UNDERPAID GUARDS ARE BRIBABLE; loyalty
    resists; feared regimes' guards report more). Caught = term
    enhanced, guard jailed/dismissed, corruption record on the
    facility; the Justice page shows the facility's alertness/
    corruption stats; leaders may AUDIT (costs money, resets
    corruption, guard morale dip).
  - **NEGOTIATION:** petitions from the release panel — to the
    prisoner's OWN faction (ransom/rescue/negotiation requests,
    one-click leader actions in `/f`), to the CAPTOR (payment, a
    labor pledge = indenture contract with a hard end date and
    escrowed completion, an information offer — espionage
    interlock, attribution risk on the informer — or an OATH OF
    PAROLE), and to their FAITH (Faith addon: co-religionist
    factions and the priesthood intercede; Theocracies weigh it
    heavily; rude refusal by a persecutor is a grievance input —
    a diplomacy-score modifier, not a hard block).
    Leader-to-leader release deals live in the diplomacy GUI:
    straight payment, PRISONER EXCHANGE (swap lists side by side
    — the POW exchange extended to peacetime criminal/outlaw
    swaps), concessions (transit rights, trade terms, a dropped
    grievance, alliance favor), and war-peace clauses (already
    specced). PAROLE OATHS: sworn terms (not fighting in the
    current war, no entry to captor territory for X days, a labor
    pledge); oath-breaking is LEDGERED dishonor (infamy-lite +
    grievance + the oath-breaker's future petitions discounted
    server-wide — `PrisonMath.petitionCredibility`; reputation is
    a currency). The negotiation GUI shows LEVERAGE explicitly:
    prisoner value, captor treasury need (a broke captor's price
    softens), war state, time-served fraction, public pressure
    (a famous prisoner costs standing to hold during festivals/
    amnesty seasons) — shown numbers, no hidden math.
  - Citizens use all three paths through their owner/Director:
    citizen escape attempts fire autonomously on the same math
    when morale/desperation crosses thresholds; citizen families
    can pay ransoms from household purses (generations interlock,
    NPCs §28.1).

## J7. Directors & the fallback jurisdiction (Tyler amendment, 2026-11-27)

Citizen crime, arrest and sentencing run autonomously on the same
records. A Director proposes sentences within mandate for NPC
factions; player-faction Directors may process MINOR cases at
STEWARD+ with the ledger public — major cases are always the
leader's.

**Players are tried by people — with a fallback.** The NEVER
list, stated accurately:

- The Director **never sentences a player WHILE a human
  sentencing authority is available**, **never executes a
  player**, and **never exceeds mid-band** (below).
- **FALLBACK JURISDICTION:** the Director MAY sentence a player
  when NO human sentencing authority is available — (a) the
  trying faction has **no player holding a sentencing role at
  all** (a pure NPC faction trying a captured/criminal player —
  the alternatives are holding players forever or releasing
  everyone, both absurd), or (b) authority-holding players exist
  but **none has taken the case within the fallback window**
  (config, default 24h real time from docketing; **the window has
  a hard floor of 12h** — `JusticeMath.effectiveFallbackWindow
  Hours` — so "no players around" cannot be gamed by timing
  arrests to a leader's sleep). The docket shows the case as
  **"awaiting human authority"** until it lapses, and shows WHICH
  branch authorized a machine trial.
- **Safeguards on every Director player-sentence (invariants,
  tested in `JusticeMath`):**
  1. **STRICT BANDS** — the sentence falls in the law code's
     published band for the offense, **at or below the band's
     midpoint** (`machineFineCap` / `machineTermCapDays`). No
     discretion upward, ever.
  2. **NO CAPITAL** — never execution, never the maximum term
     (`machineMayImposeCapital` = false). Capital-eligible cases
     are held at the highest non-capital sentence until a human
     authority reviews (or commute by rule at a config cap).
  3. **HIGHER EVIDENCE BAR** — conviction requires evidence
     ABOVE the normal threshold by a config margin
     (`machineConvictionThreshold`): a thin case a human jury
     might convict on must ACQUIT in a machine trial.
  4. **DISCLOSURE** — the verdict shown to the accused reads
     "Sentenced by the Faction Director — no human authority was
     available," with the fallback branch named.
  5. **PROVISIONAL + AUTO-REVIEW** — every Director
     player-sentence is flagged **MACHINE-SENTENCED** in the
     public ledger and auto-surfaces for human review the moment
     a sentencing-authority player joins / logs in / accepts
     office in that faction; the reviewer may uphold, reduce, or
     void-with-compensation (the §J4 wrongful-conviction
     machinery). The player may also appeal outward meanwhile
     (own faction / faith intercession, §J6 negotiation paths).

The same fallback logic drives the `/f` court docket UI states:
OPEN → AWAITING HUMAN AUTHORITY (window running, branch (b)) →
HUMAN-TRIED or MACHINE-SENTENCED (branch shown) → UNDER REVIEW
(when a reviewer surfaces) → FINAL.

## J8. Enforcement & after

Probation/parole supervision runs through guards (check-in
events; a missed check-in is a violation record). **Amnesty and
pardon flows** live here: leader pardon (political cost where the
offense was public — atrocity pardons spike grievance), general
amnesties as gazette-posted events (festival/amnesty seasons are
when famous prisoners cost the most standing to hold, §J6).
Fugitive status interlocks with the escape system: an escapee
carries a warrant everywhere the captor's diplomacy reaches.
Expungement only via pardon/amnesty — otherwise the rap sheet is
forever, and officials can read it.

## J9. GUI & theater

`/justice` hub (own command; the same panels hook into the `/f`
Justice page when Factions is present — house pattern): law code
editor (constitutional greying explained), warrants + bounty
board, court docket (with the §J7 states), prison management
(facilities, capacities, staffing, alertness/corruption, riot
pressure, suppression actions), the prisoner's "Your Case" view,
records office (rap sheets, ledgers). Gazette/bridge: laws
enacted, major verdicts, executions, amnesties, escapes,
commutations, exchanges, parole-oath breaks. Barks-tier events
(petty fines, minor releases) stay in the gazette only.

## J10. Phase 9 hooks (specced now, wired then)

- Sedition/heresy political imprisonment (§J2 gates) receives
  Phase 9's purge and coup outcomes: failed plotters are
  imprisoned/exiled/executed THROUGH Justice records (Military
  System addendum), never by ad-hoc removal.
- Courts-martial (Junta) route duty offenses here for sentencing.
- The Director's politics (NPCs §25) proposes; Justice disposes —
  a Director can docket a case but sentencing follows §J4/J7
  rules including the fallback jurisdiction.

## J11. Math inventory (shipped with this spec)

`PrisonMath` (13 tests): facility capacities/security, Anarchist
facility caps + hold limits, staffing factor, Republic
no-record-no-sentence gate, political-offense gates, player term
accrual incl. the offline-counts rule, good-behavior shortening,
escape progress/discovery modifiers, commutation curve + gates +
Oligarchy factor, bribery acceptance incl. the unpaid-guard
effect, ransom value model, riot pressure, oath-break ledger.
`JusticeMath` (10 tests): evidence composition + trace decay,
warrant threshold, cold-case progress, court lean by government,
wrongful-conviction rule, jury majority incl. player jurors,
trial by combat, sentence bands + plea discount, constitutional
gates, bounty payout + no-retroactivity, and the §J7 fallback
jurisdiction set (window floor, branch logic, machine evidence
bar, mid-band caps, no-capital invariant).

## J12. Open questions

- QJ1: Sheriff/Investigator — a new NPCs desk role, or a military
  posting? (Spec assumes either can hold it; pick at build.)
- QJ2: Do player jurors get summoned cross-faction for allied
  trials, or strictly own-faction? (Default: own-faction.)
- QJ3: Should the bounty board be visible server-wide or only in
  market towns / the captor's diplomacy reach? (Default: market
  towns + diplomacy reach.)
- QJ4: Compensation amounts for wrongful conviction — flat per
  severity, or term-served-scaled? (Default: term-scaled.)

## J13. Autonomous prison operation (Tyler, 2026-11-27: "the factions and companies can build and run the prisons on their own without player intervention")

The full loop — detect, build, staff, feed, sentence (where
lawful), release, audit — runs with **zero player clicks** where
the constitution allows. The Justice page is a live read-only-
truth view of an operation that runs whether or not anyone opens
it; the gazette carries its events.

### Faction-run (Director-operated)

- **Demand detection:** prisoners in overflow (jail over
  capacity, POWs unhoused), warrants unexecuted for lack of
  cells, or a rising crime-rate trend raise a **facility
  requirement** in the Director's build planning. NPC factions
  act on it directly. Player factions: ADVISOR proposes
  (one-click approve), STEWARD may expand/maintain within budget
  caps, VICEROY may build new facilities within caps. Prisons
  are infrastructure — they are NOT on the Director NEVER list;
  sentencing PEOPLE is the gated act, not owning cells.
- **Build:** the facility enters the town build queue like any
  building (NPCs §19/§28 machinery): real materials from the
  material chest, buy contracts posted on shortfall, builders
  raise it, a plaque records it. Site by the existing
  build-placement logic — inside claims, near the hall/barracks
  preferred.
- **Operate (daily cycle, all automatic):**
  - Guards auto-assigned from the Guard desk / military garrison
    pool to meet the tier staffing ratio
    (`JusticeMath.guardsRequired`); shortfalls hire from the
    citizen labor market — wages from the treasury, like any
    posting.
  - Food drawn from the food chest (prisoners fed last, §J6);
    when the chest runs low the operator posts food **buy
    contracts / market purchases BEFORE anyone starves**
    (`JusticeMath.shouldOrderFood`). A starvation day is a
    system failure the ledger records AGAINST THE OPERATOR, not
    an accident.
  - Minor citizen cases sentenced by the Director under §J4/J5
    rules; player cases only via the §J7 fallback jurisdiction.
  - **Terms tracked; releases execute ON TIME, automatically.**
    Holding past term is a ledger offense BY THE FACTION ITSELF:
    the system fines its own operator into the prisoner's
    compensation (`JusticeMath.releaseDue` /
    `overholdingCompensation`). This invariant is tested.
  - Ransoms/exchanges processed when their terms are met.
  - **Corruption audits run on a schedule** — the Director
    audits its own facilities; findings are acted on (bribed
    guards dismissed or imprisoned in their own jail, corruption
    stat reset, morale dip per §J6).

### Company-run (private prisons)

- A company in the **security/corrections industry** (added to
  the Companies industry set by this spec — see Companies SPEC
  cross-reference) may build a prison on its tenancy land and
  contract with factions to hold their prisoners. NPC companies
  may found into corrections autonomously when unserved demand
  exists: **a faction holding prisoners without capacity IS
  demand** (the §18 founding logic reads Justice's overflow
  records as its unserved-industry signal).
- **Contract model:** per-prisoner-per-day rate, escrowed/billed
  like other contracts; the term is set by the sentencing
  faction. **The sentencing stays with the faction's courts —
  the company holds bodies, it never judges.** Hard line, tested
  invariant (`JusticeMath.companyMaySentence` = false): no
  private sentencing, not even under fallback jurisdiction; a
  company facility housing a Director-sentenced player names the
  FACTION authority on the record.
- **Standards & inspection:** the contract carries standards
  (feeding level, capacity ceiling, staffing ratio, deaths/
  escapes reporting). The client faction may INSPECT (Justice
  page action; NPC client Directors inspect on schedule —
  Fascist commissar contracts inspect at double frequency,
  `inspectionIntervalDays`). Inspection measures TRUTH FROM THE
  LEDGERS: deaths in custody, escape rate, feeding spend vs
  contract rate. Breaches: fines from the operator's treasury, a
  cure window, then contract termination + prisoner transfer +
  scandal — the operator's corrections record is stained, and
  **future bids across ALL factions see it** (bid penalty in the
  bid GUI, `correctionsBidPenalty`).
- **The temptation, modeled honestly:** operator profit =
  per-diem − upkeep, so underfeeding and crowding are profitable
  UNTIL the ledgers catch them. That is WHY inspection and
  deaths-in-custody publicity exist. The incentive is not nerfed
  away; it is policed with transparency (house pattern).
- **Constitution gates** (`JusticeMath.privatePrisonAllowed`):
  Republic may BAN private imprisonment by law-code article
  (existing contracts wind down in order); Collective bans it
  outright (state/communal facilities only); Oligarchy favors it
  (bid bonus ×1.15); Fascist prefers state-run but permits
  company facilities under a state commissar; others neutral.
- **Prisoner labor in company facilities:** output sold by the
  operator with a config revenue share to the sentencing
  faction; the labor rate cap (~15% of player) applies
  IDENTICALLY — no operator extracts more by calling itself
  private.
- **Nationalization interlock:** a corrections company is a
  normal Companies §17 target (and a tempting one); route-style
  seizure of its prison follows §17.9 with the facility as
  infrastructure.

### Invariants (all unit-tested in `JusticeMath`)

Auto-release on term completion + operator overholding
compensation · staffing auto-fill requirement · food-shortfall
purchase trigger fires before the starvation threshold · private
sentencing hard refusal · constitution gates on private
contracts · corrections-record bid penalty · Fascist inspection
frequency doubling.


## INTERFACE LAW (Tyler 2026-11-27 — standing rule, all plugins in the stack)

Every player-facing function ships TWICE: (1) a GUI path in the
relevant hub/panel — the primary surface: buttons, lists, confirms,
progress displays — and (2) a TEXT COMMAND with FULL functional
parity: anything doable in the GUI is doable by command and vice
versa, never a stub, never read-only. Commands follow the house
pattern (hub command + subcommands, tab completion, help output).
Admin/RCON surfaces keep the house pattern (console status/override
commands) IN ADDITION, not instead. Controller parity rides on the
GUI side. Every release report carries an interface-parity line per
plugin; an exception is named explicitly as parity debt with the
release that closes it — silence is not a waiver.

## J14. Trial by combat (Tyler, 2026-11-27 — second-shelf approvals: "Yes for all")

The §J4 Warband line was the seed; this chapter generalizes it
into a **law-code article** any faction enables, restricts or
bans under its constitution: where the article permits, an
accused may stake the case on a single refereed bout instead of
the evidence verdict. **The verdict by combat REPLACES the
evidence verdict** — it is not an appeal, a discount, or a
second roll. The champion institution is the point of the
system: a frail ruler, a rich oligarch or a pious elder with a
great champion holds a real strategic asset, and a faction's
standing champion is a person the whole server knows by name.

### J14.1 The article

- **One new §J2 article: `trial-by-combat`**, edited in the
  `/f` Justice page law editor like every other article —
  enabled / restricted / disabled, with constitutional greying
  EXPLAINED where a government cannot choose freely (below).
  It carries no severity band of its own; it keys off the
  charged offense's band (§J14.3).
- **Enactment is §J2 machinery, unchanged:** public record,
  enactment delay, and **NO RETROACTIVITY** — a case docketed
  before the article takes effect (or after it is repealed) is
  tried under the code as it stood at docketing
  (`JusticeMath.lawAppliesToOffense`, applied to the article
  itself). Enabling combat mid-case gives the accused nothing;
  banning it mid-case takes nothing away.
- **Faith overlay:** a faction's state faith may FORBID the
  ordeal (`faithForbidsCombat` — read from the faith's tenet
  set at build: a sanctity-of-life / nonviolence doctrine
  forbids; War/Warlike tenets bless; an Undeath-tenet faith
  NEVER forbids — death is its sacrament). A forbidding state
  faith greys the article out with the reason shown, exactly
  like a constitutional lock. A non-state faith's stance binds
  only its own adherents' consciences — and their champions'
  consent (a citizen of a forbidding faith will not consent
  to champion, §J14.4).

### J14.2 The government matrix

| Government | Position | Notes |
|---|---|---|
| **Theocracy** | EMBRACED | The god decides; this is the ecclesiastical court's own instrument (§J4). A priest MUST officiate (§J14.5). Faith offenses (heresy/apostasy) are the purest cases — god judging heresy is the doctrine working as intended. Default ON. |
| **Warband** | EMBRACED | Constitutional, not an article: the §J4 Warband court IS this chapter. Always on; a Warband cannot ban it short of ceasing to be a Warband. A lost bout's sentence stands and §J6 thrall conversion applies as normal. |
| **Fascist** | PERMITTED | Honor offenses + MODERATE/SERIOUS/CAPITAL classes. The tribunal answers demands as a matter of state honor — unlawful refusal costs double (§J14.7). Sedition: NO refusal exception (R43, Tyler 2026-11-27) — a sedition accused may demand the ordeal ONLY where the conviction carries a death sentence, and winning commutes to LIFE IMPRISONMENT, never acquittal (§J14.6). Default ON. |
| **Junta** | PERMITTED | The courts-martial flavor (§J4): enlisted duty offenses are demandable, and the institution runs on officers and champions. Sedition demands must be answered like any other — a junta that fears its own soldiers' verdict has already lost. Default ON. |
| **Monarchy** | PERMITTED | Royal justice (§J4): the crown fields the King's/Queen's Champion; the §J4/J8 pardon power is untouched (a pardon after a lost bout is the king overruling his own god — legal, and the grievance math notices). Default ON. |
| **Feudal** | PERMITTED | The lord's court (§J4): the lord, his household champion, or the accused's own champion in the claim where the offense sits. Default ON. |
| **Oligarchy** | RESTRICTED | Civil/commercial disputes + MODERATE criminal classes; SERIOUS/CAPITAL demands require the accused to post a combat bond (config). Money buys the finest champions in the world and the code knows it — modeled, not nerfed (house pattern). Default ON (restricted limb). |
| **Republic** | BANNED (criminal) / CIVIL LIMB IN | **Jury trial is an eternity clause** (ConstitutionMath): a combat verdict replacing a jury's is constitutionally impossible — the article is greyed out with that reason, not merely defaulted off. CIVIL LIMB (R42, Tyler 2026-11-27): two parties to a civil dispute may settle it by combat as binding arbitration, under TWO gates, both required — (a) BOTH parties consent, and (b) the arbitration is not illegal under the Republic's constitution (a constitution that forbids the ordeal entirely closes the limb; the eternity clause protects jury trial in criminal cases and does not by itself bar consented civil arbitration). Parties fight PERSONALLY — no champions. Default: criminal banned, civil limb ON (both gates enforced). |
| **Collective** | RESTRICTED | The people's court (§J4) votes to permit EACH demand (assembly approval is part of the hearing, not a formality — a refused vote is a lawful refusal, §J14.7). No honor offenses; no accuser demands. Default OFF, enable-able. |
| **Technocracy** | BANNED (total) | Verdict by evidence and expertise is the regime's identity; an ordeal is a category error. **No duels at all (R47, Tyler 2026-11-27: "Technocracy doesnt get duels")** — criminal and civil, no limb, no exception, not enable-able. |
| **Anarchist** | RESTRICTED | No court exists to order anything: combat lives inside the restorative circle (§J4) as CONSENTED arbitration — accused, accuser and victim all agree, the bout settles whether the agreed restitution executes. No faction champion (there is no faction sword-arm), no compulsion, no accuser demand against an unwilling accused. Default ON (consent limb only). |

NPC factions take their government's row; a Director
administers the calendar under §J14.9's limits and nothing
more.

### J14.3 Eligibility — the demand is the defendant's wager

- **Who may demand:** the ACCUSED, in any eligible case — this
  is the primary right, and its logic is a wager: the accused
  trades a probabilistic evidence verdict for a single bout.
  The ACCUSER may demand only in **honor classes** (config
  subset of the code — assault and oath-breaking by default)
  and only in Theocracy / Fascist / Junta / Warband codes: an
  accuser who demands and loses kills the case AND takes a
  false-accusation record (grievance input for the accused's
  side; §J4's prosecutor-stain machinery reads it).
- **Eligible bands:** MINOR — never (fines are not worth
  blood; a demand on a minor case is refused as ineligible,
  lawfully, no cost). MODERATE / SERIOUS — eligible wherever
  the matrix permits. **CAPITAL — eligible in EMBRACED and
  PERMITTED governments, and this is the classic form:** the
  capital defendant stakes his life on the bout because the
  evidence track may take it anyway. In RESTRICTED governments
  capital demands follow the restriction (Oligarchy bond;
  Collective assembly vote; Anarchist consent).
- **Status offenses:** heresy/apostasy in a Theocracy are
  eligible (above). Sedition per the Fascist/Junta rows.
- **Timing:** the demand is lodged at docketing or at the
  hearing, **before the evidence verdict is delivered** — once
  a verdict exists, the case is §J8's (appeals/pardons), not
  this chapter's. One demand per case, ever.
- **The informed wager:** at demand time the presiding
  authority has ALREADY recorded, sealed, the sentence the
  evidence track would impose on conviction (the §J5 band
  sentence for the charge). Before the accused confirms, the
  "Your Case" GUI shows him: the charge, the evidence strength
  (§J3's shown number), the sealed sentence he is wagering
  against, and — in a capital case — that the bout is to the
  death (§J14.10). A demand is confirmed with open eyes or not
  at all.

### J14.4 Champions

- **The accused may fight personally or name a CHAMPION.**
  Eligible champions: any player; any citizen of the accused's
  faction; a citizen of the trying faction (for the court's
  side, below); a §29 mercenary under a champion contract
  where the article permits it (QJ9 — the band's
  contract-loyal invariant binds: a band under contract to one
  side fields no champion for the other).
- **CONSENT IS ABSOLUTE AND RECORDED.** No one — player or
  citizen — is ever fielded without a recorded consent to
  THIS bout. A citizen consents or refuses by disposition and
  faith (a citizen of a forbidding faith refuses, §J14.1; a
  citizen may refuse a bout against kin — the NPCs §28 family
  loyalty rule: kin never fight kin, and the referee's pairing
  check enforces it). **Capital bouts require CAPITAL-AWARE
  consent:** the consent prompt states the bout is to the
  death, and a standing champion's blanket consent NEVER
  covers a capital bout — fresh consent, per capital bout.
- **The standing champion:** a faction may maintain a
  **Champion posting** (NPCs desk interlock, alongside the §J3
  Sheriff desk — a citizen assigned at the hall/barracks, or a
  player holding the office). The standing champion is the
  court's default sword and the accused-side default for
  faction citizens who name none. Champion renown accrues on
  the Tournaments §T8 record — the same fame ledger, because
  it is the same institution wearing court dress.
- **The court's side:** the presiding authority fields the
  standing champion, or the accuser personally (honor
  classes), or another consenting champion. If the court
  cannot field anyone within the answer window (config,
  default 24h), the demand is UNANSWERED: the case returns to
  the evidence track — not an acquittal (the god was never
  properly asked) and not a refusal (§J14.7 does not bite).
- **Withdrawal:** a champion may withdraw any time before the
  bout begins — the demand then fails back to the evidence
  track, the champion takes a record note (visible to
  officials; a pattern is reputation), and no other penalty
  attaches. Withdrawal after the first blow is a yield/forfeit
  under Tournaments §T5's clocks-and-forfeits rules.
- **A champion's death** (possible only under §J14.10's
  capital reading) is a citizen death like any other: the
  estate waterfall and household consequences run (NPCs
  §28.1), the death is ledgered as death-in-ordeal with the
  case named, and the faction that fielded him pays honor
  compensation to his household (config; the §J6 weregild
  pattern). The champion's death is NEVER added to the
  accused's sentence — if the accused's champion falls, the
  accused loses the CASE (§J14.6); the sentence is the sealed
  sentence, nothing more.

### J14.5 The bout

**The refereeing is Tournaments §T5, cited whole, never
re-invented:** the mechanical referee (health, position,
inventory, effects, disconnects, clocks — it judges only what
it can observe), kit law (a dedicated COURT KIT template —
host-kit mode, identical gear, `justice.combat-kit`), the
yield rule (§J14.10), ring-out, bout clock, decision-on-expiry,
forfeit rules, and REAL_THEN_SIM for citizen-vs-citizen bouts
when the grounds are unloaded. **A bout involving a player —
as accused, accuser or champion — is NEVER simmed.**

- **Ground:** a court-designated arena plot (NPCs designated
  buildings; a Tournaments §T2 tier-1 grounds suffices — most
  faction halls' yards qualify once designated). During the
  bout the ground is protected under the Tournaments §T10
  truce pattern: no outside PvP, no interference; interference
  is a Justice offense (contempt class, §J2 machinery) and a
  referee flag is an EVIDENCE record per §T11.
- **Officiant:** in a Theocracy a priest (priest-desk citizen
  or priest player, Faith interlock) MUST bless the bout or it
  does not proceed — an unblessed ordeal is just a fight.
  Elsewhere, an officiant of the accused's faith may bless on
  request. The blessing is recorded (gazette line, faith
  record) and has **no mechanical combat effect** — the gods
  do not take config values.

### J14.6 Outcomes

- **Accused's side wins → ACQUITTED**
  (`JusticeMath.trialByCombatAcquits`, §J4). The verdict by
  combat REPLACES the evidence verdict entirely: the evidence
  record is sealed (retained, officials/Justice-readable,
  never re-prosecutable for the same act — an acquittal by
  combat is as final as any acquittal; evidence of a DIFFERENT
  offense is a new case). Warrants lift, custody releases,
  bounties void.
- **EXCEPTION — state-security capital cases (R43, Tyler
  2026-11-27).** Where the offense is against the state
  itself (Fascist SEDITION is the specced case) AND the sealed
  sentence is DEATH, the ordeal's terms change shape: the
  demand exists ONLY in that capital posture (no sedition
  demand lies for a lesser sentence), and a WIN does not
  acquit — it COMMUTES the death sentence to **LIFE
  IMPRISONMENT**. The god may spare the traitor's neck; he
  does not hand him back his freedom. A LOSS executes the
  sealed death sentence under §J14.10's capital rules, as any
  capital loss. The commutation is final and unappealable in
  both directions: the state cannot re-seek death for the same
  act, and the prisoner holds a life sentence, not a pardon —
  §J6/J8 clemency machinery reads it as a life sentence from
  the day of the bout.
- **Accused's side loses → the sealed sentence executes**
  (§J14.3's pre-recorded §J5 sentence). **No doubling** — the
  §J4 rule stands: losing the bout adds nothing to the
  sentence, ever. Probation/parole/pardon machinery (§J6/J8)
  applies to the executed sentence normally.
- **Draw** (clock decision tie under §T5): the god gave no
  answer — the case returns to the evidence track and the
  hearing proceeds. The demand is spent.
- **Forfeits:** accused-side no-show / disconnect beyond grace
  = the demand is waived, evidence track proceeds. Court-side
  failure to appear = ACQUITTAL (the court was asked and did
  not come).
- **Perjury of the gods (Theocracy):** a losing accused is
  additionally recorded by the faith as **god-judged** — a
  Faith standing record (the faith's own books mark the
  verdict; co-religionist intercession petitions, §J6, weigh
  it). It carries NO extra sentence: the sentence is the
  sentence. In a Fascist/Junta code the equivalent record is
  dishonor (officials-visible), equally sentence-free.
- **Publicity:** verdicts by combat are major verdicts in the
  §J9 gazette/bridge set, naming the case, the combatants, the
  champions and the outcome. The Annals take the entry (Core
  interlock) — ordeals are history.

### J14.7 Refusal — and what refusal costs

Where the article permits a demand, the demand is a RIGHT,
and the court may refuse only on stated lawful grounds:
ineligible band/class (§J14.3), the serial-demand gate
(§J14.8), a forbidding state faith (§J14.1), a Collective
assembly's vote, or the Anarchist consent limb failing.
(There is NO sedition refusal: R43 removed it — a Fascist
tribunal answers a capital sedition demand like any other,
on §J14.6's commutation terms.) **A refusal on any
other ground is an UNLAWFUL REFUSAL:**

- a **Crown ledger event** against the refusing faction
  (legitimacy input — Crown §C4's rule: legitimacy moves only
  through the event ledger, and this enters as one; doubled
  for Fascist codes, whose honor is the stated reason);
- a **grievance** for the accused's side (§J3's machinery);
- and the case proceeds on the evidence track **under the
  machine-trial evidence bar** (§J7's
  `machineConvictionThreshold`): refuse the god, and the court
  is held to the standard we hold machines to. Poetic, and
  deliberate.

A faction whose law BANS the article refuses by law — the
constitution speaking is never an unlawful refusal, and no
cost attaches. The accused withdrawing his own demand costs
nothing and spends it (§J14.3's one-demand rule).

### J14.8 Frequency — no serial demands

- One demand per case (§J14.3).
- **Personal cooldown:** after LOSING a bout, the accused may
  not lodge a new demand in a new case for
  `justice.trial-by-combat.demand-cooldown-days` (design
  default 7). Winning carries no cooldown — the god's favor
  is not rationed.
- A demand does not stay, pause or soften any OTHER case or
  any sentence already running; docketing fresh charges to
  manufacture fresh demands runs into the cooldown and the
  docket's own record (officials see the pattern — §J9 records
  office).

### J14.9 The Director NEVER list (extending §J7)

Stated as invariants, in §J7's register. A Director (any
mandate, any faction) may **NEVER**:

1. **ORDER** a trial by combat — no case is ever converted to
   combat by a machine decision;
2. **JUDGE** one — no presiding, no verdict, no blessing, no
   sentence flowing from a bout it ran;
3. **SENTENCE a case in which a lawful combat demand is
   pending** — under the §J7 fallback jurisdiction, a player
   accused's timely lawful demand SUSPENDS machine sentencing:
   the docket state stays AWAITING HUMAN AUTHORITY with the
   demand noted, and the machine trial proceeds only if the
   demand is withdrawn or the accused himself fails to appear
   (the §J14.6 accused-side forfeit). The fallback's
   alternatives-absurdity argument does not apply — a pending
   ordeal is a live human process, not an abandoned docket;
4. **CONSENT for a champion**, field a champion on anyone's
   behalf, or accept/refuse a demand on the court's behalf.

Citizen cases in NPC factions: a citizen accused's disposition
may ORIGINATE a demand (the demand is the citizen's, by trait
— NPCs disposition interlock), and where the article permits
it the Director may **schedule** the bout — scheduling is
administration, like §J13's prison operation; the bout judges
itself through the mechanical referee. Originating is never
the Director's; judging is never the Director's (R45).

**NPC judges — the bench before the machine (R45, Tyler
2026-11-27).** Judging is never the DIRECTOR's — but a court
need not wait for a human player to sit. Where NO human
sentencing authority is present, an **NPC citizen judicial
officer** of the faction (a citizen holding the court's
judicial office under §J4's court composition) may JUDGE and
PRESIDE over a trial by combat: open the hearing, rule on the
demand's eligibility, preside over the bout, and pronounce the
outcome the referee returns. The precedence is stated once and
governs the whole chapter: **human authority → NPC judge →
Director fallback.** A citizen judge is a PERSON of the
faction — his verdict is a court's verdict, not a machine
sentence, and it carries no MACHINE-SENTENCED flag. Only when
neither a human authority nor an NPC judicial officer is
available does a case fall to §J7's Director fallback
jurisdiction (cited, not duplicated — its caps, its
never-capital rule, and invariant 3 above all stand exactly
as §J7 wrote them). The Director's own role in an NPC-judged
trial remains what it was: scheduling and administration,
nothing more.

### J14.10 The yield rule — the open question, designed both ways

Tournaments §T5's invariant is absolute FOR SPORT: citizen
bouts end at the yield threshold
(`tournaments.yield-health-fraction`), because citizen death
is permanent and no game may burn people as entertainment. A
trial is not a game. The two readings:

- **READING A — yield-always.** §T5 imports wholesale: every
  ordeal bout, every class, ends at the yield threshold. The
  god decides by the yield as by the grave. No citizen ever
  dies in an ordeal; the institution is bloodless and
  therefore — the argument runs — cheaper: a capital
  defendant's wager costs him nothing he wasn't already
  risking, and champions become a renewable resource, which
  hollows out §J14.4's institution over time.
- **READING B — yield-except-capital (DEFAULT).** In
  MODERATE/SERIOUS classes the yield rule holds exactly as
  §T5. In **CAPITAL classes only**, the bout is fought **to
  the death** — the §T5 DEATHMATCH exception's shape, but
  inverted: there, citizens are barred because it is sport;
  here, citizens may die because it is a capital trial and
  death was already the case's stakes. Player combatants in a
  capital bout fight under the same death flag (symmetric —
  and cheap for players under the servers' keep-inventory
  rule, which is precisely why the citizen side of the rule
  is the one that matters). Capital-aware consent (§J14.4) is
  what makes Reading B lawful rather than a trap.

**Default: Reading B** (`justice.trial-by-combat.
capital-death-bouts: true`), flagged as QJ7 — Tyler's call
whether citizen champions may truly die for a capital case,
or whether the ordeal stays bloodless at every class.

### J14.11 Interfaces (INTERFACE LAW)

- **GUI:** the §J9 court docket / "Your Case" panel carries
  the demand action (**Demand Trial by Combat** — greyed with
  the reason where ineligible, per the §J2 greying pattern),
  the informed-wager confirmation (§J14.3: charge, evidence
  strength, sealed sentence, death-bout warning), champion
  nomination + consent prompts, the bout schedule/result view,
  and the verdict record marked **BY COMBAT** with combatants
  and champions named. The `/f` Justice page shows pending
  demands and the faction's standing champion.
- **Text parity (full):** `/justice combat demand <case>`,
  `/justice combat champion <case> <name>`,
  `/justice combat consent`, `/justice combat withdraw`,
  `/justice combat status <case>` — house hub pattern, tab
  completion throughout.
- **Admin/RCON:** the console status line gains pending
  demands and scheduled bouts; no admin surface can order,
  judge or void a bout (§J14.9 applies to tooling too — a
  voided ordeal is a data fix by the server owner, recorded
  as such in the ledger, never a quiet command).

### J14.12 Math inventory (spec'd additions)

Pure functions in `JusticeMath` style, tests owed at build:
`trialByCombatAllowed(government, articleState, offenseBand,
faithForbids)` — the §J14.2/J14.3 constitutional gate ·
`demandTimely(caseStage)` · `demandCooldownOk(lastLostBoutAt,
now)` · `refusalLawful(grounds)` · `unansweredDemand(answerBy,
now)` — extends the shipped `trialByCombatAcquits` (§J11)
rather than replacing it.

### Open questions (continuing §J12) — RULING PASS 2 (Tyler, 2026-11-27)

- QJ5: Republic civil limb — combat as binding arbitration
  between consenting parties: in or out? (Default: in,
  article-gated, parties fight PERSONALLY — no champions; it
  is their dispute.)
  **RESOLVED (R42, Tyler 2026-11-27): IN, with two gates.**
  Civil combat arbitration is lawful in a Republic only if
  (a) BOTH parties consent, and (b) it is not illegal under
  their constitution. Criminal remains banned by the eternity
  clause. §J14.2's Republic row carries both gates.
- QJ6: Fascist sedition demands — the tribunal's state-
  security refusal: kept, or must the state answer like the
  Junta? (Default: refusal kept, cost waived.)
  **RESOLVED (R43, Tyler 2026-11-27): the draft is REPLACED.**
  There is no sedition refusal exception. A sedition accused
  may demand the ordeal ONLY where the conviction carries a
  death sentence, and winning COMMUTES to life imprisonment —
  never acquittal, never freedom; losing executes the death
  sentence. Written into §J14.2's Fascist row, §J14.6's
  state-security exception, and §J14.7 (the refusal ground is
  struck).
- **QJ7: THE YIELD RULE (§J14.10) — may citizen champions die
  in capital trials (Reading B, the shipped default), or is
  the ordeal yield-always at every class (Reading A)?**
  **RESOLVED (R44, Tyler 2026-11-27): Reading B stands.**
  Citizens CAN die in capital trials; a death bout requires
  FRESH capital-aware consent — a champion's standing consent
  never covers a death bout. No design change.
- QJ8: The Director line (§J14.9) — scheduling a citizen-
  originated bout as administration vs. any machine proximity
  to an ordeal being too much. (Default: scheduling allowed,
  originating/judging never.)
  **RESOLVED (R45, Tyler 2026-11-27): scheduling YES — and
  more.** A Director may schedule citizen-demanded bouts
  (administration only, as drafted). Additionally, NPC citizen
  judicial officers may JUDGE and preside when no human
  authority is present: the precedence is human authority →
  NPC judge → Director fallback, written into §J14.9. The
  Director's MACHINE-SENTENCED path remains the last resort,
  for cases with neither a human nor an NPC judge available.
- QJ9: Mercenary champions — a §29 band member hired as a
  champion under contract: allowed wherever the article
  permits? (Default: yes, contract law binds, one side only.)
  **RESOLVED (R46, Tyler 2026-11-27): yes — one side only.**
  A band's blade may champion a party; the same band may never
  stand on both sides of one bout. No design change.
- QJ10: Technocracy civil limb — empirical-contest framing
  for civil disputes, or a clean total ban? (Default: total
  ban; the civil limb is specced but defaulted off.)
  **RESOLVED (R47, Tyler 2026-11-27): total ban, full stop.**
  Tyler: "Technocracy doesnt get duels." No duels at all —
  civil or criminal, no limb, no exception; §J14.2's row is
  written so. (His earlier ambiguous phrasing is superseded by
  this ruling and is not preserved as an open reading.)

## J15. The warrant seam — cross-server warrants & bounties (Wave 2, Brief 3 — built 1.1.10)

The seam's design contract is §7 of the Letters cross-server brief (`~/workspace/argutus-letters/CROSS-SERVER-DESIGN.md`, §L17; JC-12/JC-13 decided there). **1.1.10 changes this seam and NOTHING else** — every other Justice behavior is 1.1.9's. The spine is the same Shard-and-Refresh as §L17: one file per record by UUID in the shared root both servers bind-mount, load-fresh-on-read, atomic temp+rename writes, revision-checked mutation under a per-record lock (30s stale steal), directory-scan enumeration (no index file).

- **What crosses (JC-12).** ONLY the warrant. A warrant is a STATE of an offense record in ≤1.1.9; §J15 gives it a shared record of its own — `WarrantRec` in `warrants/<recordUuid>.yml` under the same shared root as Letters — sharded **at ISSUE** (recordOffense auto-issue, `issueWarrant`, cold-case promotion, and escape postings, whose records carry `escapeCustodyId`). Everything before a warrant (OPEN offenses: evidence, cold cases, investigations) and everything after custody (cases, sentences, prisons, custody itself) stays per-server.
- **Single home (§7.1, pin 16).** From the moment a warrant issues, `status` and `bounty` live in the WarrantRec and nowhere else: the issuing server's `OffenseRec` keeps its evidence/case data, gains `offenseUuid` (additive, absent-safe), and its status/bounty fields freeze as a historical snapshot that NO judgment reads after issue. `hasWarrant`, the bounty board (GUI + text, via transient `sharedView` renders of foreign warrants — never persisted), and arrest all judge the fresh WarrantRec.
- **The claim (§7.2).** A warrant issued on one server settles on the other: the claiming server judges with the shipped pure functions fed from the shared record (`WarrantRules.claimActionable` over `JusticeMath.arrestActionable`; `JusticeMath.bountyPayout` full-alive / half-dead, unchanged), lands ONE revision-checked settlement write (status WARRANT → ARRESTED or SETTLED-DEAD, bounty → 0, `settledBy`/`settledServer`/`settledMillis`/`settledAlive` stamped), and only then pays — from the jurisdiction faction's treasury through the shipped `payFromTreasury` path into the already-shared wallet. The both-claim race pays exactly once in total; the loser reads the winner's `settledBy`/`settledServer` and pays nothing. Custody follows the act locally on the claiming server (§7.2 step 5). Treasury shortfall stays the shipped "pays what it holds" fact and never leaves a warrant half-open.
- **Revocation & expiry (§7.1, JC-13).** VOID is the owner's structural write (pardon, amnesty and wrongful-conviction answers route through `voidSharedWarrant`); a void is visible to the far server at its next fresh read — no propagation delay exists to design. There is NO warrant TTL, as today; the `EXPIRED-RESERVED` status exists in the enum and is unreachable (no transition produces it).
- **APIs (§7.3).** Shipped reflective signatures unchanged; `hasWarrant(offenderKey)` now answers from the fresh shared scan (either server's warrants; false the moment the last settles). `custodyStatusOf`/`isImprisoned` stay LOCAL by physical design. `recordOffense`/`docketExternalCase` unchanged. Internal fresh read: `JusticeManager.warrantRecord(offenseUuid)`; additive sibling read `warrantStatusOf(offenseUuid)`.
- **Failure (§9.6, JC-14).** Enabled-but-unreachable ⇒ warrant issues REFUSE honestly (recordOffense keeps the offense OPEN, `issueWarrant` and cold-case promotion revert) and no shadow warrant is ever written; arrests on sharded warrants refuse rather than judge from the snapshot.
- **Migration (§8.5).** `store/JusticeMigration` (pure) + `store/JusticeMigrationTool` (offline main; built, NOT run on live data): dated backups first, only WARRANT offenses shard (offenseUuid + WarrantRec minted, figures verbatim, escape warrants linked by custody id), OPEN offenses untouched, same-offender warrants never deduped, count proof printed, MIGRATED-JUSTICE marker stamped last, re-run refused.
- **Config (§11, all new).** `justice.cross-server.enabled` (true), `shared-dir` ("" — the SAME root as Letters'), `server-id` ("" — must equal the Letters value on the same server), `lock-stale-seconds` (30). `enabled: false` ⇒ 1.1.9 behavior, stores untouched (pin 24). `/justice admin status` gains the shared-mode / shared-warrant / quarantine readout.
- **Tests.** Brief §12 pins 16–21 + the Justice halves of 22–24 + the §8.5 merge proof live in `store/CrossServerJusticeTest` (10 tests); Letters carries pins 1–15 + its halves (§L17).

### §J15 fix addendum (2026-11-30, fresh-audit fix wave — version stays 1.1.10 / 1.1.10-hybrid1)

Fixes from the 2026-11-30 fresh audit of 1.1.10 (`~/workspace/cross3-audit-20261130.md`: Justice SHIP, smalls only). SEAM-ONLY scope preserved: edits are confined to the seam classes (`JusticeManager`'s seam methods + its two pardon/amnesty caller sites, `WarrantRules`, `ShardFiles`) and the migration tool; every non-warrant class is untouched. New pins 26–29 in `store/CrossServerJusticeTest` (118 → 122 per variant).

- **J-2 — pardon/amnesty VOID was silently skipped when the seam was down.** Fixed: `voidSharedWarrant` now returns whether the void happened; when the seam is down (`WarrantRules.voidRefusal` non-empty) it logs the refusal at WARNING and returns false, and the callers report it — `pardonCustody` appends a WARNING to its reply and ledgers `PARDON_VOID_FAILED`; `amnesty` counts failed voids, ledgers `AMNESTY_VOID_FAILED`, and appends the count as a WARNING to its reply. A failed void is never silent: the warrant still stands cross-server and the pardon/amnesty path says so. Pin 26: the refusal matrix, plus the standing warrant remaining WARRANT and claimable on the far server while the refusal stands.
- **J-3 — re-issue did not refresh an already-sharded warrant's bounty.** Fixed: `shardWarrant`'s already-sharded branch now refreshes the standing record's `bounty`/`warrantAtMillis` through the revision-checked seam write (`mutateWarrant` over the new pure mutator `WarrantRules.refreshStanding`) whenever the local figures differ; a settled/voided record has nothing standing to refresh and is left alone. Pin 27: re-issued bounty reads fresh on the far server and is the figure a claim pays from; a settled record refuses the refresh.
- **J-4 — the Justice migration tool wrote both `justice.yml` backups during `--dry-run`** (twin of Letters L-6). Fixed the same way: `--dry-run` writes NOTHING — the merge and its report run read-only, and the backup step now sits after the dry-run return, still before any install write on a real run. Pin 28: dry-run leaves both data dirs byte-for-byte untouched and creates no shared root.
- **J-5 — `ShardFiles.tryLock` was non-atomic** (twin of Letters L-2). HARDENED (localised, so made not deferred), identically to Letters: the claim is `Files.createDirectory` (atomic create-if-absent), the stale steal is atomic the same way, and a lock directory with no readable lock file is aged by its own mtime — a fresh bare directory is held, never stealable. The claim mutator's fresh-state refusal (`applyClaim` on a settled record) remains as the second line. Pin 29: 16 concurrent racers ⇒ exactly one holder; fresh bare dir not stolen; aged bare dir stolen.
- **J-1 (from the audit) — `hasWarrant` returns false when the seam is enabled-but-down.** Accepted as built in the audit and unchanged here: false is the honest answer the boolean signature admits, and no legal or money effect fires off it (arrest/death paths refuse independently when the seam is down). Named here so it stays a decision on record.

## J16. The law-read seam — published read-only enacted-law API (built 1.1.11)

Sorcery's §6.2 articles Forbidden Working and Harboring a Corrupted Church are acts "in a jurisdiction that has enacted the article" — firing them needs a faction's ENACTED LAW, and until 1.1.11 no plugin published a read for it (Sorcery SPEC §S7.4: the articles sat coded in OffenseLogic, unfired). Enacted law lives HERE, not in Factions: the per-faction law code is `LawCodeRec` (its `faction` + `articles` map), stored in `JusticeData.lawCodes` ("Justice owns law codes"), seeded/customized through `JusticeManager.lawCodeOf` / `setArticle` (§J2 machinery: enactment delay, no retroactivity). Factions holds constitutions/government and cross-server ownership (`UnitaryLaw`), no articles. §J16 is a READ-ONLY seam over that code — additive only, no existing law mechanic changes, and a read never creates a code, seeds defaults, or saves.

- **The verdict class.** `logic/LawRead` (pure, sibling to `LawMath`): verdicts over a `LawCodeRec`. An article reads ENACTED only when the code exists, is NOT `lawPending` (§J1: nothing is prosecuted under a default code the leader has not reviewed), the article is present and enabled, and it is in force at the queried moment (`JusticeMath.lawAppliesToOffense(article.enactedAtMillis, atMillis)` — §J2's enactment delay and no-retroactivity, read as law).
- **The two Sorcery articles.** Blanket Forbidden Working is the offense id `forbidden-working`; a family-specific ban is `forbidden-working:<family>` (Sorcery SpellBook family names, normalized lower-case like every offense id). Harboring's ban is `harboring-corrupted-church`. These ids are read straight from the article map; §J16 deliberately does NOT add them to the `LawMath.OFFENSES` catalogue — the enactment surface (catalogue, GUI, config defaults) is unchanged 1.1.10 law, so today no faction carries either article and every §J16 Sorcery query honestly reads false until a later phase gives the articles an enactment path (the Faith-stance precedent in Sorcery §S7.3: seam first, enactment later).
- **Published surface (reflective, house style — String/UUID/boolean on `ArgutusJustice`).** `lawArticleEnacted(String factionUuid, String offenseId)` — generic enacted-and-in-force read for any article id. `forbiddenWorkingEnacted(String factionUuid, String spellFamily)` — blanket OR family-specific ban in force (null/blank family = blanket only); Sorcery fires Forbidden Working when this is true for the cast spell's family in the territory faction. `corruptedChurchesBanned(String factionUuid)` — the boolean `OffenseLogic.isHarboring(shrineCorruption, …)` takes. `bannedSpellFamilies(String factionUuid)` — comma-joined sorted family names from enacted family articles, `""` when none; the blanket article is never listed (it is not a family). All four null-guard and return false/`""` on a bad UUID or absent plugin state. Manager twins on `JusticeManager` (`lawArticleEnacted` / `lawArticleEnactedAt` / `forbidsWorking` / `bansCorruptedChurches` / `bannedSpellFamilies`, UUID-keyed) read via the stored-code lookup — never the get-or-create `lawCodeOf`. (1.1.12/§J17: that lookup is `storedCode`, fresh from the faction's shared law shard; the verdict law above is unchanged.)
- **Tests.** `logic/LawReadTest` (9 tests): null/absent code, enabled-in-force, disabled/unknown, enactment-delay + no-retroactivity boundary, lawPending prosecutes nothing, blanket bans every family, family article bans only its family, sorted family set skipping malformed keys, and reads-never-mutate.

## J17. Law-code shards — the registry-shard conversion (built 1.1.12)

Until 1.1.12 the law codes lived in the local `justice.yml` (`lawCodes` list), per server — and the two servers' codes had DIVERGED: hybrid held the codes for factions 62a99fa1… and a0b08600… (incl. the heresy + apostasy articles), vanilla only d9787768… (Argutus), so `/justice law code` showed nothing for a faction on the server that didn't hold its code. §J17 moves law codes onto the §J15 shard pattern, next to the warrants that already cross. Facilities, custody, cases, offenses, petitions, oaths, contracts, bouts, champions, the ledgers and the seq counters STAY local in `justice.yml` — shards carry their own `revision`, and no seq counter is synced.

- **Layout.** One shard per faction: `<factionUuid>.yml` in the shared law directory, holding the faction's FULL `LawCodeRec` (faction, `lawPending`, `privatePrisonBan`, the §J14 combat-article fields, and the whole articles map) plus the shard fields `revision` (starts 1, +1 per write), `writer` (the writing server's id) and `updatedAtMillis` (last-amended stamp). Locks live under `locks/<factionUuid>.lock/` (the §J15 per-record lock, 30s stale steal, JC-10 discipline). Shard files are FLAT typed key=value lines (the §J15 `ShardCodec`): the articles map flattens to an `articleIds` list plus one `article.<id>.*` triple per article — no Bukkit YAML on the read path, a torn or foreign file fails decode and is quarantined (`.corrupt`), never half-read. The previous shard survives each overwrite as `<file>.bak`.
- **Addressing.** New config `laws.shared-dir` (default `"shared/justice-laws"`), resolved the FAITH-REGISTRY way (§F15): a relative path resolves against the server data root (the plugin data folder's grandparent), so the default is `/data/shared/justice-laws` in the containers — the same shared volume the §J15 warrant root bind-mounts from; an absolute path is honored as-is. The shard MECHANICS are §J15's (`ShardFiles`/`ShardCodec`, fresh loads, directory-scan enumeration, per-record lock); only the addressing follows Faith, because law codes must resolve even where the Letters-root warrant config (`justice.cross-server.shared-dir`) is unset. The writer stamp reuses `justice.cross-server.server-id` (`local` when unset).
- **Reads.** Every law read goes through the shards: `JusticeManager.storedCode(faction)` fresh-loads the shard on each read (the other server's amendment is visible on the next read; there is no boot-cache staleness) and refreshes the in-memory cache (`JusticeData.lawCodes` is a CACHE of the shard picture once shards are up, nothing more). The get-or-create `lawCodeOf` seeds a NEW code INTO its shard (rev 1, under the faction lock — if the other server seeded first, its shard wins and the local seed is discarded). `/justice law code`, the GUI law page, `recordOffense`, sentencing severity and the §J16 LawRead verdicts (via the manager twins) ALL read `storedCode` — no consumer reads the local section after migration; §J16's read-only law is unchanged (a read never creates a code).
- **Writes — revision-checked merge-on-write.** Every amendment (enact/repeal via `setArticle`, the §J14 combat article, the constitution-forbids record, the private-prison ban) goes through `SharedLawCodes.mutateCode`: take the per-faction lock, re-read fresh, check the judged revision on the first attempt, apply the mutation to the FRESH record, stamp `revision+1` / `writer` / `updatedAtMillis`, write temp-file + atomic rename (`.bak` of the previous shard kept). Two live servers amending DIFFERENT articles of the same code merge — neither update is lost; a same-field race resolves last-writer-wins under the lock, by rule. A mutator refusal writes nothing and bumps nothing.
- **One-time migration (in code, idempotent, at first enable with shards up).** (a) FIRST, `justice.yml` is copied to `justice.yml.bak-<yyyyMMdd-HHmmss>-preshard` — a failed backup ABORTS the migration (never move the only copy without the safety copy). (b) Per local faction code, decided by the pure `store/LawShardMigration`: no shard → write the local code at rev 1; shard exists and is IDENTICAL in content (every law-bearing field; revision/writer/stamp are not content) → no-op; shard exists and DIFFERS → the record with the later last-amended stamp wins (`LawCodeRec.lastAmendedMillis`: the recorded `updatedAtMillis`, else the latest article/combat enactment stamp the record carries), a tie or a stamp-less local record keeps the EXISTING SHARD, and a local win is written at `shard.revision + 1`. Every conflict is logged with BOTH versions' identifying summaries (faction, article count, article ids, last-amended, revision). (c) The local `lawCodes` section is then written EMPTY on every subsequent save and the persistent marker `lawShardsMigrated: true` is set in `justice.yml`; every decision (backup, per-faction outcome, completion) is appended to `law-migration-report.txt` in the plugin data dir AND logged to the server log. A second boot sees the marker and does nothing. If a shard write fails mid-migration the marker is NOT set, local codes are kept, and the migration retries next boot. The live sets at build time are DISJOINT (hybrid: 62a99fa1…, a0b08600…; vanilla: d9787768…), so the expected live outcome is a clean three-faction union, zero conflicts.
- **Degraded mode.** If the shared law dir is unreachable at enable, Justice runs LOCAL-only for that boot (pre-1.1.12 behavior — codes seed/mutate in `justice.yml`), logs the degradation at WARNING, and the migration retries on the next boot; nothing is marked migrated and no shard is half-written. `/justice admin status` gains the §J17 readout (lawShards UP/DOWN-LOCAL, migrated flag, shard count, quarantines).
- **Tests.** `store/LawShardStoreTest` (8 per variant): full-record shard round-trip, the disjoint three-faction union migration, identical-shard no-op, conflict rule both ways (later-amended local wins at shard rev+1; older/tied local keeps the shard), marker idempotency, revision bump + cross-server merge-on-write (stale-judged amendment merges onto fresh; refusal bumps nothing), and LawRead judging a fresh-loaded SHARDED code (Sorcery articles in force, no retroactivity, absent shard reads nothing).

### §J17.1 fix addendum (2026-12-06, 1.1.13) — null-safe law-shard init: degrade, never disable

1.1.12 crashed on enable against the LIVE vanilla server: `initLawShards` resolved the relative default via `dataFolder.toPath().getParent().getParent().resolve(dir)` — but Paper hands plugins a RELATIVE data folder (`plugins/ArgutusJustice`, two name elements), whose grandparent is null, so the chain NPE'd and the plugin disabled itself. The live config (Dec 2 era) has no `laws:` section, so the relative default always took that branch. The §J17 suite missed it because it only fed `SharedLawCodes` absolute `@TempDir` roots — the resolution lived untested inside the Bukkit manager. 1.1.13: the resolution moves to the pure, unit-tested `store/LawShardPaths.resolveLawDir` (absolutize the data folder FIRST, then walk parents null-safely; missing/blank config → default; absolute values honored as-is), and the whole shard boot runs behind guards (`LawShardPaths.open` never throws; migration/refresh wrapped in the manager) — ANY shard failure now degrades to local-only law codes with a loud WARNING and Justice still enables, exactly the §J17 degraded mode 1.1.12 promised.

## J18. Enactment paths for the §J16 articles (built 1.1.14)

§J16 published the read seam and deliberately left the two Sorcery articles with no enactment path: the ids were not in the `LawMath.OFFENSES` catalogue, so `JusticeManager.setArticle` refused them as unknown offenses and every §J16 query honestly read false. §J18 closes that gap, ADDITIVE ONLY:

- **Catalogue.** `forbidden-working` and `harboring-corrupted-church` join `LawMath.OFFENSES`, after the arrest/escape interlocks and before the status offenses (which stay last). They are PLAIN articles: not status offenses, no government gate — `articleGateReason` reads "" for them, so any government's leader may enact or repeal them. They appear in the GUI Law Code page and `/justice law list` like every other article. They are NOT added to any government default code (`laws.defaults` unchanged): existing codes gain nothing until their leader enacts an article, and every pre-existing article's effect, band and stamp is untouched.
- **Family form.** A family-specific ban (`forbidden-working:<family>`, the shape `LawRead.FORBIDDEN_FAMILY_PREFIX` reads) cannot sit in the catalogue — the family set is open (Sorcery's SpellBook names them). `LawMath.enactable(id)` is the enactment predicate `setArticle` now checks: catalogue membership, OR the family prefix plus a well-formed family slug (`[a-z0-9]+(-[a-z0-9]+)*` after normalization). Malformed family ids are refused as unknown offenses and create nothing. Leaders enact a family ban via `/justice law enable forbidden-working:<family>` (the GUI carries the two base articles; the open family set is command-only).
- **One flow.** The new articles enact through the SAME §J2 flow as every article: leader-gated command/GUI → `setArticle` → constitutional gate (none for these) → enactment delay (24h, 12h Fascist/Junta) stamped as `enactedAtMillis = now + delay` → `lawPending` settled → ledger/annals → shard persist. The mutation half of `setArticle` is extracted verbatim into the pure `LawMath.applyArticleChange` so the manager and the tests walk the one path. Repeal is the same path with the article disabled. `LawMath.label` renders the family form ("Forbidden Working: Combat"); all pre-existing labels are unchanged.
- **Reads unchanged.** §J16 verdict law is untouched (code exists + not lawPending + article enabled + in force at the act's time; a read still creates no code). §J17 shard behavior is untouched — enacted articles persist as ordinary article-map entries in the faction's law shard, so pre-1.1.14 shards load unchanged and a 1.1.14 enactment is just a new key in the map.

## Changelog

### 1.1.14 (2026-12-06) — §J18: enactment paths for the §J16 Sorcery articles (both variants: 1.1.14 / 1.1.14-hybrid1)

- Additive ONLY: `forbidden-working` and `harboring-corrupted-church` join the offence catalogue and a family-parameterized `forbidden-working:<family>` form becomes enactable via the new `LawMath.enactable` predicate; all three enact/repeal through the unchanged §J2 `setArticle` flow (gate, enactment delay, lawPending settlement, ledger, shard persist — the mutation extracted verbatim as pure `LawMath.applyArticleChange`). No default code gains either article, no existing article changes effect, §J16 read semantics and §J17 shards unchanged, no locked number changes. Tests: 147 → 154 per variant (+7 `LawEnactmentTest`: enact-through-the-path pins for the blanket article → `LawRead.forbiddenWorkingEnacted`, for harboring → `corruptedChurchesBanned`, and for a family article → `forbidsWorking`/`bannedSpellFamilies`; repeal through the same path; malformed-id refusal changing nothing; the additive-only pin — exact 18-id catalogue, unchanged default-code counts 12/14/13/12, pre-existing article behavior identical), green on both variants.

### 1.1.13 (2026-12-06) — §J17.1 hotfix: null-safe law-shard init (both variants: 1.1.13 / 1.1.13-hybrid1)

- HOTFIX for the 1.1.12 live enable crash (NPE at `JusticeManager.initLawShards`, plugin disabled itself on the vanilla server). Root cause: relative data-folder path shape (see §J17.1 above). Fix: new pure `store/LawShardPaths` (null-safe resolution for every config state — missing section, missing key, blank, relative, absolute — plus a never-throwing guarded `open`), and the manager's migration/refresh wrapped so any exception degrades to local-only instead of killing enable. No law mechanic, number, surface or persisted key changes. Tests: 139 → 147 per variant (+8 `LawShardPathsTest`: the live-shape reproduction, default/relative/absolute resolution, short/null data folders, degrade-don't-die on unreachable and invalid paths, happy-path boot), green on both variants.

### 1.1.12 (2026-12-06) — §J17: law codes move to shared shards (both variants: 1.1.12 / 1.1.12-hybrid1)

- Law codes leave the local `justice.yml` for per-faction shared shards (`laws.shared-dir`, default `"shared/justice-laws"` → `/data/shared/justice-laws`), on the §J15 spine: fresh reads, revision-checked merge-on-write under the per-faction lock, `.bak` fallback, quarantine on parse failure. All law reads/writes — enact/amend/repeal, the §J14 combat article, `/justice law code`, and the §J16 LawRead consumers (Sorcery Forbidden Working / Harboring) — go through the shards; facilities/custody/cases and the seq counters stay local. One-time in-code migration at first enable (pre-shard backup, per-faction rules, report file + log, `lawShardsMigrated` marker, idempotent). `LawCodeRec` gains `revision`/`writer`/`updatedAtMillis` (additive, absent-safe). Tests: 131 → 139 per variant (+8 `LawShardStoreTest`), green on both variants.

### 1.1.11 (2026-12-06) — §J16: the read-only law-read seam for Sorcery (both variants: 1.1.11 / 1.1.11-hybrid1)

- Additive ONLY: new pure `logic/LawRead`, read-only `JusticeManager` law reads over the STORED code (no get-or-create, no save), and four house-style reflective reads on `ArgutusJustice` (`lawArticleEnacted`, `forbiddenWorkingEnacted`, `corruptedChurchesBanned`, `bannedSpellFamilies`) so ArgutusSorcery can fire its §6.2 Forbidden Working and Harboring a Corrupted Church articles. No existing law mechanic, number, surface or persisted key changes; the two Sorcery article ids are NOT added to the offence catalogue (see §J16). Tests: +9 per variant (`LawReadTest`), green on both variants (exact counts in the build report).

### 1.1.10 (2026-11-30) — Wave 2 Brief 3: the §J15 warrant seam (both variants: 1.1.10 / 1.1.10-hybrid1)

- The §7 seam ONLY (see §J15 above): WarrantRec shared record sharded at issue, cross-server claim settlement under revision check, `hasWarrant` fresh-shared, §8.5 offline merge tooling (built, not run). No other Justice behavior moves; no locked number changes (warrant threshold 50, bounty bands, full/half payout law all untouched). Tests: 108 → 118 per variant (+10 CrossServerJusticeTest pins), green on both variants.


### 1.1.9 (2026-11-29) — code-quality pass (both variants: 1.1.9 / 1.1.9-hybrid1)

Tyler's order: "optimize the code and make it legible for agents and humans." Behaviour-preserving ONLY — no rule, number, surface, command, permission, config key or persisted key changes. The standing invariants are untouched in place: `sentence()` still refuses FINAL cases in the manager before any charge math, and `recordOathBreak`'s counterparty authority gate still sits in the manager on the pure `PrisonMath.oathBreakRecordable` read.

**Optimized (complexity-level — rescan→snapshot shape changes; no microbenchmark figures were taken for this plugin):**
- **Custody grouping.** New `JusticeData.custodyByFacility()` — one pass over the custody list grouping records by facility (per-group order = custody-list order; equivalence with the old per-facility scan pinned by the new `JusticeDataLookupTest`, including the null-facility edge). The prison panels (`JusticeHub.openPrisons`, the custody assign rows) and `/justice prison` read that grouping instead of rescanning per row. The daily passes take ONE private HELD-only snapshot (`heldByFacility()`) before their loops: `dailyFacilities` was O(facilities × custody) per day via a `heldIn` rescan per facility, `dailyContracts` was O(contracts × facilities × custody); both are now O(custody) once plus O(1) lookups. `processEscape`'s `heldIn` call deliberately stays a live rescan — `dailyCustody` mutates statuses as it goes and a later escape in the same facility must see the current HELD count (order-dependent semantics; a snapshot would change behaviour).
- **NPCs import dedupe.** `importNpcsRecords` (every daily cycle) judged each imported prisoner/crime record against `data.importedKeys` with `List.contains` — O(records × keys) over a list that only ever grows. The pass now judges against a `HashSet` snapshot taken at pass start; the persisted list stays append-only and order-preserved, and every add lands in both, so the verdicts are identical.
- **Hub render.** `JusticeHub.openHub` scanned the faction's offense list twice for its two header counts; it scans once now.

**Removed (dead code — grep proof: zero callers in this repo's main+test sources AND zero callers anywhere in the Argutus workspace; other plugins' own same-named hook classes are not callers of these):**
- `FaithHook`: the `majorityFaithOf`, `religionName` and `censurePressure` wrappers, and the entire temple-registry read (`templesOfFaction`, `templeClaimKeysOfFaction`, `holySites`, the `HolySite`/`TempleRaw` records, `allTemplesRaw`, the locRef claim-key helper) whose only consumers were those dead wrappers. The hook now resolves exactly the API it calls (`stateFaithOf`; the tenet probes stay — `tenetsOf` is live). Side benefit: `resolve()` previously hard-failed the whole Faith hook if any of the three removed API methods was missing from the installed Faith build; that failure mode is gone. The registry block was best-effort inside `resolve()`, so its removal cannot change the connect verdict.
- `NpcsHook`: `citizenExists` and `atrocity()` (plus the orphaned `townAtrocity` field probe in `ensureTownFields`).
- `FactionsHook`: `isAtWar` (the live read is `atWarBetween`) and `transfer` (Justice moves treasury money through `treasuryWithdraw`/`treasuryDeposit` directly).
- `JusticeManager.demandCombat` — a one-line pre-§J14 fossil delegating to `lodgeCombatDemand`; its §J4 note moved onto `lodgeCombatDemand` itself.

**Legibility:**
- §-traceability completed where it was missing or stale: `PrisonMath`'s header named a bare "§28.4 addendum" — it now names §J6/§J13; `DayMath` names §J13, `FlowMath` names §J9 + the INTERFACE LAW, `HookRetryMath` names §J1. (`JusticeManager`'s header already carried the full §J1–§J14 map.)
- `ARCHITECTURE.md` added at the repo root: entry points, manager map, seams, where state lives.

**Deliberately left alone:**
- `kinPairs()`/`honorClasses()` rebuild from config per call, but they are called per demand/nomination/schedule, never in a loop — caching would change config-reload semantics for no measured win.
- `custodyForCase`'s two-pass scan — per-case interactive frequency only.
- The documented plugin-class API and the manager's hook-accessor row — published seams; uniformity is the legibility.
- No class splits: `JusticeManager` is one job (the stateful core) with its §-map in the header; the pure logic already lives in `logic/`.

**Tests:** 106/106 per variant before; 108/108 per variant after (the two new `JusticeDataLookupTest` pins). No existing test touched.

### 1.1.8 (2026-11-29) — shipped-code audit fix (both variants: 1.1.8 / 1.1.8-hybrid1)

Fixes from the full audit of the SHIPPED flow-train code (`~/workspace/flowtrain-audit-20261129.md`, Justice part: all 12 prior findings re-verified CLOSED, 1 LARGE + 2 SMALL new — Tyler ruled B: fix all 40 across the suite). No mechanic, price, or locked number changed; the one new number is the session-state lifetime, config-shaped (`flow.capture-ttl-seconds` / `flow.arm-ttl-seconds`, both default 120).

- **NEW-1 (LARGE) — `recordOathBreak` carries its authority gate in the manager:** the §J6 oath-break recording checked only that an oath existed and stood unbroken — any player, on either leg, could brand any oath-holder an oath-breaker, permanently discounting their petitions (`PrisonMath.petitionCredibility`) and posting the dishonor to the annals. **NAMED CHOICE — the counterparty rule:** a parole oath is sworn TO its captor faction (the prisoner's release was bought with terms sworn to the holder), so the break may be ledgered only by an authority OF THE CAPTOR FACTION — `isAuthority` (leader, or officer rank ≥ 2) of `OathRec.captorFaction`, the same holder-side authority that gates the custody acts (`assignCustody` / `releaseCustody`) on the very record the oath came from. Rejected readings: leader-only (officers run prisons day-to-day; every sibling custody act accepts authority) and any-authority-anywhere (a foreign officer branding another faction's parolee keeps the griefing shape). The decision is one pure predicate — `PrisonMath.oathBreakRecordable(exists, alreadyBroken, captorAuthority)` — consulted by the manager after the lookup, so the GUI capture and `/justice oath break` inherit the same refusal ("Only an authority of <captor> — the faction this oath was sworn to — may record its breaking"). No legitimate caller is lost: the only two callers are the two attestation surfaces, and there is no system/internal recorder. The Records button's lore now states the rule at the point of action.
- **NEW-2 (SMALL) — chat captures and two-click arms expire, and nothing armed survives a relog:** the plugin had no `PlayerQuitEvent` handler and no capture or arm carried a timestamp, so a capture armed in one sitting silently ate the player's first chat message after relog, and arms lived forever. The shared discipline now applies on both legs: every capture is stamped (`pendingInputAt`) and lives only inside `flow.capture-ttl-seconds` — `onChat` judges expiry FIRST via the pure `FlowMath.stateLive`, and a lapsed capture consumes nothing (the event is left alone, the message posts as ordinary chat, and the player is told the window had closed); `beginCapture` stamps and its prompt names the window ("[120s — 'cancel' stops it; unanswered, it lapses]"). Two-click arms move from a bare key set to a stamp map (`FlowMath.armClickAt` / `isArmedAt`): a second click inside `flow.arm-ttl-seconds` fires; a second click after the window RE-ARMS and never executes; every arm message and the Execute button's lore carry the window. The Execute arm gets the same treatment on all three of its surfaces (GUI custody panel + click, and the text leg, whose `executeArmed` gains a stamp map and the window wording). Quit handlers on the hub (all session maps) and on the command (registered as a Listener; its Execute arm) clear everything — nothing armed survives a relog, on either leg.
- **NEW-3 (SMALL) — the Case panel's review buttons render only when the manager would act:** `openCase` rendered Uphold/Reduce/Void on authority + review-state alone, while `reviewCase` additionally refuses when the faction's constitution grants no court-review power (`constitutionCourtReviewPower`) — a render gate wider than the act gate (the S2 species). The render now reads the one pure gate, `FlowMath.reviewRenderable(authority, awaitingReview, constitutionReviewPower)`; where the power is absent the slot carries a BARRIER explainer ("Review — no court-review power", naming the faction and the standing sentence) instead of three dead buttons. The manager's honest refusal stays as backstop behind the click handler.

Tests: 102 → 106 per variant (new pins: `FlowMathTest` — the liveness window incl. the boundary and the unstamped state, the expiring arm firing inside its window and re-arming after it, the review render truth table; `PrisonMathTest` — the oath-break recordability truth table), green on both variants. The manager gate, capture expiry, quit clearing and render dispositions live in Bukkit-bound code and are pinned by construction — both legs funnel through the same pure predicates and the single `recordOathBreak` — as in 1.1.2–1.1.7.

### 1.1.7 (2026-11-29) — GUI-flow re-audit tail fix (both variants: 1.1.7 / 1.1.7-hybrid1)

Fixes from the GUI-flow RE-AUDIT of the 1.1.6 tree (`~/workspace/gui-flow-reaudit-20261129.md`, Justice part: all 10 original findings CLOSED, 2 NEW SMALL — Tyler ruled A: fix the tail, then ship). No mechanic, price, or locked number changed.

- **NEW-1 — a FINAL case can no longer be sentenced twice (money/safety):** the S2 fix widened the Sentence… render gate to the manager's conviction test (HUMAN_TRIED, or a GUILTY verdict on record), but a landed sentence sets `state = FINAL` and leaves `verdict = "GUILTY"` untouched, and `sentence()` had no decided-case guard — so a FINAL, already-sentenced case re-rendered the button, and the arm's second click landed a second sentence (the fine charged again, the term re-imposed). The decidedness rule now lives once in pure logic — `FlowMath.caseDecided` / `FlowMath.sentenceable` — and both readers use it: `JusticeManager.sentence` refuses a FINAL case immediately after the authority gate ("already FINAL — a decided case cannot be sentenced again"), so the text leg, the GUI midpoint path and the exact-numbers capture all inherit the refusal before any effect runs; and the case panel renders Sentence… only when `sentenceable` holds, carrying a BARRIER info item on a decided case ("Sentence — case decided", naming the sentence already imposed). The sentence panel's header likewise names FINAL. The Director's machine sentences and the sealed-verdict applications ride `applySentence` directly, not `sentence()`, and are untouched — a machine sentence stays provisional and reviewable exactly as before.
- **NEW-2 — the Case panel's Back follows the panel that opened it:** `parentAction("CASE", …)` returned the Docket unconditionally, so a case opened from **Your Case** (the accused's own rows) or the **Records review queue** backed into the faction Docket — the S1 species one level deeper (S1 recorded one parent per panel type; this records it per entry path, the `civilParentOf` pattern). The three list rows now tag their origin in the action (`case:DOCKET:` / `case:YOURCASE:` / `case:RECORDS:`); the click handler records `FlowMath.caseParentAction(origin)` in `caseParentOf`, and `openCase` backs there, defaulting to the Docket. Plain `case:<id>` reopens (Sentence's Back, the bout panel's Back) leave the recorded parent untouched, so in-panel work never loses the entry path.

Tests: 100 → 102 per variant (new `FlowMathTest` pins: FINAL is decided and un-sentenceable even with the residual GUILTY verdict — the double-fine pin — plus the conviction set HUMAN_TRIED / guilty-verdict / untried / acquitted, and the case-parent mapping for Docket / Your Case / Records / unknown origins), green on both variants. The manager refusal is a one-line `FlowMath.caseDecided` check beside the conviction gate in the single `sentence()` funnel both legs call; the hub dispositions live in Bukkit-bound render/dispatch code and are pinned by construction, as in 1.1.2–1.1.6.

### 1.1.6 (2026-11-29) — GUI-flow fix wave (both variants: 1.1.6 / 1.1.6-hybrid1)

Fixes from the 2026-11-29 GUI-FLOW audit of the shipped 1.1.5 tree (`~/workspace/gui-flow-audit-20261129.md`, Justice part: 1 LARGE + 9 SMALL — Tyler ruled B: fix all 151 across the suite). The lens was flow, not parity: can a player walk the menus sensibly. No mechanic, price, or locked number changed; the manager's rules are untouched except the civil-demand wording (L1). The flow decisions live in a new pure class, `logic/FlowMath`, pinned by `FlowMathTest`.

- **L1 — the civil-arbitration panel is reachable by click:** the CIVIL branch of the bout panel hung only off case panels, and a civil bout has no case, so the consent/result GUI was an orphan and the invited party was told to consent by text command. A new **Civil Arbitration list** (`openCivilBouts`) carries every live civil bout the viewer is a party to or judges — the one rule is `FlowMath.civilBoutVisibleTo` (party, or authority of the arbitrating faction; live CIVIL bouts only) — and its rows open the bout panel. Doors: **Your Case** (slot 21, with a live-count lore line — the invited party's home panel) and the **Court Docket** (slot 47). After a chat-captured demand, the demander now lands on the new bout's own panel (the bout created at/after the capture is found in the ledger; a refused demand creates none and falls back to the Docket). `demandCivilCombat`'s notification and return text now name the GUI path first, text twin second. The `civilresult` handler reopens the bout panel instead of the Docket.
- **S1 — Back goes to the parent panel:** `begin()` no longer hard-wires the hub; each opener records its parent (`FlowMath.parentAction`): Sentence → its Case, Custody → its Facility (Prisons when in transit), Rap Sheet → Records, Offense → Warrants (the Bounty Board for factionless hunters), Case → Docket, Facility/Contracts → Prisons, the bout panel → its Case or the Civil list. Hub children keep the hub. It never stranded anyone before and strands no one now — every parent is itself one click from the hub.
- **S2 — Sentence… tells the truth about the trial:** the button rendered for OPEN/AWAITING_HUMAN cases the manager refuses ("hold the trial first"). It now renders as an action only under the manager's own gate (HUMAN_TRIED, or a GUILTY verdict on record); on an untried case the slot carries a BARRIER info item — "Sentence — hold the trial first" — and the sentence panel's header repeats the signpost when a case does not stand convicted.
- **S3 — Execute's two-click arm is now the plugin-wide confirm discipline:** amnesty, pardon, contract terminate (shift-click), riot suppression by FORCE, and midpoint sentencing (`dosentence` plain click) all arm on the first click and execute on the second, via `FlowMath.armClick` — the Execute pattern generalized, each armed state rendered on its own button/row with escalating lore. NAMED CHOICE: the exact-numbers shift-click sentence path stays single-step — the judge types three explicit numbers into chat, which is itself the deliberate act, as with the exact per-diem contract capture.
- **S4 — petition answers reopen the Custody panel:** `petresp` was the one custody action that left a stale panel (the answered petition still rendered PENDING and clickable). It now reopens the petition's custody panel, like every sibling action.
- **S5 — chat-capture exits lead somewhere:** typing `cancel` in any capture returns the player to the panel that owns the capture (`reopenCaptureParent`: Your Case for bribe/oath/petition, Contracts, Warrants, Docket, Records, the Case for exact sentencing, the bout panel for champion naming) instead of bare chat; a non-numeric bribe amount likewise returns to Your Case.
- **S6 — factionless doors for factionless panels:** the factionless hub gains **Records** and **Bounty Board** doors. Records already rendered for `f == null`; the board is a new panel (`openBountyBoard`) carrying the server-wide warrant rows §J3 pays ANY hunter to deliver on, and `openOffense`'s hunter branch no longer requires a faction (its own-faction branch still does). The `deliver` handler returns a factionless hunter to the board.
- **S7 — the sentence click prints its player minutes:** one helper, `playerTermMinutes`, is read by both the sentence panel's lore (band midpoint in citizen days AND the exact player minutes, printed before the click) and `sentenceAtDefaults` itself — shown term and served term share one source and cannot drift.
- **S8 — dead `combat:` click case deleted:** the handler whose button was removed in an earlier wave is gone; the live doors (`combatdemand:` / `combataccuser:`) are unchanged.
- **S9 — the champion row is an info item for non-authority:** the docket's standing-champion row rendered as a button for players whose only outcome was a refusal. Non-authority now gets the same content as a read-only item (the offense panel's "authority work" pattern); authority keeps the button.

Tests: 94 → 100 per variant (new `FlowMathTest` pins: civil-panel reachability for both parties + stranger/authority/criminal/terminal exclusions, ledger filtering, arm-then-execute-then-rearm, arm-key independence, Back-parent mapping), green on both variants. The remaining dispositions live in Bukkit-bound render/dispatch code and are pinned by construction — the panels render and dispatch the same `FlowMath` rules and manager predicates the tests pin — as in 1.1.2–1.1.5.

### 1.1.5 (2026-11-29) — full-audit parity fix wave (both variants: 1.1.5 / 1.1.5-hybrid1)

Fixes from the 2026-11-29 FULL interface-parity audit of the final shipping tree (`~/workspace/parity-fullaudit-20261129.md`, Justice part: 10 SMALL — Tyler ruled B: fix all 79). Same law as 1.1.2–1.1.4: one rule in the manager, both legs equal. No locked design number or mechanic changed. NAMED CHOICE (FA-J3): the Records ledgers page at 10 entries — the text leg's labeled window — rather than enlarging the text window, so GUI page 1 and `/justice ledger` show the identical latest-10 set and paging walks the rest.

- **FA-J1 — contract list has a text readout:** `/justice contract list` opened the Contracts panel and printed nothing; a text-only leader learned a contract's id only from tab completion, with no terms attached. The text leg now prints the panel's own fields for the faction's contracts (id, company, per-diem, status, since-day, deaths/escapes, corrections bid factor).
- **FA-J2 — facility detail has a text readout:** new `/justice facility detail <id>` (usage, help and completion updated) prints the facility header the GUI detail shows plus its held prisoners — subject name, custody id, kind, captured day, escape attempts, ransom. Text previously printed held counts only; nothing tied a custody id to a facility or a name.
- **FA-J3 — Records ledgers paginate:** the sentence ledger silently stopped at ~17 rows (slots < 27) and the deaths ledger at ~17 (slots < 45), with no pager and no label, while text prints a labeled latest 10. Both ledgers now page over the full record at 10/page, newest first (`RECORDS_SENT` / `RECORDS_DEATHS` pager keys wired into the page dispatch) — no silent cap, and page 1 matches the text window exactly.
- **FA-J4 — prison list field parity:** the text prison list now prints each facility's deaths-in-custody and escapes counts, which the GUI rows have always carried.
- **FA-J5 — `issueWarrant` status guard in the manager:** the manager checked jurisdiction authority and the evidence threshold but never the record's status, so a DOCKETED or CLOSED record flipped back to WARRANT (double prosecution of a docketed offense) — reachable by text, whose completion offered all own-faction records. The manager now refuses non-warrantable states via the new pure predicate `JusticeMath.warrantActionable` (OPEN / WARRANT only — re-issue on a standing warrant still works), and warrant completion offers exactly that predicate's set within the caller's jurisdiction.
- **FA-J6 — plea window in the manager:** `enterPlea` refused only FINAL/ACQUITTED, so text could enter or CHANGE a plea on HUMAN_TRIED, MACHINE_SENTENCED, UNDER_REVIEW and DISMISSED cases. The manager now admits pleas only in the GUI's render set via `JusticeMath.pleaActionable` (OPEN / AWAITING_HUMAN / COMBAT_PENDING); FINAL/ACQUITTED keep their "already decided" refusal.
- **FA-J7 — jury-vote state check in the manager:** `castJuryVote` checked government, membership, accused and double-voting but never the case state, so a juror could record a vote on a decided case and have it land in `juryVotes` post-verdict. The manager now refuses outside the open window via `JusticeMath.juryVoteActionable` (the same set as the plea window — the case panel's shared `open` render flag).
- **FA-J8 — petition-response render follows the manager:** the custody panel rendered accept/refuse only for HOLDER-faction authority, but `respondPetition`'s mayAnswer is channel-based (CAPTOR → holder authority; OWN_FACTION → the subject's home authority; FAITH → any authority). The channel rule is now one manager method, `JusticeManager.mayAnswerPetition`, enforced by `respondPetition` at execution and rendered by in the custody panel — home-faction and faith-channel answerers see actionable rows instead of read-only ones (the PD-3 pattern, applied to petitions).
- **FA-J9 — case-id completion reaches the accused side:** `caseIds` scoped completion to the caller's faction, but the GUI reaches a case where the caller is the accused in a FOREIGN jurisdiction (Your Case → case panel) and `/justice case` prints those ids — completion now adds the caller's own accused cases server-wide. Relatedly, `combat status` and `combat consent` accept bout ids in their parsers (both manager calls resolve either); their completion now offers case + bout ids.
- **FA-J10 — Your Case prints the release date:** the text custody readout now prints "Release at: <date> (offline time counts, §J5)" — or the no-fixed-release line — matching the GUI custody item; it previously printed ransom, served %, credibility and commutation but never the release date.

Tests: 92 → 94 per variant (new pins: `warrantActionableRefusesTerminalRecords`, `pleaAndJuryWindowsMatchTheGuiOpenSet`), green on both variants. FA-J1/J2/J4/J10 live in Bukkit-bound readout code and FA-J3/J8/J9 in render/completion code; they are pinned by construction — the same manager data and, for FA-J8, the same manager predicate both legs call — as in 1.1.2–1.1.4.

### 1.1.4 (2026-11-29) — pre-deploy parity fix wave (both variants: 1.1.4 / 1.1.4-hybrid1)

Fixes from the 2026-11-29 PRE-DEPLOY interface-parity audit (`~/workspace/parity-predeploy-20261129.md`, Justice part: 3 new SMALL — Tyler ruled B: fix all 56). Same law as 1.1.2/1.1.3: one rule in the manager, both legs equal. No locked design number or mechanic changed; the manager's gates did not move at all in this release — all three fixes repair DISCOVERY and RENDER surfaces that lagged the manager's existing rules.

- **PD-1 — bounty-hunter arrest is discoverable from text:** the act was parity-clean (the manager's §J3 rule serves both legs), but a text-only hunter could not learn the record id `/justice arrest` requires — tab completion lumped `warrant`/`arrest` together and scoped both to the caller's own faction, and the `bounty()` readout printed name/offense/jurisdiction/bounty but never the id the GUI panel prints. The readout now carries the record id (with the arrest command spelled out), and completion is split: `warrant` keeps its jurisdiction scoping (the manager's warrant rule is jurisdiction-only), while `arrest` offers exactly the caller's actionable set — every WARRANT record server-wide plus their own jurisdiction's open records when they hold authority there — scoped by the new pure predicate `JusticeMath.arrestActionable`, which states the manager's arrest rule once (warrant ⇒ anyone; no warrant ⇒ jurisdiction authority; DOCKETED/CLOSED ⇒ terminal).
- **PD-2 — filed-petition status has a text twin:** the GUI Your Case panel has always printed the prisoner's own filed petitions with their answers (kind → channel, words, status, paged 4/page from `petitionsFor`); `/justice case` printed offenses, cases and custody only, so a text filer could file a petition but never learn whether it was accepted, refused or still pending. `yourCase()` now prints the same `petitionsFor` rows for the caller's active custody — id, kind → channel, status, offered amount, words — and the help line for `case` says so.
- **PD-3 — custody-assign renders by the manager's predicate:** `assignCustody` admits TWO assigners (holder-faction authority OR the destination facility's operator side — its client faction's authority), and text reached both; the GUI custody panel computed one holder-only `authority` flag and rendered the assign list under it alone, locking the operator-side assigner out of the GUI. The panel now admits each facility when either branch of the manager's own predicate admits the viewer for THAT facility (holder authority + an own/operated facility, or operator authority over the facility's client faction). The manager is untouched — it still refuses everyone else — and holder-side rendering (release/pardon/execute, petition answers) keeps the holder flag, matching their manager rules.

Tests: 91 → 92 per variant (new pin: `arrestActionableMirrorsTheManagerRule` — warrant/authority/terminal matrix incl. the null-status case), green on both variants. PD-2/PD-3 live in Bukkit-bound readout/render code and are pinned by construction — the same manager data (`petitionsFor`) and the same predicate the manager enforces (`isAuthority` over holder and client factions), as in 1.1.2/1.1.3.

### 1.1.3 (2026-11-29) — parity re-audit mop-up (both variants: 1.1.3 / 1.1.3-hybrid1)

Fixes from the 2026-11-29 interface-parity RE-audit (`~/workspace/parity-reaudit-20261129.md`, Justice part: 2 residual originals + 7 new SMALL). Same law as 1.1.2: one rule in the manager, both legs equal. No locked design number or mechanic changed.

- **N1 — the bare §J4 combat path is authority-gated in the manager (the sweep's worst finding):** `resolveCombat`'s no-bout path performed no authority check at all and the text leg called it open — any player could run `/justice combatresult <case> win|lose` on a COMBAT_PENDING case with no bout record and decide it. The bare path now refuses non-authorities of the case's faction with the bout path's own rule (`resolveCombatBout` already checked at the same place); the GUI handler inherits the gate through the same call. (The first audit's "PARITY OK" on this surface was wrong at the manager layer.)
- **N2 — the private-prison ban is leader-gated in the manager:** `setPrivatePrisonBan` took only an actor name and checked nothing; the text leg required leader but the GUI `lawban` handler called the setter bare. The setter now takes the actor and refuses non-leaders of the faction; both callers pass the player.
- **V12 residual — company designate renders for the CEO only:** the Prisons panel's company-designate buttons rendered for any authority while the act requires CEO of a security/corrections company. The manager's CEO scan is now one shared rule (`correctionsCompanyOf` / `isCorrectionsCeo`) that `designateCompanyFacility` acts on and the hub renders by.
- **V13 residual + N3–N7 — the remaining silent windows now page** with the shipped pager pattern (`JusticeMath` paging + hub pager controls): Your Case offenses (9/page) and cases (9/page) and filed petitions (4/page); facility held prisoners (27/page); custody assign-to-facility list (18/page); custody pending petitions (9/page); Records review queue (4/page); Rap Sheet (40/page, reopening on the stored subject + lines). Every one of these panels now windows the same uncapped collection its text twin prints.

Tests: 90 → 91 per variant (new pin: the mop-up page sizes 27/18/9/4/40 tile their collections exactly and stale pages clamp), green on both variants. The N1/N2/V12 gates live in Bukkit-bound manager code, pinned by the shared predicates both legs call (the suite is pure-logic, as in 1.1.2).

### 1.1.2 (2026-11-29) — interface-parity release (both variants: 1.1.2 / 1.1.2-hybrid1)

Fixes from the 2026-11-29 interface-parity audit (`~/workspace/parity-audit-20261129.md`, Justice part V1–V15; Tyler: "check the entire codebase for interface parity" + "Fix them all"). The law: every player-facing function carries a GUI leg, a text leg, and ONE rule in the manager. No locked design number or mechanic changed — fines, bounties, bands, thresholds and money math untouched; what changed is which surfaces may act and what they can see.

- **Gate holes closed in the manager (the stricter leg wins):** V7 — `issueWarrant` now takes the actor and checks JURISDICTION authority (the manager checked nothing; text let any faction's authority warrant any faction's records). V9 — `closeFacility` requires operating-faction authority, the same check `auditFacility`/`suppressRiot` always had (it had none: any player could close any empty facility by text). V11 — `suppressRiot` enforces the suppression floor (`PrisonMath.RIOT_SUPPRESSION_FLOOR` 0.3, one predicate both legs read): the GUI offered suppression only past 0.3 while text could FORCE at 0% pressure and roll prisoner deaths over no riot.
- **V8 — arrest aligned to the single §J3 rule:** the manager's rule is the designed one (an active WARRANT may be delivered by anyone, a non-member of the jurisdiction is paid the bounty; without a warrant, jurisdiction authority only). The text leg's own-faction-authority pre-gate is gone (it blocked the bounty hunter the law pays), and the GUI bounty board gains the paid-delivery panel for foreign warrants (it showed hunt information only).
- **V10 — custody execute is two-step on text too:** `/justice custody execute <id>` arms on first invocation and executes on the second identical one, mirroring the GUI's two-click confirm (manager's leader gate unchanged).
- **Missing legs built:** V1 record offense — hub "Record an Offense" (authority) with chat capture resolving targets exactly as `/justice report` does. V2 petition respond — `/justice petition respond <id> <accept|refuse>` (holder-side, no in-custody gate; the completer's dead `petitionIds()` helper is wired in). V3 civil combat demand — Docket button + chat capture into `demandCivilCombat`. V4 oath-break record — Records panel button + capture into `recordOathBreak`. V5 escape RIOT — Your Case gains the RIOT button; text usage/help/completion now admit the method (`PrisonMath.ESCAPE_METHODS` is the single source the manager validates against).
- **V6 — refusal grounds parity:** the bout panel offers all eight lawful grounds from `CombatMath.LAWFUL_REFUSAL_GROUNDS` (the single list `refusalLawful`, the GUI buttons, the text completion and the usage line all read) plus an explicitly-UNLAWFUL "OTHER"; a lawful refusal (e.g. FORBIDDING_FAITH) clicked in the GUI is no longer recorded unlawful. Assembly-vote buttons moved to slots 36/37 and the combat bond to 35 to make room.
- **V12 — amnesty renders leader-only** in Prisons (manager and text always required leader; the button advertised itself to any authority).
- **V13 — GUI pagination (the LARGE item):** one pattern (`JusticeMath.pageCount/clampPage/pageFrom/pageTo` + hub pager controls) at every silently-capped list — Warrants own offenses (27/page) and bounty board (21/page), Docket (45), Contracts (45), Prisons (36/page; smaller because that panel's bottom rows carry its designate/amnesty/contracts furniture and the pager sits at 40/42/44). The GUI now windows the same uncapped collections the text legs print.
- **V14 — help/completion:** plugin.yml usage lists every subcommand family; `/justice help` gains `law combat`, `law combatforbid`, `combat accuser`, `combat civilresult`, legacy `combatresult`, `petition respond`, and the RIOT escape; tab completion covers `/justice oath break <subject>` (live oath keys) and the petition-respond positions.
- **V15 — exact parameters in the GUI:** sentence kinds shift-click into a chat capture (`<fine> <days> <minutes>`) instead of band-midpoint-only; the contract-sign capture accepts an optional trailing per-diem parsed exactly as the text command parses it.

Tests: 86 → 90 per variant (new pins: refusal-grounds list ≡ lawful set incl. the NONE trap, riot suppression floor, escape methods incl. RIOT, pagination tiling/clamping), green on both variants.

### 1.1.1 (2026-11-28) — audit-sweep release (both variants: 1.1.1 / 1.1.1-hybrid1)

Fixes from the 2026-11-28 codebase audit (`~/workspace/argutus-audit-2026-11-28.md`). No locked design number or mechanic changed (fines, bounties, bonds and all money math untouched — verified transfer-clean by the audit and left alone). The public API still null-guards every entry point.

- **HIGH-1 (hooks):** every hook (Factions, NPCs, Faith, Core, Companies, Vault) was cache-first — the `resolved`/`tried` latch was set before/without successful resolution, so the first failure was permanent. All hooks now follow the ArgutusNPCs 1.4.2 pattern: transient outcomes (target absent / not yet enabled / `manager()` still null / Vault provider not yet registered) NEVER latch; only a genuine reflective signature failure against an ENABLED target hard-caches, with a distinguishing `HARD-FAILED` log line. Sub-latches got the same discipline: `constitutionHookTried` and `townFieldsTried` are gone (null constitution-hook returns and per-field TownStore probes retry), constitution view methods resolve independently, and the Vault seam caches only a live provider. A new active `HookRetryDriver` (+ pure `HookRetryMath`, config `hooks.retry-interval-ticks` / `hooks.retry-max-attempts`) guarantees retry attempts after enable and fires a late-connect callback; enable-path `available()` verdicts are log-only and can no longer poison state.
- **HIGH-3 (catch-up):** `JusticeManager.catchUp()` set `catchUpDone=true` unconditionally, so a dead NPCs hook at first enable permanently killed the §J1 import of NPCs POW holds / caught crimes and left later law codes with the wrong `lawPending` flag. `catchUpDone` is now set only after the hook-dependent work actually ran; a missing hook defers catch-up (partial progress saved — imports dedupe via `importedKeys`, codes via `lawCodeOf`) and it retries on the retry driver's late-connect callback, at the head of the next daily cycle, and on the next boot. `lawPending` derivation follows the corrected state.
- **MED-7 (daily watermark):** the scheduler stamped `lastDailyDate` BEFORE running the cycle, converting a transient failure into a permanently skipped day. The watermark is now stamped (and saved) only after the cycle body succeeds; a failing body logs and retries on the next minute tick.
- **MED-8 (atomic saves):** `JusticeStore.save()` wrote directly onto the live `justice.yml`. It now writes a temp file and atomically renames it over the live file.
- **MED-14 (day boundary):** `today()` was a UTC epoch-day while the daily trigger is America/Detroit 04:00, so term days / probation / expiry rolled at 19:00–20:00 Detroit. `today()` (new pure `DayMath`) now uses the scheduler's zone + reset time, captured from config at enable so the two can never disagree; the NPCs hold import's captured-day conversion follows the same boundary.

Tests: 69 → 86 per variant (new `HookRetryMathTest` 9, `DayMathTest` 6, `JusticeStoreAtomicTest` 2), green on both variants.

### 1.1.15 (2026-12-11) — route all sinks (Tyler ruling: no burned money)

Prison food (6/prisoner/day, riot FEED ×2) pays the jurisdiction
WORKS FUND (`works:<faction>`, the documented food seller). Guard
bribes and daily guard wages (guards × `prisons.guard-wage`) land in
the facility GUARD PURSE (`guard:<facility>`; wage shortfall queues
as an obligation). Facility audit fee pays the AUDITORS fund.
Champion death compensation (250) is actually paid by the fielding
faction to the champion household (citizen purse, else `heir:` fund;
shortfall queued). Citizen fines/restitution are actually collected
(citizen purse / player vault) and routed — restitution to the named
victim, fines to the jurisdiction treasury; citizen overholding
compensation pays the citizen purse. `private.labor-revenue-share`
is wired: labor prisoners' per-diem-valued output splits share to
the sentencing/client faction, remainder to the company. Silent
deposit failures (fine/ransom/commutation/bond, payFromTreasury,
moveTreasury, petition partial-take) now check, refund, or queue
loud with daily retry (`pendingPayouts`). Debit == credit; no
amounts retuned. GUI + command show the guard purse / recipients.
