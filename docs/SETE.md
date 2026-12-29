# SETE — Functional guide

Main page: `/sete`  
Main view: `sokker/WebContent/jsp/sete/sete.jsp`

## Purpose

SETE (Sokker Extended Tactic Editor) is a mobile-friendly editor for Sokker tactics. It lets a user load a tactic, inspect and change player/ball positions on a pitch, combine parts of two tactics and save the resulting tactic back to Sokker.

The page is designed to work on desktop and touch devices. Touch selection support is intentional and must not be removed as an apparently unnecessary dependency.

## Features

### Sokker login and session
- Allows a user to log in with Sokker credentials when no SETE session is active.
- Shows the authenticated login and a logout action when a session exists.
- Displays authentication and request errors in the page.
- The local development environment has a special confirmation default; do not generalize that behavior to production.
- Keep login visible and usable even when third-party scripts or ad blockers interfere with page elements. The login form is a core feature, not an advertisement.

### Tactic selection and loading
- Lists tactics available to the authenticated Sokker account.
- Allows selecting a listed tactic and loading it into the editor.
- Also accepts a tactic ID manually, for cases where the tactic is not present in the displayed list.
- The tactic identifier and tactic payload are different things: loading by ID retrieves the tactic content; the editor then represents that content in its editable form.
- Preserve support for empty/custom tactic content where the UI offers it.

### Pitch editor
- Displays the starting players and ball on a football pitch.
- Allows positioning players and the ball interactively.
- Player selection and movement must work with both mouse and touch input.
- The player elements are deliberately arranged in a separate selection layer from the pitch background because multi-selection did not work reliably when they were nested directly inside the pitch. Do not merge those layers without testing selection behavior.
- The layout is optimized for mobile screens as well as desktop.

### Tactic text
- Exposes the tactic representation in a text area.
- Editing the text and rendering it back into the pitch are connected operations. Keep the text representation and visual editor synchronized.
- The text area is useful both for direct editing and for inspecting/copying the tactic payload.

### Transformations and editing tools
- **Mirror:** mirrors the tactic orientation.
- **Swap:** swaps the relevant sides/halves of the tactic.
- **Mix:** opens a second tactic/editor to select players from another tactic and combine selected positions with the main tactic. The user can choose a custom tactic or one of the listed tactics, then accept or cancel the operation.
- **Copy / Paste:** copies and reapplies tactic data in the editor.
- The mix editor has its own player selection layer and mirror/swap actions. Changes made in the secondary editor are not committed to the main tactic until accepted.

### Saving
- Saves the edited tactic to Sokker through the authenticated session.
- A save operation must use the currently selected/loaded tactic context correctly; manually entered tactic IDs must continue to work.
- Do not report success until Sokker has accepted the save request. Preserve error feedback for rejected or failed requests.

### Help and navigation
- The help popup includes usage instructions from `ayuda_sete.html`.
- `ayuda.html` and `oldsete.jsp` are legacy/help or historical assets; do not assume they are active parts of the current editor without checking routing and references.
- Provides navigation back to the application.

## Functional invariants to preserve

1. Login and logout are essential editor features and must remain accessible independently of advertising.
2. Tactic IDs must be loadable both from the listed tactics and by manual entry.
3. The text representation and pitch representation must remain synchronized.
4. Mouse and touch interaction are both supported; touch-punch support is intentional.
5. The secondary mix editor must not alter the primary tactic until the user accepts the mix.
6. Mirror, swap, copy and paste must preserve valid tactic structure.
7. A failed Sokker request must remain distinguishable from a successful load/save.

## Questions / behavior to confirm

- Does **Swap** mean swapping the two teams' sides, swapping attack direction, or a different transformation? The UI label alone does not fully define the intended semantics.
- When **Mix** is accepted, which properties are intended to be taken from the secondary tactic besides player positions? The current UI indicates player selection, but the exact merge policy should be confirmed.
- Is `oldsete.jsp` still intentionally accessible through any route, or can it be treated as an obsolete page?
