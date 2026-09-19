# FrontNavigationApp — design language

Ground truth for the `frontend-design` plugin (and for any Claude Code session
working on UI in this repo). Read this before touching any screen — the goal
is one coherent visual system across the app, not a fresh style per screen.

## What this app is

Android app (Kotlin, classic View/XML system — **not** Jetpack Compose),
running on an Odroid N2+ mounted in a delivery vehicle, one board per
vehicle. The driver glances at it while driving; it is not a phone-in-hand
app. Voice is the primary input (WebSocket to a separate AI server) —
screens are largely status displays, not forms.

## Hard constraints (non-negotiable, safety-driven)

- **No continuous ambient animation while "docked"** (i.e. on the map screen,
  during actual driving). Based on NHTSA driver-distraction guidance: a
  continuously moving image unrelated to driving must be disabled while
  driving. `AssistantAvatarView.setDocked(true)` already encodes this — kills
  the breathing loop, dims the glow/aura, keeps only discrete, triggered
  moments (listening rings, speaking waves) tied to a real event.
- **Google "Design for Driving" numbers**, already used as the basis for the
  login-screen text sizing: contrast ≥ 4.5:1; negative polarity (light text
  on dark) preferred at night; primary glanceable text ~32sp, secondary
  ~24sp; touch targets ≥ 76×76dp with ≥ 23dp spacing; icon sizes 44/36/24dp;
  avatar sizes 56/76/96dp (we've since gone slightly bigger on login, 124dp
  orb box, deliberately — see below).
- Expressive/animated is fine on screens the driver looks at while
  stationary (login, delivery-photo confirmation). Calm/static is mandatory
  once docked on the map during driving.

## Existing visual identity — extend this, don't replace it

**Brand color** (`res/values/colors.xml`): brand blue `#1565C0`, brand_dark
`#0D47A1`, brand_light `#E9F2FC`. This is the app's one accent color —
don't introduce a second accent without a real reason.

**The orb** (`ui/AssistantAvatarView.kt`) is the app's mascot/identity
element: a Canvas-drawn sphere, not a face. Explicitly NOT a cutesy
character (an earlier cardboard-box mascot with a face was rejected as
"mediocre") and NOT organic/blobby (an earlier wobbling-outline version was
rejected — "I want it perfectly round like a glass ball"). Current v3.2
design language for it: a geometrically exact circle at all times; volume
comes from a tight radial gradient (sharp specular highlight → brand blue →
dark blue) plus an ambient-occlusion shadow on the opposite side, not from
the gradient alone; a soft multi-stop "aura" halo well outside the sphere's
own edge; discrete ring pulses for "listening" and "speaking" (visually
distinct patterns, never both at once); a "breathe" size pulse when not
docked. If you design new UI elements, borrow this vocabulary (precise
geometry + directional light + soft glow) rather than inventing a
competing style.

**Login screen** (`res/layout/activity_login.xml`, `ui/LoginActivity.kt`,
`Theme.DeliveryApp.Login` in `themes.xml`) was just rebuilt as the
reference for where this app's visual design is heading: deep navy radial
gradient background (`bg_login_gradient.xml`, `#17233D` → `#050810`),
white text at high contrast, a big glanceable status headline (30sp bold)
rather than a small caption, a real animated voice-waveform indicator
instead of a generic spinner, no visible form fields (voice is the only
real input; a dead "manual entry" field was deliberately removed rather
than faked). **Resolved 12/09/2026 — the dark language is now the whole app's**
(see "The cockpit decision" below). `Theme.DeliveryApp.Login` survives, but
only to swap in the radial gradient behind the orb; everything else it used
to override now comes from the base theme, which is itself dark.

