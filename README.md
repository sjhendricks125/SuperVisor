# SuperVisor

## API Usage 

| Google Play services Location API (Fused Location Provider) | Obtains the device's current location using high-accuracy priority. |
| Android framework location and permission APIs | Checks fine/coarse location permission and whether system location services are enabled. |
| Android foreground-service and notification APIs | Runs periodic location monitoring as a location foreground service with an ongoing notification. |
| AndroidX Room | Stores location pings locally in the app's SQLite database. |
| AndroidX WorkManager | Schedules authenticated API sync and retention work every 15 minutes when a network is available. |
| Contacts | Android ContactsContract API | Retrieves contact names and phone numbers stored on the device. |
| Contacts | Android ContentResolver API | Queries the device's contacts provider. |
| Battery | Android BatteryManager and sticky ACTION_BATTERY_CHANGED broadcast. | Reads Battery Details |

## Authentication design

The Android client uses one-time Supabase OAuth enrollment followed by a
server-issued device credential:

1. A supervisor signs in through a configured Supabase OAuth provider using
   authorization code flow with PKCE. The short-lived Supabase access token is
   used only to call `/api/v1/devices/enroll` and is not retained by Android.
2. The API validates that Supabase user token, binds a random device ID to the
   user, creates a random 256-bit credential, stores only its SHA-256 digest,
   and returns the credential once.
3. Android encrypts the credential with an AES-256-GCM key held in
   `AndroidKeyStore`. The encrypted preference, OAuth verifier, local
   databases, and opt-in settings are excluded from Android backup and device
   transfer.
4. Each `/api/v1/sync` request uses `Authorization: Device <credential>`.
   The API resolves the user from the active server-side enrollment rather
   than trusting the request's device ID or any identity embedded in the APK.
5. Every local record is stamped with the server enrollment ID that owned it
   when collection occurred. Previously queued local records remain quarantined
   and cannot be uploaded under a newly enrolled user, even if the device clock
   changes. A re-issued credential for the same server enrollment continues to
   own the same local records. Re-enrolling the same device ID for a different
   Supabase user revokes the previous user's enrollment on the server.

Pending or revoked enrollments cannot sync. Clearing or resetting Android app
data removes local authorization and requires a fresh OAuth enrollment.
Installing on a replacement phone therefore never inherits the old device
credential. A stolen unlocked phone still requires server revocation; local
encryption protects extraction but does not protect data while a phone is
unlocked.

## Configuration

API environment variables:

```text
SUPABASE_URL=https://<project-ref>.supabase.co
SUPABASE_SERVICE_ROLE_KEY=<server-only secret>
HOST=127.0.0.1
PORT=3000
NODE_ENV=development
DEVICE_ENROLLMENT_AUTO_APPROVE=true
```

Automatic approval is accepted only with `NODE_ENV=development` or `test`.
Production must omit it or set it to `false`, then approve a pending enrollment
through a trusted administrative process. `SUPABASE_SERVICE_ROLE_KEY` must
never be placed in Android, a Gradle property, a source file, or an API
response.

Android reads these non-secret deployment settings from the ignored
`supervisorclient/local.properties` file or Gradle properties:

```properties
API_BASE_URL=https://api.example.test
SUPABASE_URL=https://<project-ref>.supabase.co
SUPABASE_PUBLISHABLE_KEY=<Supabase publishable/anon key>
SUPABASE_OAUTH_PROVIDER=<configured Supabase provider name>
```

The OAuth provider is intentionally not hard-coded because it was not selected.
Configure the provider in Supabase, set the same provider name used by the web
supervisor sign-in, and allow this Android redirect URL:

```text
supervisorclient://oauth/callback
```

The app displays a configuration error rather than falling back to a different
provider or attempting to embed a privileged credential.

## Enrollment and revocation API

The following routes use a Supabase `Authorization: Bearer <access-token>`
header and are intended for the supervisor/web application:

| Route | Purpose |
| --- | --- |
| `POST /api/v1/devices/enroll` | Create or rotate a user/device enrollment and receive its one-time device credential. |
| `GET /api/v1/devices` | List the authenticated user's active, pending, and revoked devices without exposing credential hashes. |
| `DELETE /api/v1/devices/:deviceId` | Revoke the authenticated user's device enrollment. The operation is idempotent. |

Revocation affects the next sync request. Previously uploaded data is not
automatically deleted; implement deletion retention policy separately in the
data-management layer rather than conflating it with authentication revocation.

## Data synchronization

`POST /api/v1/sync` includes location, battery, installed-app, app-change,
notification-sender, and optional contact data. It is capped at 1,000 total
rows. Installed apps and contacts are snapshots, while the other datasets are
queued and marked locally synced only after the API accepts the request.

Contact collection is active only after Android's contacts permission and the
explicit collection action. Notification sender collection is active only while
the app's switch and Android's Notification Access setting remain enabled.
Location collection still depends on Android runtime permissions and explicit
monitoring controls. A permission or product control is not an authentication
credential and is not treated as proof of consent for another person.

For this proof of concept, the deployment owner is responsible for establishing
the applicable authority for device, contact, and notification-sender data.
The application does not make a legal determination. Production deployment
should document purpose, audience, retention, access auditing, and a separate
policy for contacts and notification identities before enabling those
datasets.

Local event data is retained for 30 days. If the installed-app and contact
snapshots alone exceed the API row limit, the worker stops with an explicit
failure rather than sending an incomplete snapshot. Apply both Supabase
migrations before starting the API. The sync-key migration adds nullable-aware
unique indexes and deliberately stops, without deleting or rewriting rows, if
duplicate populated `(user_id, device_id, client_record_id)` keys already
exist.
