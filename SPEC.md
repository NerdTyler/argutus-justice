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
- Stores: Justice owns `justice.yml` (law codes, evidence,
  warrants, docket, sentences/records, facilities, custody
  ledger). NPCs keeps its prisoner store as the pre-Justice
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
