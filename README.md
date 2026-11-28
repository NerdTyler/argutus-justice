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

## Status (2026-11-27): 1.0.0 LIVE on both Argutus servers

- Full design in [SPEC.md](SPEC.md) (§J1–§J13): laws with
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
- Every player-facing function ships twice per the stack's
  INTERFACE LAW: the `/justice` GUI hub (Law Code, Warrants &
  Bounties, Court Docket, Prisons, Your Case, Records) and the
  `/justice` text command with full parity + tab completion;
  `/justice admin …` for RCON/console.

## Builds

- `plugin-vanilla-build/` — Paper 26.3 (JDK 25), version `1.0.0`
- `plugin-hybrid-1.21.1/` — MC 1.21.1 / Youer (JDK 21 target), version `1.0.0-hybrid1`
- Tests: 36 per variant (JusticeMath 12, PrisonMath 13, LawMath 9,
  JusticeData codec 2), all green.
