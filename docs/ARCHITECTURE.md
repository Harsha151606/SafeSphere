# Architecture and failure handling

```mermaid
flowchart TD
    Home[Compose dashboard] -->|One tap| Queue[Keystore protected outbox]
    Timer[Safety timer] -->|Device deadline| Queue
    Timer -->|Arm or check in| API[Spring Security and REST]
    Queue -->|Current fix with consent| GPS[Fused location]
    Queue --> Router[Coroutine and WorkManager]
    Router -->|UUID and bearer token| API
    Router -->|No API or usable push| SMS{Automatic SMS allowed?}
    SMS -->|Yes| SIM[Android SmsManager]
    SMS -->|No| Compose[User opens SMS app]
    SIM -->|Sent and delivery reports| Queue
    API <--> DB[(MySQL and Flyway)]
    DB --> Scheduler[Timer and escalation scheduler]
    Scheduler -->|Ordered by priority| Inbox[Paired contact inbox]
    Scheduler --> Jobs[Notification attempts]
    Jobs --> FCM[FCM HTTP v1]
    FCM -->|Generic wake-up| Phone[Trusted contact device]
    Inbox --> Phone
    SIM --> Phone
    Compose --> Phone
    Phone -->|Inbox or SMS code acknowledgement| API
    API -->|Acknowledgement stops escalation| Scheduler
```

## Ownership and data

- `Api` receives validated records. The Spring filter authenticates an opaque access token and derives the owner from the session, never from the request body. `AccountService` uses Spring Data JPA for accounts, sessions and contacts. `SafetyService` uses transactional JDBC for the event ledger and outbox. Both use the same data source.
- `users` owns sessions, contacts, an interval, timers and alerts. Devices belong to sessions. A nullable recipient ID links an explicitly paired contact to an inbox. Contacts are ordered by priority then ID. Removal clears phone, name and association, retaining a tombstone for history.
- A UUID is both idempotency key and alert ID. The owner row is locked before creation, expiry, escalation and acknowledgement. The alert and a first escalation event are committed together. The unique alert/contact pair prevents repeated escalation to the same contact. An alert has at most one location and acknowledgement. The interval is copied at creation. The server uses current contact order at each escalation. The handset snapshots its list at activation and rechecks saved numbers locally before an automatic send.
- A timer and its resulting SOS share a UUID. Both phone and server can notice expiry. A server check-in marks the timer SAFE or CANCELLED. A late check-in resolves an already expired alert. No call monitoring or inference from missed calls exists.
- FCM jobs have a database lease and up to three normal submission attempts. A provider response may be lost after sending, so transport retries cannot guarantee exactly-once device notifications. Acknowledgement and server alert creation are separate atomic operations. Outbound messages already in flight cannot be recalled.
- The phone stores encrypted, account-specific state and tokens using AES-GCM with [Android Keystore](https://developer.android.com/privacy-and-security/keystore). Work requests contain no coordinates or bearer credentials. One encrypted snapshot is suitable for small personal histories. Large deployments should paginate server history and migrate device history to a bounded encrypted database.
- The recovery key and rotating session tokens use independent secure random values. Only their SHA-256 digests are persisted server-side. BCrypt cost 12 protects passwords. A recovery reset invalidates existing sessions. A lost recovery key cannot be recovered by email. Email is a login identifier and is not independently verified.

## Safety boundaries

A local record can survive app restart and lost connectivity. Android may defer WorkManager under power restrictions, force-stop or network loss. The server independently monitors timers only after registration succeeds. When offline, a check-in for a synced timer or alert is queued, and server escalation can continue. An offline phone cannot observe remote acknowledgements or another device's contact changes. Keep one sending phone per account for controlled trials.

A one-shot fix races the Android location providers and fused location service with an eight-second budget and up to 30 seconds of cached age. With consent, missing fixes are retried during the first two minutes, and a newly obtained point can fill an existing alert without changing its UUID. A default-network callback triggers immediate queue processing when a route returns, alongside persistent WorkManager retries. The location may be absent for permission denial, unavailable Play Services, background expiry or no fix. An alert still proceeds. Coordinates go only to the API and intended recipients in SMS or the paired inbox. A maps URL exposes coordinates to the maps provider if opened. FCM carries no identity or coordinates.

API rate limits are per process. Use shared limits at the edge for multiple replicas, authenticate database TLS, protect backups and credentials, restrict logs and monitor queued and failed alerts. No external security audit, production load testing or regulatory approval is implied.
