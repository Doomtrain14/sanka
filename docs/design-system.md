# Sanka Design System & Adaptive Tablet Guidelines

## Brand Identity & App Icon

- **Icon Motif**: The [shared SVG](../assets/icon/sanka-icon.svg) is a coral S-pin with blue (`#4285F4`) and green (`#34A853`) insets separated from the S by white space. Use the SVG at its square aspect ratio without raster filters on the web. Only OS-themed icons use monochrome artwork.
- **Regeneration**: With Pillow, Python Playwright and its Chromium browser installed, run `python scripts/generate-icons.py` from the repository root. This updates the web assets, launcher icons and the shared splash and onboarding artwork. Android adaptive icons reserve a 20% inset; iOS uses an opaque light plate and transparent dark and tinted variants.
- **Tone**: Calm, trustworthy, crisp, modern, and effortless to scan at a glance.

## Color Tokens (WCAG AA+ Verified)

### Light Theme
| Token | Hex | Usage |
|---|---|---|
| `brandPrimary` | `#0D9488` | Primary CTAs, active tabs, focused controls |
| `brandPrimaryPressed` | `#0F766E` | Pressed CTA state |
| `brandSecondary` | `#4F46E5` | Driving accents, secondary highlights |
| `bgCanvas` | `#F8FAFC` | Screen backgrounds |
| `bgSurface` | `#FFFFFF` | Cards, sheets, dialogs |
| `bgElevated` | `#F1F5F9` | Chips, subtle pills, secondary containers |
| `borderSubtle` | `#E2E8F0` | 1pt hairline borders & dividers |
| `textPrimary` | `#0F172A` | Headings & primary copy |
| `textSecondary` | `#475569` | Metadata, timestamps, device chips |
| `textMuted` | `#94A3B8` | Placeholders & inactive icons |

### Dark Theme
| Token | Hex | Usage |
|---|---|---|
| `brandPrimary` | `#2DD4BF` | Primary CTAs, active tabs |
| `brandPrimaryPressed` | `#14B8A6` | Pressed CTA state |
| `brandSecondary` | `#818CF8` | Driving accents, secondary highlights |
| `bgCanvas` | `#0B1120` | Screen backgrounds |
| `bgSurface` | `#131C31` | Cards, sheets, sidebars |
| `bgElevated` | `#1E293B` | Chips, subtle pills, glass overlays |
| `borderSubtle` | `#27354D` | 1pt hairline borders |
| `textPrimary` | `#F8FAFC` | Headings & primary copy |
| `textSecondary` | `#94A3B8` | Metadata, timestamps, device chips |
| `textMuted` | `#64748B` | Placeholders & inactive icons |

### Semantic Activity Palette (Map Polylines, Timeline Pills & Avatar Badges)
| Activity | Color | Map Style |
|---|---|---|
| **Walk** | `#10B981` (Emerald) | Fine dashed line (width ~3.3) |
| **Run** | `#F59E0B` (Amber) | Solid line (width ~3.5) |
| **Drive** (any vehicle, including bikes and transit) | `#6366F1` (Indigo) | Solid route line (width ~3.8) |
| **Stop** | `#7F848E` (Slate) | Circular dwell badge showing stop duration |

Activity badges draw the activity's glyph (walk, run, car, pause) in white on its color with a white ring, so the status reads without relying on color. Path corners are rounded (Chaikin smoothing) so routes read as curves. A selected journey gets a halo; the rest of the range dims to a faint gray line.

### Device & Battery Semantics
- Battery > 50%: `#10B981` (Emerald)
- Battery 20–50%: `#F59E0B` (Amber)
- Battery < 20%: `#F43F5E` (Rose Red)
- Charging: `#38BDF8` (Sky Blue) lightning indicator
- Ghost Mode / Sharing Paused: `#8B5CF6` (Violet) badge

## Spacing, Alignment & Button Standards

- **Typography**: Outfit for every text style on both platforms (Android sets all 15 Material styles, so none fall back to Roboto).
- **Grid**: Strict 4pt/8pt scale (`xs=4`, `sm=8`, `md=12`, `lg=16`, `xl=24`, `xxl=32`).
- **Primary & Secondary Buttons**: Uniform `48pt` (`48dp`) height, `14pt` (`14dp`) corner radius, `16pt` horizontal padding, strictly vertically centered icon + label (`gap = 8pt`), and equal-width paired actions (`weight(1f)` / `frame(maxWidth: .infinity)`) in dialogs and bottom sheets.
- **Floating Map Buttons**: Selecting another member puts Message directly above Center on me / Show everyone. Both use `48×48` circular glass controls with `10pt` spacing. Hide Message on your own page and during focused replay. The tool rail folds to one button while the map is moved by hand.
- **Off-screen People**: `46` photo chips (30 photo, white ring, coral-red `#EA4335` border) with a coral-red arrow (white edge) sticking out of the rim towards the person, on the edge of the visible map; overlapping chips merge with a dark "+N" badge and pop in with a spring.
- **Member Page**: header (46–48 avatar, name, activity · place, then speed or "Since 2:58 PM"), one row of five equal stat cells (icon, value, caption; each tinted in its own color at 11% fill with a 22% outline, radius 14: battery by level or blue when charging, Wi-Fi blue / mobile teal, phone violet, "Updated" green under 5 min, amber under an hour, red after, distance indigo with the travel time and a car or walker icon, tappable for Google Maps or Waze directions, or accuracy cyan), one stats table (`bgElevated` fill, radius 16; colored column heads On foot / Driving / Stops, rows Today and Last N days), a "You & them" card on others' pages (two tiles: hangouts in pink `#EC4899` with time together, near misses in amber `#F59E0B` with when; then one line each for the last hangout and near miss), then journeys with `68` map previews (a light or dark map snapshot with the route in activity colors on a surface-colored casing, green-ish start dot, coral-red end dot).
- **Tracking settings**: Keep the Background tracking switch and permission warnings visible. Group precision, platform-specific updates and diagnostic details under Tracking options, separate from Global Location Sharing.
- **People List Rows**: soft filled rows like iOS, outlined only when focused; you are always listed first.
- **Cards & Sheets**: `20pt` corner radius, `16pt` internal padding, `1pt` subtle border for visual sharpness in both light and dark modes.

