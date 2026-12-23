# SafeSphere REST contract

The current Android client uses `/api/v1`. See the [generated OpenAPI specification](openapi.json) or open `/swagger-ui/index.html` on the running API. All former routes remain available. A successful emergency response confirms server acceptance only.

## Versioned resources

| Method and path relative to /api/v1 | Use |
|---|---|
| POST auth/register, auth/login, auth/reset, auth/refresh, auth/logout | Account and session operations |
| GET or PUT users/me, POST users/me/pair | Profile and single-use pairing code |
| PUT or DELETE devices/me | Register or remove the current push device |
| GET or POST contacts, GET, PUT or DELETE contacts/{id} | Owner-scoped contact management |
| POST contacts/{id}/verify | Consume the second account's pairing code |
| GET or PUT rule | Delay before contacting the next priority |
| GET or POST emergencies, GET emergencies/{id} | List, submit or inspect a UUID |
| PATCH emergencies/{id}/status | Only RESOLVED. Provide kind and occurredAt as well when closing a locally queued UUID before upload |
| POST emergencies/{id}/resolve | Resolve an existing alert |
| POST emergencies/{id}/locations | Newer authorized point. Previous fix is archived. Repeating the same timestamp is idempotent |
| GET or POST emergencies/{id}/deliveries | Get channel results or report a handset SMS state |
| GET or POST emergencies/{id}/acknowledgements | Owner reads receipts. Eligible paired recipient acknowledges |
| GET inbox, POST ack | Read incoming alerts or consume a text code |
| POST safety-timers, GET safety-timers/active, GET safety-timers/{id} | Arm, list active or retrieve one timer |
| POST safety-timers/{id}/check-in, /cancel, /close | Mark safe, cancel or send the legacy CloseTimer body |
| POST relay/devices, DELETE relay/devices/me | Enroll or revoke the current session's device |
| POST relay/messages | Forward a base64 encoded signed envelope in packet. Its authenticated enrollment determines ownership |
| GET relay/messages/{id}, POST relay/messages/{id}/ack | Origin or gateway inspects the backend receipt. The gateway alone confirms receipt |

Keys and packets use standard Base64 with no line breaks. Device enrollment accepts an X.509-encoded EC public key in publicKey and returns certificate, issuer, server and expires. The relay packet format and validation live in shared/src/main/java/com/safesphere/wire/RelayPacket.java. Gateway responses contain id, acceptedAt, ackAt and hops. Repeating the same packet creates no extra emergency. A gateway acknowledgement never acknowledges on a contact's behalf.

## Legacy routes

Use the configured origin without a path prefix. Send JSON as `application/json`. Authenticated requests carry `Authorization: Bearer ACCESS_TOKEN`. UUIDs are strings, IDs for contacts and accounts are positive integers, time values are UTC Unix milliseconds. Successful calls return 200, with an empty body where noted. All routes are authenticated except health, registration, login, recovery, rotation, and code acknowledgement.

| Method and path | Request | Result |
|---|---|---|
| GET /health | — | `{"status":"up"}` |
| POST /auth/register | email, name, password | Tokens including one-time recovery key |
| POST /auth/login | email, password | Tokens |
| POST /auth/refresh | refresh | Replaces both tokens |
| POST /auth/reset | email, code, password | Replacement recovery code, all sessions revoked |
| POST /logout | — | Revokes this session and removes its device, empty |
| GET /me | — | Profile |
| PUT /me | name | Updated Profile |
| POST /me/pair | — | Single-use code for linking to another person's contact, valid 10 minutes |
| PUT /devices/me | token | Register or replace this session's FCM token, empty |
| DELETE /devices/me | — | Disable push for this session, empty |
| GET /contacts | — | Ordered Contact array |
| POST /contacts | ContactInput | New Contact |
| PUT /contacts/{id} | ContactInput | Updated Contact |
| DELETE /contacts/{id} | — | Remove active contact and clear identifying fields, empty |
| GET /rule | — | `{"seconds":120}` initially |
| PUT /rule | seconds, 30–3600 | Saved interval |
| POST /alerts | CreateAlert | Detail for this owner and UUID, idempotent |
| GET /alerts | — | Summary array, newest first |
| GET /alerts/{id} | — | Detail with location, attempts, next escalation and timeline |
| POST /alerts/{id}/resolve | — | Stop escalation, return Detail |
| POST /alerts/{id}/sms | contactId, codeHash, status | Record a handset report and return Detail |
| GET /inbox | — | Active escalations for paired recipient, each with alert Summary, sender name and nullable location |
| POST /inbox/{id}/ack | — | Acknowledge as the paired contact, empty |
| POST /ack | code | Consume a valid SMS bearer code, empty. Does not return alert details |
| POST /timers | id, dueAt | Timer. Future deadline within 24 hours, one active per owner |
| GET /timers | — | Armed Timer array |
| GET /timers/{id} | — | Timer |
| POST /timers/{id}/close | state of SAFE or CANCELLED | Timer. An expired incident is also resolved |

