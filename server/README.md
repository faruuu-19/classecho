> **Legacy development relay:** The Android 0.5 app now uses Google directly and stores its email outbox on the phone. This relay is retained only for migration/testing of older installs. New installs do not require a hosted service, a laptop, or USB forwarding. Do not start it for the phone-only app. Existing pending messages must be transferred and acknowledged before retiring a running legacy relay.

# Classroom email relay

Every teacher uses the same app: **Sign in with Google → choose a teaching class → review students and email → send**. The class list is loaded for the signed-in teacher, including sections and archived classes. Teachers never supply JSON credentials, create Cloud projects, or enter service addresses. Google credentials and the service address are configured once by the app developer.

In the lecture’s Email tab, tap Draft email. On-device Qwen receives token-budgeted transcript segments, teacher-edited notes, and event evidence, and returns English summary paragraphs with source IDs and short English event titles keyed by event ID. Validation rejects unknown source IDs, missing/duplicate events, unsupported numbers/dates, and placeholders. Exact dates are resolved from the recording date and timezone, with ambiguous/missing-year proposals explicitly confirmed by the teacher. Each event has Confirm/Edit and Remove controls. The sent message contains confirmed events first, then the reviewed English summary and recording link; the original transcript remains in its own tab.

Cached model output is keyed by a SHA-256 fingerprint of the transcript, notes, event evidence, lecture metadata, generation version, and model hash. Changing a source invalidates the cache. Long input is processed in token-budgeted batches without silently dropping transcript segments. A failed generation is labelled for review and cannot be sent as a completed summary; there is no raw-transcript fallback. Generation does not send mail. The teacher reviews the final message and recipients before explicit Send.

Sending uploads a WAV recording to that teacher's Drive, grants each reviewed recipient private reader access, queues separate Gmail messages, and schedules approved deadline reminders. No public link sharing or student-to-student recipient disclosure is used. Multiple teachers have separate sessions, tokens, teaching classes, and delivery histories.

## Google setup

Cloud project: `hallowed-ray-515918-k7` (ClassEcho).

1. Enable Classroom, Drive, and Gmail APIs in that project.
2. Configure Google Auth Platform branding and the OAuth audience. In testing mode, add the teacher account as a test user. School administrators may need to allow the app. Testing-mode Google refresh tokens can expire after seven days for these scopes; reconnect or complete the production OAuth review before relying on long-lived reminders.
3. Create a **Web application** OAuth client. For USB development, authorize the redirect URI `http://127.0.0.1:8766/google/callback` exactly. Production uses `https://YOUR-SERVER/google/callback`.
4. Put its client ID and client secret in `CLASSECHO_GOOGLE_CLIENT_ID` and `CLASSECHO_GOOGLE_CLIENT_SECRET` on the server. Never put the secret in the Android app or source control.