**Rejected directions** (don't suggest these again): a literal cartoon/box
mascot with a drawn face; an organic wobbling "blob" outline; any generic
gradient gimmick unrelated to the brand blue; anything that reads as a
typical AI-generated "purple gradient SaaS" aesthetic.

## The cockpit decision (12/09/2026)

The question left open above was framed as login-vs-map: expressive hero
screen while stopped, calm dashboard while driving. That split turned out
to be the wrong axis. The real one is **content vs. chrome**:

- The app shows two bright surfaces it does not draw itself — the MapLibre
  Liberty basemap and the CameraX preview. Neither can be darkened here
  (`MapLibreService.kt` is a no-touch file per CLAUDE.md), and neither
  should be: they are what the driver is actually looking at.
- Everything else on screen is drawn by the app around them.

**So: one dark instrument surface everywhere, framing whatever bright thing
the vehicle needs to show.** The map is the windshield, the chrome is the
dash. Login and the map screen are no longer different palettes — they are
the same palette at different energies (orb at 200dp, breathing, full aura
vs. orb docked at 64dp, dead still).

Three reasons this beat "keep the working screens light":

1. `TripsListActivity` is not a while-stopped screen. The AI server can
   push it up mid-route (`DeliveryActionService.onShowDeliveriesList`). A
   full-screen `#F5F6FA` list at night in a cab is a flashbang — the
   negative-polarity rule above applies to it as much as to the map.
2. The orb only reads on dark. Its aura peaks at alpha `0x2E`; over
   `#F5F6FA` it is invisible. The identity element was unreadable on three
   of five screens.
3. This document asks for one system, not a style per screen.

### Tokens (`res/values/colors.xml`, `themes.xml`)

`cockpit_bg #080E1B` (ground) · `cockpit_surface #111C30` (bars, headers) ·
`cockpit_raised #1E2C48` (= the existing `login_bubble_bg`) ·
`cockpit_line #27385A` (hairlines) · `cockpit_text #FFFFFF` ·
`cockpit_text_dim #93A5C8` (= the existing `login_text_secondary`).

`brand_on_dark #4FA3F7` is **not a second accent** — it is `#1565C0`'s
on-dark tint, and it already existed twice in the codebase
(`login_waveform_bar`, and `colorCore` in `AssistantAvatarView`). The brand
`#1565C0` stays as-is on light surfaces (the route line on the map). Every
pairing is measured, all ≥ 4.5:1; that is why the failed-status red moved
`#EF4444` → `#F87171` (`#EF4444` on `cockpit_raised` is only 3.7:1).

### Type

Two on-device families, nothing downloaded: **`sans-serif-condensed`** for
instrument values and screen titles (the vernacular of instrument clusters
and road signage — and the width it saves is what makes "12 min · arrival
10:42" fit at 24sp in portrait), `sans-serif`/`-medium` for names and
addresses. Scale 34 / 24 / 20 / 16sp, and **nothing below 16sp on text a
driver reads** — which is what removed the three 11sp letter-spaced caps
eyebrows ("MY DELIVERIES", "PROOF OF DELIVERY"), each of which restated the
headline directly under it.

### Structure

Status is carried by a 3dp rail on a row's leading edge (colour = state)
plus the written word (colour is never the only carrier), not by a pill
badge. Rows are full-bleed and hairline-separated, not cards: a route is a
sequence, and the **stop number** is the one numbering device that is
honestly earned here.

### Docked behaviour of every animated element

| Element | While docked (driving) |
|---|---|
| `AssistantAvatarView` | no breathing, dimmed aura. Rings/waves on a real speak/listen event, plus one non-looping ring on a genuine maneuver change (`pulseManeuver()`, fired from `handleNavigationUpdate` only when `current_step_index` actually changes — never per GPS tick) |
| `NavigationWidget` (maneuver banner) | none. Its content changes every tick; animating that would be the near-continuous motion NHTSA rules out. The maneuver-change signal is the orb's ring, deliberately kept as the single one rather than two at once |
| ETA block (`showRouteRail`) | one-shot 220ms rise, only on hidden→shown, i.e. on a state change the driver caused. Per-tick text updates replay nothing |
| `CockpitActionBar` | no motion at all. No state-change animation on Start↔Stop, no attention pulse — touch ripple only |
| `CockpitToolRail` | none. These are stopped-vehicle actions; nothing about them should catch the eye while moving |
| Delivery rows | no entrance animation. Drag lift and swipe fade are driven frame-by-frame by the driver's own finger |
| `TurnByTurnSheet` | Material sheet slide, user-triggered by a tap |

## The driving screen (12/09/2026, second pass)

Reworked to read at a glance, following Google Maps' turn-by-turn hierarchy.
No new backend fields: everything below comes from `NavigationUpdateResponse`
as it already is.

**The maneuver banner** (`NavigationWidget`) went from a fixed 140×140dp
square in the top-left corner to a full-width band across the top. The square
stacked five things — icon, distance value, unit, street, ETA — and drew the
last two at `dp(11f)` and `dp(10f)`: under half the 16sp floor, and measured
in dp, so the system font-size setting did nothing. It now carries only what
Google Maps puts up there — **how far** and **which street/maneuver** —
with distance as the 34sp condensed instrument value, street at 20sp, and the
maneuver icon on a 56dp puck that is identifiable without reading. Text sizes
are real sp now, and the banner's height is measured from the text, so a 130%
font setting grows the band instead of clipping it.

**The ETA** left the banner (it was the most crushed line in it, and it is not
maneuver information) for its own 24sp condensed block in the bottom bar, with
the rest-of-route line under it at 16sp. It also stopped being conditional on
there being a *next* stop — arrival at the current stop is available every
tick and used to vanish entirely on the last delivery of a route.

**The controls** now float over the map instead of occupying their own row
beneath it, so the map runs the full height of the panel. They are split in
two, for a reason that is arithmetic rather than taste: four 76×76dp targets
at 23dp spacing need `4×76 + 3×23 = 373dp` of usable width, and the target
panel is 384dp wide in total (1080px @ 450dpi). So the one *driving* control
(Start/Stop route) is a full-width slab in the bottom bar — which also gives
its label its whole word back — and the three *stopped-vehicle* actions (add
a stop, deliveries, routes) became a vertical rail of round 76dp buttons on
the left edge, where height is plentiful. The orb keeps the bottom-right
corner; the left edge is the tool side.

Collision-proofing is structural, not arithmetic: the tool rail, the orb and
the bar live in one bottom-anchored `LinearLayout`, so the 23dp gaps are
declarative and the rail and orb ride up automatically when the bar grows as
the ETA block appears. With fixed margins they would have been covered at
exactly that moment. Window insets are applied to the banner's top margin and
the stack's bottom margin — `targetSdk 36` draws under the system bars on
Android 15+, and the new full-width banner would otherwise sit under the
clock. MapLibre's logo and attribution moved to below the banner, since the
floating chrome now covers the bottom-left corner they used to occupy.

### Deliberately not done

**Lane guidance** and a **traffic-coloured route line** are not possible from
the current protocol: `NavigationUpdateResponse` carries no lane information
for the upcoming intersection and no per-segment congestion. Both would have
to be invented, and inventing either shows a driver something false.

## Screens done in the first pass (12/09/2026)

`MainActivity` (map chrome), `TripsListActivity`, `OrderDeliveriesActivity`,
`PhotoCaptureActivity`, plus `TurnByTurnSheet` (it was black-on-white and
would have been invisible on the new sheet surface).

> **Note for future sessions:** CLAUDE.md still lists `ui/NavigationWidget.kt`
> as ⛔ *Intouchable*. That restriction was lifted explicitly for the driving
> screen pass above, and the file has been rebuilt. The other ⛔ files
> (`NavigationService`, `MapLibreService`, `OpenRouteService*`, `GpsManager`)
> were not touched — the map-attribution change is orchestration, done from
> `MainActivity`. CLAUDE.md's table needs updating to match.

## How to work on this

1. Read the actual files above before proposing anything — don't guess at
   colors or sizes that already exist.
2. Stay in View/XML + Canvas (no Compose migration as a side effect of a
   design task — that's a separate, much bigger decision).
3. Any new animated element must specify its "docked" behavior explicitly
   (what happens when `setDocked(true)`-equivalent is true), even if the
   answer is "this element doesn't appear while docked."
4. If you're mocking up a redesign before touching real Android files, an
   HTML/CSS mockup is a fine intermediate step (that's how the login
   screen concept was validated) — just carry the resulting look back into
   real `res/` and `ui/` files as the actual deliverable, not just the
   mockup.
