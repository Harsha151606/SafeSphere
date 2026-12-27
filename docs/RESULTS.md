# SafeSphere verification report

The [27 December follow-up](QA_2026-12-26.md) describes the current 18 backend and 14 Android JVM cases, including timer retry conflicts and delayed SMS callbacks. Earlier counts below refer to previous runs.

> QA update, 26 December 2026: a new audit reran 16 backend tests on H2 and on an isolated MySQL schema, 11 Android JVM tests, Android lint and debug/test APK builds. All passed. Four Android instrumentation cases passed with app data reset between cases, followed by the synthetic GPS/SMS evidence case. The local timer/escalation/acknowledgement drill also passed. See [the QA update](QA_2026-12-26.md). The evidence table below is the original historical run, not the latest counts.


Recorded 24 December 2026, local development environment. The QA schema and emulator accounts used synthetic data. The first direct phone trial reported in the earlier conversation used a different APK. Its receipt is excluded from this build's results.

| Run | Observed evidence |
|---|---|
| Backend on H2 | 12 tests passed, no failures or skips |
| Same suite on isolated MySQL 8 | 12 passed. Includes JWT rotation and revocation, contact ownership, concurrent submissions, timer grace and claims, relay validation, cancellation before upload and API documentation |
| Android JVM | 11 tests passed. Covers permissions and routing, activation lock, retry estimates, SMS states, token replay after refresh and BLE framing |
| Android lint | Both debug configurations passed. Final lint output reported no issues |
| Android 37 emulator | 5 tests passed in 21.235 seconds. Exercised injected GPS and SMS callback cases, contact CRUD, timer check-in, legacy queue import, airplane-mode recovery and UI including diagnostics |
| USB build | 1 UI test passed over the reversed loopback port on the emulator in 7.742 seconds. Used an empty contact list |
| Offline process drill | Four phases passed. Saved offline, force-stopped, restored offline and confirmed one server record after reconnection |
| Scheduler drill | Observed primary then secondary inbox, acknowledgement, a single alert and resolution with the scheduler running |
| Bluetooth | Both instrumented emulator roles passed. The origin lost Wi-Fi and mobile data, transferred over GATT and observed a peer receipt. The gateway stored ciphertext, uploaded it and confirmed the backend receipt. After reconnecting, the origin checked the one-hop receipt and one alert UUID |
| SMS | Sender callbacks reached DELIVERED. A separate query found **zero matching messages** on the recipient emulator. Retried at default ports and with the full virtual number. Recipient delivery remains unverified |
| Docker Compose | Built the image, ran a new private MySQL container and Spring Boot bound to loopback, received a successful health response and stopped the test stack |
| Migration | Flyway installed V2 and V3. Checksums of all pre-existing columns in the original 12 application tables matched before and after. Preserved 17 users, 20 alerts and 7 timers |
| API | Live Springdoc exported 54 paths including 41 operations on 32 versioned paths. Checked bearer requirements on protected routes |
| Packages | Android signing checks passed on both debug APKs. SEND_SMS appears only in the USB SMS configuration supplied here |

## Failures and limits

The initial H2 migration encountered a foreign key dependency. The final migration retains the original latest-location key and archives previous fixes separately. The repeated server suites passed. An emulator startup timeout and a System UI dialog interrupted intermediate runs. The clean rerun passed all five tests. The default emulator and USB builds use the same application ID. Each replaces the other when installed. A debug build may retain earlier permission grants and user settings.

The original database received migrations only. Repeated tests accumulated records in a separate QA schema. The QA aggregate file includes all runs and is not a single-test count. The SMS callback reports can differ from an inbox result. No new physical phone test, live Firebase delivery, release distribution or independent security assessment was performed. See the [implementation checklist](CHECKLIST.md) for remaining work.

Raw case names, durations and redacted drill output are in [evidence](evidence/). For reruns see [testing](TESTING.md).