The requested permissions are `openid`, `email`, `classroom.courses.readonly`, `classroom.rosters.readonly`, `classroom.profile.emails`, `drive.file`, and `gmail.send` (the latter five use Google's full `https://www.googleapis.com/auth/` prefix). The Classroom permissions retrieve only classes taught by the signed-in account; email permission is required to read student addresses.

## Run and test

```powershell
python -m pip install -r server/requirements.txt
$env:CLASSECHO_GOOGLE_CLIENT_ID = 'your-client-id'
$env:CLASSECHO_GOOGLE_CLIENT_SECRET = 'your-client-secret'
$env:CLASSECHO_PUBLIC_URL = 'http://127.0.0.1:8766'
python server/relay.py
```

For the USB development build, run `adb reverse tcp:8766 tcp:8766`. The app's default debug server is `http://127.0.0.1:8766`. Open the people icon in the header, sign in with Google, and return to the app after consent. Classes load automatically. Open an approved lecture and choose **Send to class**, or choose a lecture after selecting a class.

## Shared app deployment (developer only)

1. Run the relay on an always-on HTTPS host with persistent storage. Build the included container from the repository root using `docker build -f server/Dockerfile -t classecho-relay .`. Configure the shared OAuth credentials as host secrets, mount a private persistent volume at `/data`, and run one instance. The platform/reverse proxy must support the recording upload size and duration. A sleeping free host cannot guarantee timely reminders.
2. Set `CLASSECHO_PUBLIC_URL=https://YOUR-SERVICE` and add `https://YOUR-SERVICE/google/callback` to the Google Web OAuth client's authorized redirects. Keep Google on its no-cost Standard tier; no billing account is needed for that API tier. Hosting availability is separate.
3. Complete the app's public OAuth branding, privacy disclosures, audience publishing, and any verification required by Google for the requested sensitive scopes. While the Cloud app remains in Testing, Google blocks teachers who are not explicitly listed test users. A multi-account implementation does not bypass this restriction.
4. Build the **same APK for all teachers** with the developer's endpoint:

   ```powershell
   .\gradlew.bat :app:assembleRelease -PclassroomServer=https://YOUR-SERVICE
   ```

   Alternatively set `CLASSECHO_SERVER_URL` in the build environment. Release builds allow HTTPS only. Without an endpoint, Classroom is shown as unavailable; there is no teacher-facing server configuration. Debug builds use the local USB service unless a public endpoint is supplied.

5. Authorize two different teacher accounts and verify each sees only its own teaching classes. Classroom roster visibility and student email access remain subject to school policy. Automated tests simulate separate Google accounts, session isolation, and cross-account authorization failures; they do not substitute for Google's production approval or live account testing.

```powershell
python -m unittest discover -s server -p test_relay.py -v
```

Tests use fake Google APIs and do not send email.

## Scheduling and delivery behavior

- Run **one relay process** on a persistent, always-on host. Waitress serves the API; a worker checks the SQLite queue every ten seconds. A phone can be off after sending, but the relay must remain running and online. USB development requires this computer and cable for app-to-relay access.
- Production hosting requires HTTPS, persistent private storage, an environment-managed encryption key, a process supervisor, and backups. Configure `CLASSECHO_HOST`/`PORT` for the host or reverse proxy and set `CLASSECHO_PUBLIC_URL` to the externally reachable HTTPS URL. Do not expose the development HTTP listener directly to the internet.
- Refresh tokens and draft payloads are encrypted with Fernet. Session tokens are stored hashed. The Android session and pending authorization details use Android Keystore AES-GCM. Keep the relay data directory and encryption key private; the job queue also contains recipient addresses.
- No email is queued before an explicit Send request. The roster is rechecked at send time. Missing student email addresses are shown as skipped in the preview. A roster change requires a new preview.
- Messages and reminder jobs have durable unique keys; repeating an accepted Send request does not duplicate the delivery. After a network interruption, check **Email deliveries** before starting another delivery.
- Gmail has account quotas and school policy restrictions. If a send's outcome is unknown, it is marked `uncertain` and not automatically retried: check the teacher's Sent mail first. Successful Gmail acceptance means `sent`; it does not guarantee inbox delivery.
- Reminder times are a snapshot of the approved deadlines at send time. Changing the local deadline does **not** alter queued class email reminders. First cancel the pending delivery in **Email deliveries**, then review and send the revised deadlines. Cancellation cannot recall messages already sent or in flight, and does not revoke existing Drive access.
- Disconnect cancels queued messages and removes the relay's saved Google credentials and app sessions. Already shared Drive files remain under the teacher's account; Google access can also be revoked in the account's third-party app settings.
- **Sign out** only revokes the session on that phone. Scheduled emails, other devices, and other teachers keep working. **Disconnect Google** is a separate, confirmed action that cancels that teacher's pending emails across devices.
- The local WAV copy is removed after Drive upload and queue creation. Abandoned drafts and partial uploads require periodic retention cleanup. Per-recording uploads are limited to 2 GB.

## Current deployment state

The ClassEcho Cloud project, the three API activations, the Web OAuth client, and one allowed teacher account have been configured. The app is still in Google's Testing audience and uses a local development callback. A public HTTPS relay and production Google audience/verification are still required for arbitrary teachers to sign in. No live student emails have been sent by the automated tests.
