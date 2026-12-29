# Asistente — Functional guide

This document describes the user-facing purpose and functional rules of the Asistente area. It intentionally avoids duplicating implementation details that can be read in the source code.

Main page: `/asistente`  
Main view: `sokker/WebContent/jsp/asistente/asistente.jsp`

## Purpose

Asistente is the club-management and player-development workspace. It brings together the current squad, junior squad, training information, player history, projections, notes and team-specific configuration. It also supports national-team/scout workflows where the account has the corresponding access.

## Main page

### Account and team context
- Shows the signed-in Asistente account and the currently selected club or national team.
- Allows switching between the user's club and national-team contexts, and between national teams available to the account.
- Allows logging out and updating the Sokker account credentials used for synchronization.
- Club accounts require Sokker credentials for operations that communicate with Sokker; national-team contexts have different requirements.
- The page can show update status and session-expiration messages. Do not treat a failed update as a successful refresh.

### Squad and junior views
- Switches between first-team players and juniors.
- Switches between current data and historical data.
- The distinction matters: juniors are a separate functional population, not merely first-team players with a different label. Promotion to the first team creates a new player identity in Sokker.
- Historical views are intended to inspect past player states and must not silently replace the current squad view.
- Player groups organize the club's players for the Asistente workflow. A player's Asistente group is distinct from Sokker's training position/demarcation; do not infer one from the other during ordinary updates.
- Group operations include creating, assigning and deleting groups. Bulk assignment acts on the selected players and requires confirmation.

### Player list and player information
- Displays the players belonging to the selected view, with configurable columns and presentation.
- Depending on configuration, the list can show salary, experience, tactical discipline, teamwork, height, weight, BMI, skill totals and the bench.
- Supports compact table presentation and skill-number display.
- Skill totals can be configured separately for GK, DEF, MID and ATT. These thresholds are used for the corresponding position-oriented totals; they are not interchangeable with player training positions.
- Player rows expose actions for inspecting or editing player-specific information. The available actions vary with whether the view is current, historical, first-team or junior.

### Manual player entry and test players
- Supports adding a player manually when automatic retrieval is not sufficient.
- Supports a test-player workflow for entering a player snapshot without treating it as an ordinary Sokker-synchronized player.
- Test-player input is expected to contain all required player fields. Keep its validation separate from ordinary player creation and do not accidentally merge test data into a real player's identity or history.
- When manually adding a first-team player, the group explicitly selected in the form takes precedence. The training position is only a fallback for legacy additions that have no group selection.
- Junior records do not need to be assigned a group merely because the junior model shares some player functionality.

### Training entry and correction
- Allows recording or correcting training information, including the training round, player, skill, level, training points, coach and assistant/junior-coach information, and relevant training settings.
- Training data is used by more than the detailed training page: it also supports the main squad's near-POP indicators. A change that removes or shortens training history must preserve the information needed by those indicators.
- The detailed training view and the main squad view have different data needs. The main list can use a limited snapshot window, while detailed analysis/projections may need the complete training history.
- Do not assume that training records are redundant just because a player's current skill level is already available.

### Player projections
- Provides a player-development projection based on current skills, age, training assumptions and the configured factors.
- Allows editing projection inputs and examining projected skill development.
- The projection is an estimate, not a record of actual future Sokker results. Do not silently change its assumptions when changing actual training history or player snapshots.
- Residual training progress is relevant to the projection. Goalkeeper residuals are deliberately treated differently in the existing calculation; preserve that distinction unless the user changes the intended model.
- Projection functionality and near-POP indicators are separate consumers of training information and must be checked independently.

### Notes and player-specific annotations
- Provides player notes and visual indication when a note contains text.
- Notes are user-entered context and should remain associated with the correct player. Changes to player identity, list rendering or action buttons must not make notes inaccessible or lose their content.

### Player actions and communication
- Provides player-related actions such as editing details, sending Sokker mails and updating talent information where available.
- Actions that contact Sokker depend on valid credentials/session state and should report authentication or communication failures explicitly.
- Do not expose credentials in messages or logs.

## Related Asistente pages

These are part of the Asistente area even though they are separate routes/JSPs.

### Configuration — `config.jsp`
- Stores per-user training and display preferences.
- Training settings include former-club training sharing, skill-number display, age/skill/talent/general/formation factors and individual skill factors.
- Player display settings include optional columns, compact tables, bench visibility and skill-total thresholds by position.
- Also contains scout-related configuration.
- These settings influence calculations and presentation elsewhere; changing their meaning can affect the main squad, projections and training analysis, not just the configuration screen.

### Training details — `entrenamiento.jsp`
- Presents training information in a dedicated view and links to training statistics.
- It is intended for detailed inspection; do not reduce its available history to the shorter window used by the main roster.

### Form statistics — `forma.jsp`
- Shows form statistics for all players and for players who have not played in the recent period.
- Provides navigation to training statistics.
- Form is a separate player condition statistic and should not be confused with skill levels or training progress.

### NTDB / national-team pages — `ntdb.jsp`, `ntdb_menu.jsp`, `horario.jsp`, `seleccion.jsp`
- Provide national-team-related views and tools, including national-team/U21 context, player/scout information and match schedules.
- The schedule page lists fixtures with home/away teams, time and score and links to the Sokker match.
- The menu and available actions depend on whether the context is senior NT or U21 and on the user's role.
- Keep the Slovak menu translation in `ntdb_menu.jsp` in mind when changing these pages.

### Other pages
- `login.jsp`: account sign-in.
- `instalacion.jsp`: installation/help information.
- `faq.jsp`: frequently asked questions.
- `noticias.jsp`: news view.
- `privacidad.jsp`: privacy information.
- `examinar_usuario.jsp`: user/account inspection.
- `eliminar_cuenta.jsp` and `eliminar_cuenta_admin.jsp`: account deletion flows. These are destructive operations and must retain their confirmation and authorization rules.

## Functional invariants to preserve

1. First-team players and juniors are distinct populations and identities.
2. Current and historical views have different purposes; historical snapshots must not be overwritten by routine current updates.
3. The Asistente player group is not Sokker's training position.
4. Training history has multiple consumers: near-POP indicators, detailed history and projections. Check each consumer before changing which rounds are loaded or retained.
5. User configuration affects both calculations and the visible roster. A setting must not be removed as cosmetic without checking its calculation consumers.
6. Test-player data must remain distinguishable from ordinary synchronized players.
7. Notes and player actions must remain attached to the intended player identity.
8. A successful page render does not prove that a Sokker update or a persistence operation succeeded.

## Questions / behavior to confirm

- Is the manual test-player workflow intended only for the current user's private analysis, or can test players be shared/exported in any way?
- Which exact actions are intended to be available to scouts in the NTDB area, and which are intentionally disabled?
- Are there any main-page columns or actions whose purpose is not self-evident from their labels and should be explained here?
