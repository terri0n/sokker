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

#### Talent
- The first-team **Talent** column is an estimate derived from the player's recorded skill-level changes and training history. It is not a Sokker attribute directly supplied by the game.
- The application calculates a lower and an upper talent bound from training between skill increases. The lower bound uses the training considered certain; the upper bound also accounts for the uncertain training around the increases. The calculation considers outfield/goalkeeping skills but excludes stamina.
- Training at age 28 or above is excluded from the talent estimate because the implementation treats it as unreliable.
- When the user has entered an explicit talent value for a player, that value takes precedence over the calculated midpoint of the bounds. Otherwise, the midpoint is used, with a minimum fallback value of 3.
- Talent is an input to development estimates and near-POP calculations. It should not be interpreted as a current skill level or as a guaranteed future outcome.
- The junior list has its own talent estimate based on the junior's skill progression. Do not confuse that junior estimate with the first-team player's talent field.

#### Skills close to a level-up (near-POP)
- The main squad table marks an individual skill as **close to a level-up** when the training accumulated for that skill is estimated to be within fewer than 100 training points of the amount required for the next skill increase.
- This is a per-skill indicator. It does not mean that the player is close to improving every skill, nor does it predict a guaranteed increase on the next training update.
- The estimate uses the player's training history since the beginning of the current skill level, together with the player's age, estimated talent and the training factors configured for the relevant periods. It carries forward eligible unused training progress between periods, adjusting it for age.
- Training that cannot be reliably credited is not counted: for example, snapshots without recorded minutes and training periods affected by an injury level above 7 contribute no effective points.
- Skills already at their maximum (18 for ordinary skills, 11 for stamina) cannot be marked as close to another increase.
- The indicator depends on having enough relevant training history and valid training data. Missing or incomplete history can therefore make the estimate unavailable or less reliable; absence of the marker is not proof that a skill is far from increasing.
- Near-POP is an estimate based on recorded training, not an official Sokker prediction. It is separate from the longer-term skill projection tool described below.

#### Skill projections
- The projection action opens an editable estimate of the player's skills at a chosen future age.
- The user can change the target age, talent assumption and projected skill levels. The application estimates how many training weeks are available before that age and how much training is needed to reach the selected levels.
- The remaining training figure is a consistency check: a negative remainder means the selected skill targets require more training than the estimate makes available; a positive remainder means some estimated training capacity remains.
- The projection uses configured age and residual-training factors. Residual progress is added to most skills; goalkeeper residuals are deliberately not included in this projection.
- A projection is a planning aid, not a record of actual future Sokker results. Editing projection inputs does not itself change the player's recorded skills or training history.

### Manual player entry and test players
- Supports adding a player manually when automatic retrieval is not sufficient.
- Supports a test-player workflow for entering a player snapshot without treating it as an ordinary Sokker-synchronized player.
- Test players are private to the current user's own analysis. They are not shared with other users and are not exported as shared player data.
- A test player uses the synthetic PID `0`; it is a local record, not a Sokker roster entry. Team refreshes must preserve it unchanged rather than treating its absence from the Sokker API as a departure.
- Test-player input is expected to contain all required player fields. Keep its validation separate from ordinary player creation and do not accidentally merge test data into a real player's identity or history.
- When manually adding a first-team player, the group explicitly selected in the form takes precedence. The training position is only a fallback for legacy additions that have no group selection.
- Junior records do not need to be assigned a group merely because the junior model shares some player functionality.

### Training entry and correction
- Allows recording or correcting training information, including the training round, player, skill, level, training points, coach and assistant/junior-coach information, and relevant training settings.
- **Training points** represent the amount of training credited to the player for that recorded training period. They are used by the training-history calculations, including talent estimation, residual progress and near-POP analysis; they are not the player's skill level and are not simply a count of training sessions.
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
- Scouts can, in principle, perform the same actions as the main national-team coach. The intentional exception is scout selection: scouts cannot select the scouts.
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
6. Test-player data is private to the current user's analysis and must remain isolated from ordinary synchronized players and other users.
7. Notes and player actions must remain attached to the intended player identity.
8. A successful page render does not prove that a Sokker update or a persistence operation succeeded.
9. In national-team contexts, scouts have the same operational capabilities as the main coach except for selecting the scouts themselves.

## Questions / behavior to confirm

- The main page contains many additional columns and actions whose meaning depends on the user's workflow. The talent, talent bounds, skill projection and training-points concepts are described above; further explanations should be added as specific labels/actions are identified, rather than guessing at their intended meaning.
