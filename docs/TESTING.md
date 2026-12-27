# Reproducible verification

Use generated accounts in a **dedicated test database**. Do not load real contacts, service credentials or a production URL. The automated Android runs expect the ordinary debug variant with Firebase absent and automatic SMS unavailable. Test phone numbers are synthetic. No automated test invokes a carrier or sends an FCM request.

## Backend

From the root in a JDK 17 shell:

```sh
cd backend
./gradlew test bootJar
```

The default suite runs Flyway against H2 in MySQL mode. To test MySQL itself, create a separate, empty MySQL schema named `safesphere_test` and a test user with privileges only there. Export its password as `TEST_DB_PASSWORD` privately, then run:

```sh
export TEST_DB_URL='jdbc:mysql://127.0.0.1:3306/safesphere_test?sslMode=REQUIRED'
export TEST_DB_USER=safesphere_test
./gradlew test
```

The suite inserts test rows and exercises the scheduler. It must never use a live schema. Review `backend/build/reports/tests/test/index.html`. Repeated runs use random email addresses and UUIDs. To inspect persistence with a MySQL client, use aggregate checks that avoid printing personal data:

```sql
SELECT version, success FROM flyway_schema_history;
SELECT state, COUNT(*) FROM emergency_alerts GROUP BY state;
SELECT channel, status, COUNT(*) FROM notification_attempts GROUP BY channel, status;
SELECT COUNT(*) FROM alert_acknowledgements;
SELECT alert_id, contact_id, COUNT(*) FROM escalation_events
GROUP BY alert_id, contact_id HAVING COUNT(*) > 1;
```

The final query should return no rows. With the local API running and Firebase disabled, from the project root run `python3 scripts/test-escalation.py` for an actual timer expiry, 30-second escalation interval and acknowledgement. It creates three isolated accounts without any devices. Allow roughly one minute.

## Android tests

