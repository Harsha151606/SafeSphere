# SafeSphere implementation checklist

The [audit](AUDIT.md) describes the starting checkpoint and plan. Each check below is scoped to the evidence in [results](RESULTS.md). Unchecked items require separate verification.

| Phase | Implementation | Verification |
|---|---|---|
| 0–1 | Source checkpoint, cold database backup, SQL dump, architecture and table audit | Inspected project and isolated QA schema |
| 2 | Backward compatible REST, DTOs, validation, OpenAPI, session-bound JWTs and Flyway | H2 and MySQL controller, persistence and security tests |
| 3–4 | Hilt ViewModel, Material theme, XML navigation, existing Compose screens, account and contacts | Emulator registration, refresh, profile, contact CRUD and paired authorization |
| 5–6 | SOS, activation guard, authorized location and Retrofit submission | Unit, injected GPS, UI, API update and resolution tests |
| 7–8 | Encrypted event bodies in Room, attempt history, WorkManager and network callback | Legacy migration, offline force-stop and same UUID synchronized |
| 9–10 | SMS composer, optional automatic route, callbacks, acknowledgement history | Synthetic failures, unknown result, OS delivery report and backend SMS code. Inbox receipt open |
| 11–12 | Configurable grace, check-in, cancellation, reminders, scheduler and contact escalation | Concurrent expiry and live timed escalation. Reminder display open |
| 13 | One-hop GATT, authenticated enrollment, encrypted packet, queue, expiry and receipt | Two-emulator radio drill, server-side ownership, malformed, replay and expiry cases |
| 14–15 | Revocation, ownership, validated inputs, deduplication, cancellation before upload | Backend tests, local UI, process restart, Android lint |
| 16 | XML device screens, deployment, guides, packaged APKs | USB loopback UI test, emulator suite and Docker smoke test |

## Verified in this environment

- [x] Run the existing Spring Boot API with MySQL, preserving the previous data.
- [x] Build Android and test default and USB configurations on the emulator.
- [x] Store an alert before sending, survive an offline process restart, synchronize once and record server state.
- [x] Verify a GPS sample reaches MySQL and a newer point replaces the prior fix without losing history.
- [x] Test peer storage, gateway upload and server acknowledgement as separate events.
- [x] Exercise timer claims, two contact priorities and acknowledgement.
- [x] Start the API and a separate MySQL instance with Docker Compose.

## Open acceptance checks

- [ ] Reinstall on an authorized physical phone and confirm the current APK's SMS in a consenting recipient's inbox. The prior phone trial covered another build.
- [ ] Complete the Bluetooth drill on two compatible physical phones and measure foreground range and battery behavior.
- [ ] Check reminder display, repeated foreground GPS updates, permission revocation and power restrictions on target devices.
- [ ] Configure real Firebase credentials and verify push receipt. Test push provider responses currently use a mock.
- [ ] Review release signing, TLS, deployment secrets, retention, SMS distribution eligibility and the relay protocol before production use. No release signing, public hosting or external repository publication was performed.
- [ ] If every screen must use only native XML widgets, the original Compose forms still need conversion. XML currently hosts navigation and screens, with native XML diagnostics and location layouts.
