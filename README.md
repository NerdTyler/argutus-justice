# ArgutusJustice — an addon for the Argutus stack

Law codes, evidence, courts, sentences and prisons: the criminal
justice system of the Argutus Minecraft stack, as an **optional
addon**. Factions without it keep ArgutusNPCs' minimal POW
stockade holding; install Justice and holding becomes law.

**Install:** put `ArgutusJustice.jar` in `plugins/` alongside the
stack. Softdepends on ArgutusFactions / ArgutusCore / ArgutusNPCs
/ ArgutusFaith / Vault and degrades gracefully per the matrix in
[SPEC.md](SPEC.md) §J1. Install order does not matter: existing
factions get a default law code + a customization prompt, and
existing POW/criminal holds migrate into Justice records.

## Status (2026-11-27): 1.0.0 LIVE on both Argutus servers; 1.1.0 (§J14) built + staged, NOT deployed

- Full design in [SPEC.md](SPEC.md) (§J1–§J14): laws with
  constitutional limits per government, evidence & warrants,
  courts (Republic juries with player jurors, Warband trial by
  combat, Junta courts-martial…), sentences, the full prison
  system (facilities, escapes-as-projects, commutation, guard
  bribery, negotiation/petitions/parole oaths), company-run
  private prisons, autonomous prison operation, and the Director
  fallback-jurisdiction rules for sentencing players
  (MACHINE-SENTENCED: mid-band caps, never capital, auto-review).
- Runtime shipped 2026-11-27 in the post-Crown build slot, before
  Phase 9 (whose purges/coups sentence into this module through
  the public `docketExternalCase` API).
- **1.1.0 — §J14 TRIAL BY COMBAT (rulings R42–R47), built
  2026-11-27, staged in `staged-phase10/` (not deployed):** the
  `trial-by-combat` law article under the §J14.2 government
  matrix — Theocracy/Warband embrace, Fascist/Junta/Monarchy/
  Feudal permit, Oligarchy/Collective/Anarchist restrict,
  Republic criminal BANNED by the eternity clause with the
  consented civil limb IN (both gates), Technocracy NO duels at
  all. The informed wager (sentence sealed before the demand
  confirms), champions with recorded per-bout consent
  (capital-aware for death bouts — standing consent never covers
  one), one-side mercenary champions, the R43 sedition rule (a
  demand lies only against a death sentence; winning commutes to
  LIFE IMPRISONMENT, never acquittal; no tribunal refusal
  exception), the §J14.7 refusal law (unlawful refusal = Crown
  legitimacy event ×2 for Fascist codes, grievance, machine
  evidence bar), capital death bouts under Reading B, and the
  §J14.9 Director NEVER list with judging precedence human →
  NPC citizen judge → Director fallback (NPC verdicts carry no
  MACHINE-SENTENCED flag; a pending demand suspends machine
  sentencing; the Director may only schedule citizen demands).
- Every player-facing function ships twice per the stack's
  INTERFACE LAW: the `/justice` GUI hub (Law Code, Warrants &
  Bounties, Court Docket, Prisons, Your Case, Records — §J14 adds
  the bout panel, the article row, the standing-champion posting)
  and the `/justice` text command with full parity + tab
  completion (`/justice combat …`, `/justice law combat …`);
  `/justice admin …` for RCON/console (read-only for combat —
  no admin surface can order, judge or void a bout).

## Builds

- `plugin-vanilla-build/` — Paper 26.3 (JDK 25), version `1.1.0`
- `plugin-hybrid-1.21.1/` — MC 1.21.1 / Youer (JDK 21 target), version `1.1.0-hybrid1`
- Tests: 69 per variant (JusticeMath 12, PrisonMath 13, LawMath 9,
  CombatMath 25, BoutStateMachine 8, JusticeData codec 2), all green.