From `android/` with SDK 35 and JDK 17:

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
```

Use a fresh, disposable Google APIs emulator only. The USB build UI test can also run there with an explicit reverse tunnel, the UiTest class filter and the usb flag set to true. Start the API on 127.0.0.1 port 8080 using the development launcher in a separate terminal. Keep the Android test app signed out. Make sure no `google-services.json` file is installed. Use `adb devices` to identify the correct emulator. In the commands below replace the serial with the one shown. The optional offline test briefly enables airplane mode and restores connectivity. The evidence test grants location permission on the emulator and injects a simulated position and broadcast results. It does not send an SMS.

```sh
export PATH="$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_SERIAL=emulator-5554
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb emu geo fix -122.084 37.422
adb shell am instrument -w -e offline true -e evidence true com.safesphere.app.test/androidx.test.runner.AndroidJUnitRunner
```

Expect five main tests. The optional RecoveryDrill and RadioDrill require separate invocations. Without the two optional flags, the radio and injected GPS cases are skipped. Use a new emulator if an interrupted run left an account signed in. The device tests enforce a local test origin and prohibit direct SMS or Firebase. The default application disables screen capture on sensitive screens.

| Automated suite | What it verifies |
|---|---|
| FlowsTest, 18 tests on each database | Login, registration, recovery, refresh and revocation, contact ownership, validation, CRUD, alert idempotency including concurrency, location persistence, SMS state ordering, inbox access, acknowledgement, mocked push failure/retry/acceptance and opt-out, timer retries with matching and conflicting schedules, escalation, rate limits |
| PolicyTest, 8 tests | Permission gates, phone syntax, queue order, retry suppression, escalation, distinct provider and acknowledgement states, SMS length and status ordering, token refresh and replay |
| LiveTest | Android Retrofit → Spring → MySQL, encrypted state reload, denied routes, contact updates, timer check-in, submitted and resolved states |
| NetworkTest | Airplane mode leaves a durable pending record, connectivity resumes WorkManager, one server record |
| EvidenceTest | Injected position reaches MySQL, synthetic sent result, missing delivery PDU and radio failure stay distinct, SMS code acknowledgement |
| UiTest | Actual Compose registration, recovery dialog, dashboard SOS, submitted state, safe resolution, timer page, settings and logout |

## Physical device and provider acceptance

These checks require authorization, eligible devices and consenting test recipients. They have not been run with a live SIM or Firebase project.

1. Connect a dedicated test phone over USB using the README's port-reverse command, or use a test HTTPS deployment. Confirm the debug origin before entering credentials. Register a synthetic sender and paired recipient.
2. Deny location, enable approximate, then allow precise in separate runs. Check the location label, captured time and the latest fix and any archived points. Denial must not prevent submission. Turn off location services and repeat. Use only nonsensitive test places.
3. Keep automatic SMS off. Open a draft, inspect it and discard it. The only valid composer status is COMPOSER_OPENED. A Wi-Fi-only tablet or a missing SIM should never report a direct send.
4. For an authorized direct-SMS trial, use a carrier test setup or designated test SIM and only a consenting recipient who understands the drill. Disable Firebase or use an unpaired contact. Verify denied permission, then test an enabled route. Compare callback status with the recipient's device. Check radio-off and multi-SIM default selection. A missing report must never produce DELIVERED. A human entering the SMS code is a separate action.
5. With both internet and SMS unavailable, create a synthetic incident, background the app and restore connectivity. Verify one UUID across retries. Reboot while queued and repeat. Android [WorkManager delays are inexact](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work). A force-stopped app may need reopening.
6. Use two consenting paired accounts. Check in before expiry, then cancel and reset another timer. Let a separate timer expire. Verify a primary acknowledgement stops further escalation. Repeat without acknowledging to reach the second recipient. Inspect the history and server rows. Repeat with an offline check-in and observe the warning until the server confirms.
7. Configure [test FCM](NOTIFICATIONS.md). Verify notifications enabled, denied, rotated token and signed-out cases. Confirm a real notification on the receiver separately from provider acceptance. Verify the recipient can acknowledge only their own escalations.

Stop the test backend and emulator after the drill. Keep all test databases and build reports private.


### Process restart and two-device drill

Use two empty, disposable AVDs named QA on port 5554 and Gateway on 5556, both booted and signed out, with Bluetooth on. Use the same SDK and default debug APK for both. The drills check the names and ports before changing network state. Run these commands from the project root.

```sh
bash scripts/recovery-drill.sh
bash scripts/relay-drill.sh
```

RecoveryDrill stores the UUID, saves an SOS offline, force-stops the process, reopens it offline and verifies one synchronized record after restoring connectivity. RadioDrill disconnects data and Wi-Fi on the origin. It requires a storage receipt over GATT, an upload and server acknowledgement on the gateway and exactly one matching record on the origin. It fails if either emulator cannot perform its role.

### Virtual SMS delivery reports

The optional direct SMS drill uses synthetic emulator numbers. With the two AVDs above and the backend on port 8080, build both APKs with `-PdirectSms=true` and install them on QA. Run `bash scripts/recovery-drill.sh sms`. Check the receiving Messages inbox separately. A carrier status report and an actual inbox item are different evidence.

For an isolated debug test with two Android emulators, build with `-PdirectSms=true`. Use the virtual E.164 number `+1555521` followed by the recipient emulator's even console port (for example `+15555215584` for port 5584). The debug app converts the reserved virtual number to the console port when running on the Android emulator. Physical phones and release builds retain the original international address. A positive delivery callback is recorded as DELIVERED. Also inspect the recipient emulator's Messages inbox to independently verify receipt. Carrier delivery requires a consenting test contact and an active physical SIM.

### Isolated Android test package

For a dedicated test device or disposable emulator, use the optional Gradle init script below. It builds `com.safesphere.app.qa` and `com.safesphere.app.qa.test`. The ordinary application is separate. The script rejects direct SMS, a Firebase configuration, release tasks and non-loopback API URLs. The test expects no permissions, no saved session and no contacts. Keep the device unlocked. Use an isolated local SafeSphere backend with Firebase disabled and no production data.

From the Android directory with Java 17 and cached Gradle dependencies, run the following commands. Substitute the authorized test serial for DEVICE. Stop if a QA package is already present or a port mapping is already in use. No permission grants or app-data resets are needed.

```sh
./gradlew --offline --init-script ../scripts/qa-device.init.gradle -PapiUrl=http://127.0.0.1:8080/ :app:assembleDebug :app:assembleDebugAndroidTest
adb -s DEVICE shell pm list packages com.safesphere.app.qa
adb -s DEVICE reverse --list
adb -s DEVICE install -t app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s DEVICE reverse --no-rebind tcp:8080 tcp:8080
adb -s DEVICE shell am instrument -w -e qaDevice true -e class com.safesphere.app.DedicatedQueueTest com.safesphere.app.qa.test/androidx.test.runner.AndroidJUnitRunner
adb -s DEVICE shell am instrument -w -e qaDevice true -e class com.safesphere.app.DedicatedPhoneTest com.safesphere.app.qa.test/androidx.test.runner.AndroidJUnitRunner
```

If the UI runner starts but the phone stays on the home screen, keep it unlocked. While the second instrumentation command is running, use another terminal to bring only the isolated QA activity forward. Skip this step if the QA activity is already visible.

```sh
adb -s DEVICE shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n com.safesphere.app.qa/com.safesphere.app.MainActivity
```

Expect two separate runs, each reporting `OK (1 test)`. The first tests registration, a timer check-in, queue persistence, repeat submission, a single server record, resolution and logout. The second checks the visible registration, SOS with no recipients, resolution, timer navigation, connection checks and logout. Keep the phone unlocked and dismiss any installer screen before the UI test. The runner waits for enabled controls, selects the confirmation inside each dialog and verifies the resolved alert on the phone and server. A timeout is a failed check. If a run stops after login, remove only the temporary QA packages installed for that run and use a fresh installation before retrying. Do not clear or replace a pre-existing app. Never count an emulator pass as a physical-device result.

Remove only the test packages and reverse mapping created in this run. Rebuild the normal debug APK without the init script before any standard emulator drills.

```sh
adb -s DEVICE reverse --remove tcp:8080
adb -s DEVICE uninstall com.safesphere.app.qa.test
adb -s DEVICE uninstall com.safesphere.app.qa
```
