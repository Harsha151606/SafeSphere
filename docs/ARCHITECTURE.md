# Architecture and failure handling

```mermaid
flowchart LR
  UI[XML NavHost and Material screens] --> VM[Hilt Dashboard]
  VM --> E[CommunicationEngine]
  E --> L[LocalEmergencyStore]
  L --> R[(Room and Android Keystore)]
  R --> W[WorkManager and reconnect callback]
  W --> E
  E --> I[Retrofit InternetSender]
  I --> API[Spring Security and v1 API]
  E --> S[SmsSender]
  S --> SIM[SMS composer or permitted SIM]
  SIM --> C[Trusted contact]
  E --> B[RelayClient]
  B -->|BLE GATT| G[Nearby Room gateway]
  G -->|Encrypted message| API
  API --> DB[(MySQL 8)]
  DB --> T[Timer and escalation scheduler]
  T --> N[Inbox and optional Firebase]
  N --> C
  C -->|Code or authenticated acknowledgement| API
```

## Emergency lifecycle

```mermaid
sequenceDiagram
  participant Phone
  participant Room
  participant Peer
  participant Server
  participant Contact
  Phone->>Room: Save UUID and eligible contact snapshot
  Phone->>Phone: Request authorized location
  alt Online
    Phone->>Server: Create or retrieve the same UUID
  else No server response
    opt Automatic SMS allowed or user opens composer
      Phone->>Contact: Text with one-time acknowledgement code
    end
    opt Relay enabled and devices nearby
      Phone->>Peer: Signed encrypted packet
      Peer->>Peer: Verify certificate and persist
      Peer-->>Phone: Storage receipt only
      Peer->>Server: Forward with gateway authentication
      Server-->>Peer: Backend acceptance
      Peer->>Server: Confirm receipt
    end
    Phone->>Server: Retry original UUID on reconnect
  end
  Server->>Contact: Escalate to eligible contact
  Contact->>Server: Acknowledge
  Server-->>Phone: Status and acknowledgement history
```

## Ownership and storage

The filter checks a session digest, expiry, JWT signature, subject, audience and issuer. A previous opaque access value remains usable only for its existing short-lived session. Rotation replaces both token digests. Logout or password reset removes sessions and their relay enrollments. Pair codes demonstrate consent from the second account. Phone ownership is unverified.

Room indexes owner, installation, alert UUID, time, synchronization state and retry estimates. Keystore AES-GCM encrypts each event including contact snapshots, coordinates, text codes and responses. Channel transitions and scheduling metadata are readable by the app's private database. Encrypted preferences hold the session, preferences, contacts and timer. Import commits events to Room before clearing the legacy snapshot. Deleting app data loses local-only incidents and device keys.

The engine guards simultaneous taps, saves locally, and then attempts a location fix and transmission. Missing location does not block an alert indefinitely. Fused and platform providers race within eight seconds, with a maximum cached age of 30 seconds. New authorized foreground samples update the server about every 30 seconds. V2 preserves the latest fix in emergency_locations and older fixes in location_history. Stopping sharing prevents future samples. It cannot withdraw a message or a previously disclosed fix.

The backend serializes emergency creation and timer claims with an owner row lock. One active timer per account escalates after due time plus grace. The device may remind or attempt fallback. An offline timer cannot be monitored by the server until confirmed. WorkManager timing is approximate. Connectivity restoration bypasses existing exponential retry delays. Force-stopped apps need to reopen. A closed pending incident is registered as resolved on reconnect to prevent later relay replay. A cancellation that has not reached the server cannot stop a gateway already en route.

## Bluetooth scope

Foreground, one-hop store-and-forward. A server-issued ECDSA certificate binds a device public key to a random enrollment linked to an authenticated session. Android Keystore signs the envelope. AES-GCM protects the body with a new key wrapped for the server using RSA-OAEP with explicit SHA-256 parameters. No contact names or telephone numbers travel in the relay request. The peer sees timing, message UUID and a pseudonymous certificate. Identifiers may be linkable during the enrollment period.

GATT chunks contain total length and byte offset. The receiver checks the signature, one-hop limit and 15-minute window before queuing ciphertext. The receipt characteristic echoes the UUID after storage. It is a peer claim. Only an authenticated API result confirms server storage. The gateway cannot read another user's emergency. Duplicate UUIDs do not create extra incidents. The server checks authorization again and rejects packets signed by a revoked enrollment. Trust depends on enrollment over authenticated HTTPS in production. This protocol has no independent security review.

Relevant platform references include [BLE permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions), [GATT transfer](https://developer.android.com/develop/connectivity/bluetooth/ble/transfer-ble-data), [Android Keystore](https://developer.android.com/privacy-and-security/keystore) and [Android cryptography](https://developer.android.com/privacy-and-security/cryptography).
