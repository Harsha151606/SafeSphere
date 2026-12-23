# SafeSphere upgrade audit and sequence

Checkpoint d09fd0a, December 2026. Inspected all 60 tracked files and queried MySQL 8.0.46 on the project's local port. Private source, cold database and SQL backups precede the change.

* Android package com.safesphere.app. MainActivity.kt and Dashboard drive Compose functions in Accounts, Home, Circle and Design. Sphere.kt handles location, networking, workers and timers. Model, Api, Vault and SmsAlertSender cover the DTOs, encrypted preferences, Retrofit and phone reports. Existing tests cover a single connected UI path, location injection, radio outage and queue reload. The earlier Redmi trial recorded positive SMS reports and recipient confirmation. The previous build accepted simultaneous taps, did disk writes on UI, saved one location and had no BLE, grace window or Room ledger.
* Server package com.safesphere. Api.java maps health, auth, logout, me/pair, devices/me, contacts, rule, alerts, SMS, resolution, inbox, ack and timers. Full original paths and fields are in API.md. AccountService uses Members, Contacts and Sessions in Accounts.java. SafetyService and Dispatch use transaction-scoped JDBC, row locking and a push outbox. Security.java uses opaque access tokens. The existing services already implement CRUD, contact pairing, receipt tracking, timer claims and escalation. No duplicate live sender or API classes. The original patch is documentation only.
* Flyway V1 is installed. Tables are users, sessions, user_devices, trusted_contacts, emergency_alerts, emergency_locations, escalation_rules, escalation_events, notification_attempts, safety_timers, alert_acknowledgements, emergency_history and flyway_schema_history. Baseline totals are 17 users, 20 alerts (18 resolved), seven closed timers. Keep those tables and add versioned migrations. Never run the automated suite against these records.
* Gradle 8.11.1, AGP 8.9.2, Kotlin 2.2.21, SDK 35, JDK 17 and Boot 3.5.16. Missing Room, Hilt, XML navigation, Springdoc, JWT and deployment configuration require build changes. No attached devices or active Docker daemon at intake. No Git remote was configured.

## Plan and running checklist

1. [x] Inspect, back up, initialize Git and create independent MySQL QA schema.
2. [x] Extend backend/build.gradle, Security, Contracts, Api, AccountService, SafetyService, Dispatch and migrations. Test legacy and v1 paths, JWT revocation, timers, concurrent writes.
3. [x] Update android build scripts, manifest, MainActivity, screens and XML resources. Integrate Hilt, Navigation, Retrofit auth, SOS and location.
4. [x] Exercise Room, WorkManager, SMS callback handling, timer grace and escalation. Notification timing and carrier delivery remain separate device checks.
5. [x] Test authenticated enrollment, encryption, GATT, gateway forwarding and receipts between two emulator instances. Physical Bluetooth remains open.
6. [x] Run Android, MySQL, security and local deployment checks. See [results](RESULTS.md) and [remaining device checks](CHECKLIST.md).
