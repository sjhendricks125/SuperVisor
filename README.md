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

Copy `supervisorAPI/.env.example` to `supervisorAPI/.env` and configure the API
without committing that file:

```text
SUPABASE_URL=https://<project-ref>.supabase.co
SUPABASE_SERVICE_ROLE_KEY=<server-only secret>
HOST=127.0.0.1
PORT=3000
NODE_ENV=development
DEVICE_ENROLLMENT_AUTO_APPROVE=false
```

`SUPABASE_URL` must be an HTTP or HTTPS origin without credentials, a query
string, or a path. Production requires HTTPS. The service starts only when the
URL, service-role key, host, and port are valid.

Automatic approval is accepted only with `NODE_ENV=development` or `test`.
Production must omit it or set it to `false`, then approve a pending enrollment
through a trusted administrative process. `SUPABASE_SERVICE_ROLE_KEY` must
never be placed in Android, a Gradle property, a source file, or an API
response.

## Supabase setup and migrations

The API is the only application service with privileged access to remote
telemetry. `anon` and `authenticated` cannot read or modify application tables;
the Supabase service-role key is kept only in API runtime configuration.

Install and authenticate the Supabase CLI, then link the API's `supabase`
directory to the intended project:

```powershell
Set-Location supervisorAPI
npx supabase login
npx supabase link --project-ref <project-ref>
npx supabase migration list --remote
npx supabase db push
```

Run `db push` against the intended environment only after reviewing the
migration list. The `20261206164000_remote_telemetry.sql` migration intentionally
sorts before the existing contacts and enrollment migrations so an empty
project can be created from versioned schema alone. It is also safe for the
current project because table, index, and foreign-key additions are
idempotent. The migration stops without changing rows if a populated
`user_id` does not reference an `auth.users` row or if a required ownership
change cannot be applied.

The sync-key migration preserves nullable legacy rows and unique-index checks.
It stops without changing data when duplicate populated
`(user_id, device_id, client_record_id)` values exist. Reconcile those rows
before rerunning. Telemetry for a deleted Supabase user is deleted by the
foreign key cascade; deletion behavior for individual devices remains an
explicit product and retention decision.

After deployment, start the API from `supervisorAPI` with:

```powershell
npm run build
npm start
```

`GET /health` is process liveness only. `GET /ready` performs one low-cost
Supabase readiness RPC that verifies the expected application tables and
API-required columns are available. Readiness returns
`200 {"status":"ready"}` when the database is ready and
`503 {"status":"not_ready"}` without exposing credentials, SQL, or provider
details when it is not.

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
failure rather than sending an incomplete snapshot.

## Operational decisions still required

No remote retention period is implemented. The deployment owner must define
periods and deletion criteria for location pings, battery pings, installed-app
snapshots, app-change events, notification sender logs, contacts, and deleted
users or devices. Implement those decisions through versioned SQL and scheduled
jobs after legal, privacy, and product requirements are approved.

Production enrollment also requires an identified owner and trusted approval
workflow for pending devices. Revocation affects the next sync request but does
not itself decide whether previously uploaded telemetry should be deleted.
