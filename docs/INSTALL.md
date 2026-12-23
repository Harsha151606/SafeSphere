# Installation and deployment

Use the project root. Keep android, backend and shared together. Use JDK 17, Android SDK 35 and MySQL 8. Protect existing data and credentials before upgrades. Back up the entire private .local directory while MySQL is stopped or make a consistent SQL dump. V2 and V3 are additive. Never change the checksum of an applied migration.

## Mac development

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
./scripts/run-local.sh
```

The launcher starts the project database and Spring Boot. Leave this terminal open. Health is at http://127.0.0.1:8080/health. Open the android folder with Android Studio or build in a second terminal.

```sh
cd android
./gradlew :app:assembleDebug
adb devices
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
```

The emulator uses 10.0.2.2. For an authorized USB phone, choose its serial shown by adb. Build the USB version with the following commands or install the supplied USB debug APK after setting up the reverse tunnel.

```sh
export SERIAL='replace-with-your-device-serial'
adb -s "$SERIAL" reverse tcp:8080 tcp:8080
./gradlew :app:assembleDebug -PapiUrl=http://127.0.0.1:8080/ -PdirectSms=true
adb -s "$SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$SERIAL" shell am start -n com.safesphere.app/.MainActivity
```

If a signature mismatch occurs, preserve app data and rebuild with the original signing key. Avoid uninstalling a device with pending SOS records. Recreate the reverse tunnel after reconnecting USB. Debug loopback is for testing. The USB APK uses ordinary SOS wording. Automatic SMS may already be enabled from an earlier install. Verify settings before pressing SOS. Check the recipient list and obtain consent. No external service is contacted by the test scripts except the configured local API and virtual handsets.

## Bluetooth and timer check

1. Use the same backend on both devices. Sign in to different accounts. In Settings → Connection checks, enable Bluetooth relay while online and grant Nearby devices. Older versions need location permission for scans. Verify Listening. Leave both apps open. Renew enrollment by toggling relay after expiry or a server key change.
2. Use a dedicated synthetic account on the sender. Disable automatic SMS. Disable Wi-Fi and cellular data on the sender while keeping Bluetooth enabled. Disconnect any USB reverse tunnel that could give that phone internet access. Keep the gateway online.
3. Trigger one test and inspect the peer storage result. Reconnect the sender and confirm the UUID in History. A receipt from the gateway is distinct from a contact response. For the two-emulator drill see [testing](TESTING.md).
4. Configure Contacts and the escalation interval. Under Timer choose duration and 0–900 seconds of grace. Confirm ON SERVER before relying on the server scheduler. Enable reminders in the timer screen. Check in or cancel, and verify the server confirms the action.

## Isolated Docker deployment

```sh
bash scripts/prepare-deployment.sh
docker compose up --build -d
docker compose ps
curl -fsS http://127.0.0.1:18080/health
docker compose down
```

The script builds the executable JAR and generates missing secret files under .local/deploy. Back them up securely alongside the mysql_data and relay_keys volumes. Compose runs the API as UID 10001 and publishes only loopback port 18080. MySQL has no published port. Compose creates a separate database. Import existing data only through a reviewed backup/restore. Avoid deleting volumes on shutdown. For a sourced installation, use a secrets manager and ensure the API can read its two mounted secret files. Only one instance should initialize the persistent relay key directory. Share the same JWT and relay keys across replicas.

For remote deployment, terminate HTTPS with a trusted certificate, restrict access to the database and documentation, set proxy request limits and configure monitoring, backups and retention. Supply a real HTTPS endpoint at build time. Build a signed app bundle in Android Studio with your private release key. The release build rejects plain HTTP. Review [notifications](NOTIFICATIONS.md) before opting into FCM or automatic SMS. No Firebase credentials, signing keys, database password, personal data or cloud deployment are included.
