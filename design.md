# AUXI design system

This document is the implementation source of truth for AUXI's Android interface. It combines the brand and product requirements with the visual structure implemented in Jetpack Compose. Keep product states truthful and keep Send and Receive as the only primary destinations.

## 1. Product and visual philosophy

AUXI is a local file-sharing tool that should feel direct, private, and fast. Use neo-brutalist geometry and exposed structure, a Swiss editorial grid, Nothing-inspired subtraction and technical precision, and Dazed 100's expressive balance as art direction. Translate those influences into one system; do not imitate a source layout. The dark surface is the canvas. AUXI green and blue encode direction and status.

## 2. Inspiration and application

- **Neo-brutalism:** square controls, graphic planes, hard alignment, obvious actions.
- **Swiss/editorial:** asymmetric composition, deliberate scale contrast, concise metadata.
- **Industrial minimalism:** restrained surfaces, technical labels, meaningful state changes.
- **Dazed 100:** confident composition and expressive use of negative space.

Keep one distinctive visual event per screen: the directional arrow on Send and Receive, and the joining green/blue forms only while a real connection is being negotiated.

## 3. Brand colors

| Token | Value | Use |
| --- | --- | --- |
| `ink` | `#08090B` | Main background and text on bright controls |
| `surface` | `#111318` | Menus, dialogs, and restrained content surfaces |
| `send` | `#D9F36A` | Send state, outgoing transfer, active Send destination |
| `receive` | `#315FE8` | Receive state, incoming transfer, active Receive destination |
| `paper` | `#F2EDE2` | Primary readable text |
| `secondary` | `#92969D` | Metadata, inactive labels, secondary information |
| `line` | `#2B2E34` | Structural separator and inactive segments |
| `error` | `#E0736D` | Actionable failures and mismatch/destructive choices |

Never use green to indicate received data or blue to indicate sent data. Errors use text and an action, not only color.

## 4. Typography

Bundle **Space Grotesk** and **Space Mono** locally. Compose loads the included regular/medium Grotesk and regular/bold Mono resources; runtime font downloads are prohibited. Grotesk handles names, headings, and file labels. Mono handles state notation, IDs, counts, transfer details, and timestamps.

Use a restrained scale: 32sp section title, 20–23sp dialog/wordmark, 15–17sp content, 9–12sp technical labels. Use regular and medium Grotesk; regular and bold Mono only. Keep uppercase Mono labels short and legible. Font licenses are in `app/src/main/assets/licenses`.

## 5. Grid and spacing

Use a 4dp base rhythm. The primary horizontal inset is 20dp; compact item separation is 8–12dp; new groups start 20–28dp apart. Let the arrow and empty background create space; do not fill every scroll position. Apply the display cutout safe inset at the top and the system navigation inset at the bottom. Main content scrolls above the fixed navigation.

## 6. Geometry and components

Use rectangles and mostly square corners. Controls may use 0–4dp corners; do not use pill buttons, floating containers, decorative shadows, blur, or glow. Prefer spacing first, then one divider, then a flat surface only when grouping is necessary. Primary controls should be at least 48dp in their touch target even where the visible shape is smaller.

## 7. Header and overflow

The compact header places the existing AUXI logo at left, the AUXI wordmark and `public name // AX-xyz` nearby, and a three-dot overflow at right. The overflow contains **Transfer history** and **Customize my AUXI identity**. There is no tagline and no History destination in the bottom bar. The supplied cover artwork is exclusively the Android adaptive launcher icon; the small in-app logo remains the header mark.

## 8. Send screen

Send uses green and the outgoing arrow. The arrow lifts and scales down to make room for a square green `+` action. The native Android document picker supports multiple files and adding more files later. Show compact filename, type, size, and remove controls, plus an aggregate such as `03 FILES // 12.8 MB`. Show only peers actually matched across BLE and Wi-Fi Direct discovery. A peer row shows public name, short ID, and signal quality; the Send action stays unavailable until at least one file is selected.

## 9. Receive screen

Receive uses blue and the incoming arrow. `OPEN` starts foreground discovery and `AVAILABLE` is shown only after the BLE and Wi-Fi Direct discovery components report ready. Show a short waiting state. An incoming request blocks the screen with the sender's public name and short ID, offered filenames and sizes, a six-digit pair code, explicit **CODES MATCH** / **MISMATCH** choices, and save/accept or decline. Save/accept remains disabled until the receiver confirms the code.

## 10. Directional arrow

The arrow is a custom Canvas polygon rather than a stock icon. Send points outward (−45°); Receive rotates 180° to face inward (135°). Send uses a smaller form and a slight upward offset. Animate angle and size, keeping the mark above center and clear of surrounding copy. Do not place it inside a card or surround it with explanatory text.

## 11. Bottom navigation

The only primary destinations are **SEND** and **RECEIVE**. Render them as equal-width, joined rectangular panels with no gap, margin, pill, or floating background. The selected panel is green for Send or blue for Receive; the inactive panel is a flat dark surface. Extend the panels to the bottom edge and place their labels above the gesture inset.

## 12. Nearby device list

Show a peer only after its 64-bit AUXI ID is present in both recent BLE scan results and a Wi-Fi Direct DNS-SD record. Order by BLE RSSI. Show sanitized display name, derived short `AX-xyz` identifier, and a concise signal label. Never substitute Android device names, MAC addresses, guessed peers, or placeholder connected states.

## 13. File selection and transfer details

