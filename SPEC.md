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

## Changelog

### 1.1.1 (2026-11-28) — audit-sweep release (both variants: 1.1.1 / 1.1.1-hybrid1)

Fixes from the 2026-11-28 codebase audit (`~/workspace/argutus-audit-2026-11-28.md`). No locked design number or mechanic changed (fines, bounties, bonds and all money math untouched — verified transfer-clean by the audit and left alone). The public API still null-guards every entry point.

- **HIGH-1 (hooks):** every hook (Factions, NPCs, Faith, Core, Companies, Vault) was cache-first — the `resolved`/`tried` latch was set before/without successful resolution, so the first failure was permanent. All hooks now follow the ArgutusNPCs 1.4.2 pattern: transient outcomes (target absent / not yet enabled / `manager()` still null / Vault provider not yet registered) NEVER latch; only a genuine reflective signature failure against an ENABLED target hard-caches, with a distinguishing `HARD-FAILED` log line. Sub-latches got the same discipline: `constitutionHookTried` and `townFieldsTried` are gone (null constitution-hook returns and per-field TownStore probes retry), constitution view methods resolve independently, and the Vault seam caches only a live provider. A new active `HookRetryDriver` (+ pure `HookRetryMath`, config `hooks.retry-interval-ticks` / `hooks.retry-max-attempts`) guarantees retry attempts after enable and fires a late-connect callback; enable-path `available()` verdicts are log-only and can no longer poison state.
- **HIGH-3 (catch-up):** `JusticeManager.catchUp()` set `catchUpDone=true` unconditionally, so a dead NPCs hook at first enable permanently killed the §J1 import of NPCs POW holds / caught crimes and left later law codes with the wrong `lawPending` flag. `catchUpDone` is now set only after the hook-dependent work actually ran; a missing hook defers catch-up (partial progress saved — imports dedupe via `importedKeys`, codes via `lawCodeOf`) and it retries on the retry driver's late-connect callback, at the head of the next daily cycle, and on the next boot. `lawPending` derivation follows the corrected state.
- **MED-7 (daily watermark):** the scheduler stamped `lastDailyDate` BEFORE running the cycle, converting a transient failure into a permanently skipped day. The watermark is now stamped (and saved) only after the cycle body succeeds; a failing body logs and retries on the next minute tick.
- **MED-8 (atomic saves):** `JusticeStore.save()` wrote directly onto the live `justice.yml`. It now writes a temp file and atomically renames it over the live file.
- **MED-14 (day boundary):** `today()` was a UTC epoch-day while the daily trigger is America/Detroit 04:00, so term days / probation / expiry rolled at 19:00–20:00 Detroit. `today()` (new pure `DayMath`) now uses the scheduler's zone + reset time, captured from config at enable so the two can never disagree; the NPCs hold import's captured-day conversion follows the same boundary.

Tests: 69 → 86 per variant (new `HookRetryMathTest` 9, `DayMathTest` 6, `JusticeStoreAtomicTest` 2), green on both variants.
