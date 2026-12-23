# Feature and verification checklist

The supplied folder and adjacent ZIP held a standalone SMS sender and patch notes. There was no full Android Studio project, Spring source or MySQL schema to upgrade. Both applications were added to the supplied directory. The original two files are preserved for reference outside the active source sets. No existing production database was touched.

## Tested locally

| Status | Area | Evidence |
|---|---|---|
| Passed | Spring Boot 3.5.16, Java 17, Gradle 8.11.1 | Executable JAR built, loopback health returned up, independent startup script check passed |
| Passed | MySQL 8.0.46 and Flyway | Isolated MySQL schema, migration, JPA validation, eight backend tests passed. The same eight also passed on H2 |
| Passed | Authentication, sessions, recovery and logout | Server tests include invalid credentials, rotation replay, recovery reuse and revocation |
| Passed | Trusted contacts, location, ownership, timers and acknowledgement | Service tests, real Android client requests, isolated persistence |
| Passed | Idempotency, retry and escalation | Four concurrent submissions produced one alert. Real timer drill reached primary, then secondary, then stopped on acknowledgement |
| Passed | Android build and lint | Default debug and opt-in direct debug APKs compiled. Unsigned release compiled with an example HTTPS origin. Debug lint reported no issues |
| Passed | Permission separation | Manifest inspection showed SEND_SMS only in the opt-in APK |
| Passed | Five local Android tests | Routing gates, queue, SMS state transitions, priority and token refresh |
| Passed | Four device tests, API 37 emulator | Compose happy path, live server round trip, encrypted restoration, airplane mode/reconnection, injected GPS, simulated SMS failures and acknowledgement |
| Passed with simulations | Notification tracking | Simulated handset callbacks and mock FCM provider acceptance, retry and opt-out. No real emergency messages were sent |

## Implemented with remaining verification

- [x] Splash, login, registration, recovery, profile, dashboard, contacts, timer, settings, history, inbox and alert details. The SOS details screen confirms activation immediately after the tap.
- [x] Server audit events, per-account database authorization, token storage, optional Firebase registration, SMS composer, direct SMS variant and retry queue.
- [ ] Manually verify every screen and accessibility setting across physical devices, fonts and sizes. The automated UI test covers a selected path.
- [ ] Validate actual carrier submission and positive delivery reports, SIM selection and denied permission behavior on the target phones. The original real-world SMS failure cannot be reproduced from a helper alone.
- [ ] Configure and verify real Firebase credentials, push reception, token rotation and notification permission on target devices.
- [ ] Validate background timing, reboot behavior, battery restrictions, location accuracy, connectivity transitions and reliability in the intended operating environment.
- [ ] Supply a trusted HTTPS deployment, private release signing credentials, applicable SMS distribution approval, monitoring, backups, privacy/retention controls and security review. The unsigned example build is for compilation verification.
- [ ] Nearby-device relay is future work, explicitly unavailable in the UI. No call monitoring or automated dispatch to emergency services is included.

**Readiness:** suitable for controlled local integration testing. Real-world emergency delivery and response times have not been certified. See [testing](TESTING.md) for the verification procedure.