## Web appearance

The public landing page, admin console, invitation form, privacy policy, terms and support pages share `backend/internal/web/static/web.css` and `appearance.js`. They default to **System**, including on the first visit after the redesign. The previous toggle saved Light automatically, so its value is not imported. An explicit System, Light or Dark choice applies across pages on the same server. Only System follows device appearance changes.

Use the coral S-pin web mark and a locally drawn street map. The map is decorative: it uses no live locations or external map services. Apply backdrop blur to navigation, panels and dialogs, not individual rows or fields. Keep text legible in both palettes and use opaque surfaces when blur is unavailable or transparency is reduced.

In the admin console, use 14px corners for panels, 8px for controls and 6px for badges. Use 36px fields and primary buttons and 32px compact buttons on desktop, with at least 44px touch targets. Keep account names and handles together where space allows. Pair badge icons with readable labels so color is never the only cue. Align activity by action, actor, target, details and timestamp; in narrow panels, use labeled rows instead. Label important actions directly and separate destructive actions from routine ones.

## Motion & Animations

- **Launch**: the system splash is just the canvas color; radar rings spring out, the shared S-pin drops in with a bounce, the friend dots orbit into place and a sonar pulse goes out over 1.3 s. The logo zooms away (1.25x, fading) to reveal the map. Once per app start; skipped with Reduce Motion (iOS) or animations off (Android).
- **Login & Server Selection**: defaults to **Light** theme on fresh install; centered `88` Sanka app-icon squircle (shared S-pin, orbiting inner dots) above the centered title and interactive server pill, set over a full-screen 30 fps ambient radar backdrop with expanding sonar waves and three orbiting friend beacons.
- **First-Install Setup Wizard & Quick Tour**: runs once right after signing in (and can be reopened anytime from **Settings → Setup & App Tour**): Step 1 picks Theme (Light default, Dark, System) + Accent with live visual previews; Step 2 grants Location ("Always"), Motion/Activity, Notifications (and Android unrestricted battery) with live status badges; Step 3 walks through a 4-slide swipeable Quick Tour of Live Map, Journey Replay, Member Insights, and Smart Bubbles & Privacy.
- **Sheet & Panel Springs**: Snappy, zero-jank spring (`response: 0.34, dampingFraction: 0.84` on iOS; `Spring.DampingRatioNoBouncy, StiffnessMediumLow` on Android).
- **Friend Map Markers**: Smooth coordinate interpolation between updates + subtle breathing pulse ring when actively moving.
- **Pin Merge / Split Recoil**: Damped spring (2.4 Hz, damping 0.42, ~23% overshoot) for scale and position over 0.8 s, plus a decaying ±8–10° wobble pivoting on the pin's tip.
- **Journey Replay**: The path dims to gray and fills in with activity colors behind the moving marker, which is the person's PhotoPin with a 20 activity badge (stepping, rolling) and a dark speed capsule on the head's upper-right rim; the other pins merge into it while it plays and split back out when it pauses or stops; the sheet collapses to a compact player whose location line slides to each new place.
- **Map Animations Off the Style**: Anything that moves every frame (merging/splitting pins, the replay marker) is a native view over the map, never a per-frame GeoJSON update.
- **Activity Badge Morph**: Animated crossfade + scale transition when a member transitions between stationary, walking, and driving.
- **Bubble Map Studio**: Translucent radar circle smoothly interpolates radius in real time with slider changes + tactile haptic ticks.
- **Path History**: everything the server keeps ("last 30 days"), arranged into journeys under day headers; a selected journey and its replay take the place of a range picker or timeline scrubber.

## Adaptive Tablet Layouts

- **Phones (`Compact` / iPhone)**: Bottom navigation bar + full-bleed map + multi-detent draggable bottom sheet (collapsed peek / half list / expanded detail).
- **Tablets (`Medium`/`Expanded` on Android; `horizontalSizeClass == .regular` on iPadOS)**:
  - Persistent left navigation rail (`NavigationRail` / iPad split sidebar) + docked `360pt/dp` friends/groups/bubbles panel beside the full-bleed interactive MapLibre map.
  - Right-side inspector sheet for Member Path History & Bubble Editor so the map remains fully visible and interactive in both portrait and landscape orientations.
