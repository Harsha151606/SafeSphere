# SafeSphere
**Intelligent Offline-Resilient Multi-Channel Emergency Communication and Personal Safety System**

An Android client, Java 17 Spring Boot API and MySQL database. The existing `android/` and `backend/` projects compile the packet format from `shared/`. Keep all three folders together. See the [installation guide](docs/INSTALL.md), [implementation checklist](docs/CHECKLIST.md) and [test results](docs/RESULTS.md).

**Use only for supervised testing until validated on your devices and providers.** SafeSphere does not call emergency services. A server receipt, push provider acceptance or SMS send request does not prove a person has received or acted on an alert.

## Run locally on this Mac

Use a terminal inside the project root, the directory containing this README. The included script expects JDK 17, the MySQL 8 distribution at `/usr/local/mysql`, OpenSSL and curl. Both Gradle wrappers are included. The first build needs network access. No global Maven or Gradle installation is required.

```sh
cd "$HOME/Downloads/SafeSphere_SOS_SMS_Fix"
./scripts/run-local.sh
```

The launcher creates an isolated persistent database inside `.local/`, generates private development credentials, binds MySQL to 127.0.0.1 port 33460, runs Flyway, and starts the API on 127.0.0.1 port 8080. It leaves existing MySQL installations and schemas alone. Stop both processes with Control-C. To check setup and automatically stop, use `./scripts/run-local.sh --check`. Keep the project path short enough for a local MySQL socket. If using the ZIP, enter its extracted folder instead.

In another terminal, from the same project folder:

```sh
curl -fsS http://127.0.0.1:8080/health
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_HOME="$HOME/Library/Android/sdk"
cd android
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The health response should contain `"status":"up"`. Open **android** in Android Studio, choose JDK 17 for Gradle, install Android SDK platform 35 with Build Tools 35, select a Google APIs emulator running Android 8.0 or higher, and run the **app** configuration. The debug client connects to `http://10.0.2.2:8080/`. With only the intended emulator running you can also install with `./gradlew :app:installDebug`. The built APK is at `android/app/build/outputs/apk/debug/app-debug.apk`.

### Try a closed test

1. Register a test account. Store the one-time recovery key in a private password manager. The reset form takes the email, recovery key and a new password. It revokes existing sessions and returns a replacement key. No email delivery service is required.
2. On a second emulator, register a second account. Choose the profile avatar and **Generate link code**. On the first emulator, choose **Contacts → Add trusted contact**, use a fictional test number such as `+12025550101`, set priority 1 and enter the second account's code within ten minutes. Changing a number clears an existing link. Link codes associate an app account by consent. They do not verify ownership of a phone number.
3. Keep automatic SMS disabled and Firebase unconfigured. **One tap on SOS immediately records the event and starts transmission.** The alert details screen confirms the local record, location if available, REST state, channel attempts and timeline. There is no second confirmation delay.
4. Open the bell on the second account, refresh and acknowledge. The sender should see **Acknowledged** after refresh. **I'm safe** closes the incident. A second contact is escalated to after the configured delay if nobody acknowledges.
5. Set a short timer and check in, then let a separate timer expire. Keep the API and test devices running. Monitor **History** and **Inbox**. No real phone numbers are needed.

## Configure another backend

Use a dedicated empty MySQL 8 schema and a user with migration privileges scoped to that schema. Never point Flyway at an unknown existing production schema. For example, as a database administrator with MySQL 8.0.18 or later:

```sql
CREATE DATABASE safesphere CHARACTER SET utf8mb4;
CREATE USER 'safesphere'@'localhost' IDENTIFIED BY RANDOM PASSWORD;
GRANT ALL ON safesphere.* TO 'safesphere'@'localhost';
```

Keep the generated password private. Match the account host to the actual API host. Copy `.env.example` to `.env`, set `DB_PASSWORD`, provide `JWT_SECRET_BASE64` and `RELAY_KEY_DIR` and adapt the JDBC URL. The example requires TLS on MySQL. Use `sslMode=VERIFY_IDENTITY` and a trusted certificate for remote databases. From the project root:

```sh
chmod 600 .env
set -a
. ./.env
set +a
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
cd backend
./gradlew test bootJar
java -jar build/libs/safesphere-api-1.0.0.jar
```

The API applies [Flyway migrations V1–V3](backend/src/main/resources/db/migration) automatically and validates JPA mappings at startup. Add new versioned migrations for deployed systems. The development launcher always disables Firebase. Use the environment-based command above to enable it.

For a physical device on USB, enable debugging and use `adb -s SERIAL reverse tcp:8080 tcp:8080`, then build from `android/` with `./gradlew :app:assembleDebug -PapiUrl=http://127.0.0.1:8080/`. Install using `adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk`. Only the debug build permits HTTP on emulator or loopback addresses. Use a private test network and synthetic data during development.

For remote access, configure an HTTPS reverse proxy with a trusted certificate, keep the Spring process on loopback and forward requests to its private port. Alternatively use the Spring SSL environment settings in `.env.example` and bind only to the intended interface. Build with `./gradlew :app:assembleRelease -PapiUrl=https://your-api-host/`, substituting the real hostname, including the final slash. Use Android Studio's signed bundle workflow with your own protected signing key for distribution. No release credentials ship here.

## Communication and deployment

- **Default** builds contain no SEND_SMS permission. Open the SMS composer from an active alert and confirm manually. SafeSphere can only observe that the composer opened.
- **Opt-in** builds add `-PdirectSms=true` to the Android Gradle invocation. Automatic SMS also needs explicit Settings consent, runtime permission, compatible SMS service, a configured SIM and valid contacts. See [notifications and Firebase](docs/NOTIFICATIONS.md) before using it.
- **Paired contacts** have an in-app inbox even without Firebase. Without FCM they must check it manually. An unpaired contact needs a working SMS route. For a Bluetooth relay, open Settings → Connection checks on both devices, enable relay online and keep both apps open. See the [relay guide](docs/INSTALL.md).
- The [API reference](docs/API.md), [architecture diagram](docs/ARCHITECTURE.md), [test guide](docs/TESTING.md), and [completion checklist](docs/CHECKLIST.md) describe the implementation and its limits.

Do not share `.local/`, `.env`, device data, recovery codes, signing keys or Firebase credentials. Back up the database securely, define retention and erasure policies, set trusted proxy limits, and review platform and privacy requirements before deployment.