## Request and response fields

- Profile has `id, email, name`. Tokens has `profile, access, refresh, recovery`. Code responses have `code`. Access tokens are signed JWTs with a revocable server session. Refresh and recovery values are opaque. Access lasts 15 minutes and each rotated refresh lasts 30 days. On 401, refresh once with the current refresh token, save both replacements atomically, then replay. Sign in again if rotation fails.
- Names are 1–70 nonblank characters, email up to 160. Passwords are at least 10 characters on registration or reset and no more than 72 UTF-8 bytes. Profile rename changes the display name.
- ContactInput has `name, phone, priority, pairCode?, unpair?`. The phone starts with + and has 8–15 digits, first nonzero. Priority is 1–99. Maximum 20 contacts per account. A new code replaces the association. Set unpair to true to remove it. Contact has `id, name, phone, priority, paired`.
- Timer has `id, dueAt, state, graceSeconds`. Possible states are ARMED, SAFE, CANCELLED and EXPIRED.
- Summary has `id, kind, state, occurredAt`. Server states are SUBMITTED, ACKNOWLEDGED and RESOLVED. PENDING, FAILED and RESOLUTION PENDING are local queue states.
- Detail has `alert, location, nextAt, attempts, history, acknowledgements`. Nullable location contains `latitude, longitude, capturedAt, accuracy`. Nullable nextAt is the next scheduled escalation. Each attempt contains `contactId, name, channel, status, updatedAt`. History entries contain `entry, createdAt`.
- For SMS generate a fresh random code per send, put it in the SMS and submit the lowercase hex SHA-256 digest as codeHash. Supported handset states are ATTEMPTED, COMPOSER_OPENED, ACCEPTED, SENT, REPORT_UNKNOWN, FAILED and DELIVERED. The server records the device report as supplied, separately from authenticated inbox or code acknowledgement. A code can stop a single open incident. A contact must wait for sync if the originating phone is offline.
- An alert location can be omitted. A retry with the same ID can fill a missing location on a submitted alert. Reuse the same ID for all retries and the corresponding expired timer. A normal SOS uses a new ID.

### Example CreateAlert for an isolated account

```json
{
  "id": "73de6b8d-b45d-4a80-a46a-628d23b699c9",
  "kind": "SOS",
  "occurredAt": 1797980400000,
  "location": { "latitude": 37.422, "longitude": -122.084, "capturedAt": 1797980400000 }
}
```

Use current times and a fresh UUID for a new incident. Do not send examples to a live account with real contacts.

## Failure handling

Most failures return `{"message":"..."}`. Some authentication and throttling responses have empty bodies. A 400 means invalid data, 401 requires a valid session, 404 includes resources outside the caller's scope, 409 indicates a state or uniqueness conflict, 429 requests backoff, and 5xx calls for a retry with the same UUID. A timeout leaves the outcome unknown. User-specific POST limits are 12 per minute across alert creation and timer activation. Authentication and public acknowledgement have separate 30-per-minute IP/path limits. These limits are in-memory, per API instance. See [architecture](ARCHITECTURE.md) before deployment.