Use the Android system document picker and Storage Access Framework. Do not request broad storage access. Keep selected files as rows, not oversized cards. Stream data in bounded chunks; show phase, current file, current and total bytes, throughput, remaining time when measurable, and cancellation. The progress bar represents actual bytes. A file is marked complete only after the receiver checks its SHA-256 digest.

## 14. Transfer history

History is a secondary screen opened from overflow. Use compact rows with filename, direction, peer, result, byte size, and local timestamp. Completed, failed, and cancelled outcomes must remain distinct. Empty history is a single concise technical label, not a paragraph or illustration.

## 15. Public name and device identity

Persist an automatically generated random 64-bit AUXI device ID separately from the editable public display name. Limit and sanitize the public name to 24 printable characters; blank input falls back to `AUXI`. Publish the public name and a truncated public-key fingerprint through local DNS-SD. The custom name never becomes a cryptographic key. The short ID is an opaque convenience label, not a MAC address. Session ECDH key material is ephemeral and is not a durable trust identity.

## 16. Connection and transfer states

Discovery states: `IDLE`, `PERMISSION_REQUIRED`, `BLUETOOTH_REQUIRED`, `WI-FI_REQUIRED`, `LOCATION_REQUIRED`, `SEARCHING`, `DEVICE_FOUND`, and `FAILED`. Transfer phases follow the code's `TransferPhase`: `IDLE → CONNECTING → PREPARING → WAITING_APPROVAL → TRANSFERRING ↔ VERIFYING → COMPLETED`, with `FAILED` and `CANCELLED` terminal exits. Connection copy appears only after real Wi-Fi Direct or authenticated socket events. Show actionable settings links for radio, permission, and Location Mode failures; preserve an asynchronous error instead of replacing it with “searching.” Do not report success until encrypted transfer completion and receiver integrity verification have completed.

Either phone may become Wi-Fi Direct group owner. The group owner opens the local server socket and the client joins the group-owner address. Sender/receiver handshake roles remain explicit and independent of the network-host role. Vendor-specific negotiation still needs physical-device validation.

## 17. Microcopy and AUXI notation

Use this grammar consistently:

- **State:** uppercase word with a leading underscore, e.g. `_SEARCHING`, `_AVAILABLE`, `_WAITING`.
- **Relationship:** ` // ` between short metadata fields, e.g. `03 FILES // 12.8 MB`.
- **Identity:** `ID=AX-7K2`; never expose radio addresses.
- **Progress:** uppercase phase followed by filename and measured byte values.
- **Errors:** one plain sentence that says what failed and offers a next action, with error color plus text.
- **Success:** state what actually completed, e.g. `Transfer complete · verified`.

Use sentence case for natural-language instructions. Reserve underscores and separators for short technical labels; never add them as decoration.

## 18. Motion system

Use native Compose animation and light Canvas paths only. Arrow angle/size changes take 340–360ms with `FastOutSlowInEasing`. The Send plus control fades and expands in over 220–260ms. The connection artwork uses two separate flat-colored paths and a restrained 760ms ease-in-out/reverse loop only while a connection is active. Progress is data-driven, never animated ahead of bytes. Avoid ambient idle motion, springs, glow, particle fields, radar rings, and heavy rendering. Respect system animator scale and avoid essential motion-only feedback.

## 19. Accessibility

Provide meaningful content descriptions for the logo, arrow, and icon-only controls. Give every visible control a semantic button role and a 48dp or larger touch target. Keep text and controls readable at larger font scale; let content scroll. Pair every color-coded state with text. Announce errors and transfer phase changes through visible state text. Use system pickers and dialogs where possible, and keep code digits selectable/readable.

## 20. Performance and compatibility

Maintain `minSdk 26`; target the configured Android SDK. Keep BLE and Wi-Fi Direct discovery foreground-only and stop radio work when leaving its active destination or the app. Use lazy lists, bounded buffers, streaming file I/O, and lightweight Compose drawing. Do not add a background service or animation framework without a demonstrated need. A foreground transfer service and resumable transfers are future work; keep the activity open during transfers for this prototype.

## 21. Explicit anti-patterns

- No slogans, long obvious explanations, promotional splash screen, or third primary tab.
- No generic Material arrow, fake peer, simulated progress, or false connected/success state.
- No compulsory light mode, monochrome replacement of brand colors, pill controls, excess cards, gradients in UI chrome, shadows, blur, glow, or random symbols.
- No internet dependency for local transfer, broad storage permissions, NFC option that is not implemented, or cryptographic trust claims beyond the verified session.

## 22. Jetpack Compose implementation guidance

Keep semantic tokens in one Compose theme layer and keep radio/transfer state in the activity/coordinator layer. Make composables render state and call explicit actions; do not start discovery as a side effect of drawing a row. Use `LazyColumn` for variable lists, `WindowInsets` for navigation and cutout safe areas, and `animate*AsState` for the arrow. Use small, stable callback signatures, localized error states, and unit tests for protocol/state logic. Add screenshot or instrumentation coverage when an emulator/device is available.

## Current engineering boundaries

Local discovery uses BLE advertising/scanning plus Wi-Fi Direct DNS-SD and requires Bluetooth, nearby permissions, Wi-Fi Direct support, and Android Location Mode for the service discovery path. The app now detects Location Mode being off and offers system settings. The six-digit code is derived from the authenticated ECDH session, and both users must confirm a match before file bytes transfer. This session comparison mitigates an active interception attempt when users compare the same code; it is not a security audit or a persistent device trust store. NFC pairing, transfer resume, foreground service execution, and two-device verification are not implemented/verified in this build.
