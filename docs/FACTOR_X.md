# Factor X — Functional guide

Main page: `/factorx`  
Main view: `sokker/WebContent/jsp/factorx/factorx.jsp`

## Purpose

Factor X is a player-monitoring and ranking feature. It maintains editions for a selected competition/context, records player entries and evaluates their progress over successive editions. The page presents rankings and historical comparisons, and includes administration tools for maintaining the tracked population and edition data.

The exact scoring formula and the business meaning of every metric should remain defined by the Factor X domain logic; this document records the visible behavior and rules that affect users.

## Competition/context selection
- The page offers separate Factor X contexts, including the general ranking, Factor X NT, Paraguay and Venezuela.
- The selected context is carried through navigation and administration actions. Do not drop or normalize the context parameter when navigating between editions or submitting forms.
- The page title identifies the selected context and the current round/jornada.

## Editions and navigation
- Displays the selected edition and its associated round.
- Previous/next controls navigate between editions.
- Edition history is meaningful: a player may appear in more than one edition, and historical records must not be silently replaced by the latest player state.
- The page also provides historical ranking views for:
  - most points;
  - most skill increases;
  - greatest change in player value.
- These are different historical measures and should not be collapsed into one generic ranking.

## Player ranking
- Displays the ranking for the selected edition/context.
- The visible player information includes edition, round, name, team, age, demarcation, points, skill increases and value difference.
- Player and team names link to their Sokker pages.
- The demarcation (GK, DEF, MID or ATT) is part of the ranking/registration context and should not be confused with the player's training position.
- Player-specific history and the edition in which the player was recorded must remain navigable.

## Registration and removal
- Provides a form to register a player by PID and demarcation.
- The optional force option changes the normal duplicate/eligibility handling; its precise business rule needs confirmation before changing it.
- Provides a way to remove a player from the tracked ranking.
- Registration/removal changes the Factor X dataset and must not be confused with editing the player's Asistente club record.

## Administration
- Provides an action to update all tracked players.
- Provides administrative Sokker login fields for operations that need to retrieve player data.
- Provides a control to capture a screenshot of the ranking.
- Provides a season-archive action.
- Provides a formation selector and a change-formation action.
- These actions are operational tools for the Factor X dataset, not ordinary player-profile settings. Keep their context and authorization checks intact.

## Per-player maintenance
- The ranking table exposes an update action with a round/jornada field for a player.
- The page also exposes deletion of an individual entry.
- These controls affect Factor X records and may affect historical rankings; changes should preserve the intended distinction between current edition data and archived editions.

## Images and forum integration
- The Factor X area includes an image-upload endpoint/page (`subir_imagen.jsp`) and a forum-code section.
- The screenshot action and forum code support sharing/publishing the ranking outside the application.
- Do not change image capture, image upload or generated forum markup without checking the external publishing workflow.

## Functional invariants to preserve

1. The Factor X context (general, NT, Paraguay or Venezuela) must survive all navigation and update actions.
2. Edition navigation must not mix current and historical edition data.
3. Points, skill increases and value difference are separate ranking dimensions.
4. A Factor X registration is not an Asistente player creation or group assignment.
5. Administrative actions must remain restricted to the intended roles.
6. Archiving a season must preserve the historical results needed by the historical ranking views.
7. The screenshot/forum output is an external-facing feature and must remain consistent with the displayed ranking.

## Questions / behavior to confirm

- What exactly does the **force** checkbox override when registering a player (duplicate entry, eligibility checks, or both)?
- What is the intended formula/meaning of **points**, **skill increases** and **value difference**, and how are ties handled?
- What does **Change formation** affect: the ranking's classification rules, the displayed formation, or a calculation used to award points?
- Does archiving a season freeze all current entries into an immutable historical edition, or are there later corrections that should still be possible?
- Are the Paraguay and Venezuela contexts maintained by local administrators, while Factor X NT is maintained by national-team staff? Please confirm the intended permissions.
