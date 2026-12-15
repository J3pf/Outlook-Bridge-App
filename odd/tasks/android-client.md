# Outlook Mobile Bridge — Android Client (`dev.j3pf.outlookbridge`)

Objective: Implement the Android client specified in `/Users/drift/Downloads/android-app-spec.md` at the repository root (`app/`, `settings.gradle.kts`, `gradle/`), isolated from `rp-relay` and `rp-app`.
Branch: `feat/android-client` (base: `main`) | Delivery strategy: `ask-on-risk` | Forecast: ~3,400 authored changed lines across 7 work-unit slices (slice boundaries recorded per commit) | Test runner: `./gradlew :app:testDebugUnitTest` (closure: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`).

## Specs

- **S1 — System context, isolation, security, and layer boundaries (§1, §3, §9):**
  - Package / application ID `dev.j3pf.outlookbridge`; keep client, storage, ports, and configuration isolated from `rp-relay` and `rp-app`.
  - Never ask for, store, or transmit corporate mailbox credentials; never log into SMTP, IMAP, or Exchange; never forward mail; never contact Outlook directly.
  - Base URL user-configured (example `https://relay.example/`); strip trailing slash before joining paths; never send `Authorization: Bearer <mobileToken>` over a public unencrypted connection (`http://` / `ws://` allowed only for loopback/local test hosts, `https://` / `wss://` required for public hosts).
  - Store `mobileToken` in Android Keystore-backed encrypted storage; keep nonsecret settings in DataStore; never store token in plain preferences, logs, crash reports, or diagnostics.
  - Architecture layers under `app/src/main/java/dev/j3pf/outlookbridge/`: `domain/`, `data/network/`, `data/local/`, `sync/`, `calendar/`, `notifications/`, `ui/`. Keep `domain/` free of Android APIs; separate transport DTOs from domain models; preserve raw values for unknown enum numbers and unknown event types without crashing.

- **S2 — Exact Relay HTTP & WebSocket wire contract (§2.1–§2.6, §9):**
  - `GET /v1/healthz` (unauthenticated): `ok`, `service`, `version`, `uptimeSec`, `lastSeq`, `wsClients`; checks reachability only, not token validation. Validate token separately via `GET /v1/mobile/events?sinceSeq=0&limit=1`.
  - `WS /v1/mobile/ws` with `Authorization: Bearer <mobileToken>` on upgrade (`401`/`400`/`404` non-JSON HTTP upgrade failures): handle `{"type":"hello","lastSeq":42,"serverTime":"..."}`, `{"type":"event","event":{...}}`, optional `{"type":"ping"}` / `{"type":"pong","serverTime":"..."}`, `{"type":"ack","deviceId":"...","platform":"android","lastAckSeq":42}`, and `{"type":"error","error":"invalid_message"|"unsupported_message"}`. Reconnect on close/error, `ConnectivityManager.NetworkCallback`, and resume with exponential backoff + jitter (cap 60s), reset after stable connection.
  - `GET /v1/mobile/events?sinceSeq=<n>&limit=<k>` (`sinceSeq >= 0`, `limit` 1..1000): page while `hasMore` is `true` using the **last returned event's `seq`**, not `lastSeq`. Never advance event cursor from calendar snapshot `lastSeq` or WS `hello.lastSeq`. Handle sequence gaps (retention limit) by surfacing a history gap in diagnostics without requiring contiguous `seq`.
  - `GET /v1/mobile/calendar?includeDeleted=false|true`: full snapshot (`items`, `lastSeq`); use `includeDeleted=true` for reconciliation tombstones; apply tombstones idempotently; do not delete local events merely for absence from one response.
  - `POST /v1/mobile/ack` (`deviceId` 1..300 chars, `platform` `"android"`, `lastAckSeq >= 0`) -> `{"ok":true,"lastAckSeq":42}` (or `400` `{"error":"acknowledgement is invalid"}`). Send WS/REST ack only after durable Room commit.
  - Payloads: `mail.received` emits `body` (not `bodyText`) and `bodyPreview`, `entryId`, `conversationId`, `folderName`, `subject`, `senderName`, `senderEmailAddress`, `receivedTime`, `unread`, `importance`, `attachmentsCount`. `calendar.upsert` emits `calendarKey`, `globalAppointmentId`, `entryId`, `subject`, `startUtc`, `endUtc`, `allDay`, `location`, `organizer`, `bodyPreview`, `isRecurring`, `meetingStatus`, `responseStatus`, `busyStatus`, `reminderMinutes`. `calendar.delete` requires only `payload.calendarKey`. `daemon.heartbeat` accepts `{}` and emits no notification.

- **S3 — Local Room persistence, deduplication & mail notifications (§4, §5):**
  - Room tables: `seen_events(eventId PRIMARY KEY, dedupeKey UNIQUE, seq, type, occurredAt, receivedAt, appliedAt)`, `mail_messages(eventId PRIMARY KEY, dedupeKey UNIQUE, seq, senderName, senderEmailAddress, subject, receivedTime, bodyPreview, body, unread, importance, attachmentsCount, conversationId, folderName)`, `synced_calendar_mappings(calendarKey PRIMARY KEY, androidEventId, contentHash, updatedSeq, deleted)` plus notification outbox and sync cursor/diagnostics state.
  - Process WS and REST through one atomic Room transaction: insert `seen_events` with unique `eventId` and `dedupeKey`; only newly inserted `mail.received` inserts `mail_messages` and enqueues notification outbox; conflict = no-op (no duplicate notification); commit data + cursor before ack.
  - Notification channels: `mail_alerts`, `calendar_sync`, `relay_status` (low-importance ongoing). Render sender name with email fallback, subject, `bodyPreview`, expanded `BigTextStyle` from `body` else `bodyPreview`; deterministic notification ID; outbox replay on restart; respect lock-screen visibility; never log mail content; notification tap opens offline mail detail screen from Room.

- **S4 — CalendarContract idempotent synchronization (§6):**
  - Prefer dedicated local calendar (`CalendarContract.ACCOUNT_TYPE_LOCAL`, app-specific account name); fallback to user-selected writable calendar; verify target remains writable; never request Exchange login or create a corporate account.
  - Resolve by Room `synced_calendar_mappings`, verify Android row exists in selected calendar, recover via `_SYNC_ID = calendarKey` where supported; if provider rejects `_SYNC_ID`, fail safely with diagnostics without uncontrolled duplicates.
  - Insert once when missing; update only when `contentHash` differs or local row was externally edited/removed; update mapping `updatedSeq` when unchanged; guard against stale updates via `updatedSeq`.
  - Mapping: `startUtc`/`endUtc` instants -> `DTSTART`/`DTEND`; `allDay` preserves UTC dates with UTC-midnight epoch values and end-exclusive semantics; `subject` -> `TITLE`; `location` -> `EVENT_LOCATION` (null -> `""`); `organizer` -> `ORGANIZER`; `bodyPreview` -> `DESCRIPTION`; `busyStatus` (`0->FREE`, `1->TENTATIVE`, `2->BUSY`, `3/4/unknown->BUSY`, raw preserved); `meetingStatus` (`5`/`7` canceled -> `STATUS_CANCELED`, others -> `STATUS_CONFIRMED`); `reminderMinutes` (`>0` -> one `METHOD_ALERT` reminder row, `0` -> none, replace on update); `isRecurring` synced per occurrence without synthesizing RRULE; `responseStatus` preserved raw in domain/Room.
  - `calendar.delete` / snapshot `deleted=true`: delete mapped provider row and reminder rows idempotently, mark mapping `deleted=true`.

- **S5 — Permissions, foreground sync service, WorkManager fallback & 4 Compose screens (§4, §7):**
  - Declare only needed permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS`, `READ_CALENDAR`, `WRITE_CALENDAR`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_REMOTE_MESSAGING`, `RECEIVE_BOOT_COMPLETED`. Gate runtime permissions (`POST_NOTIFICATIONS`, `READ_CALENDAR`, `WRITE_CALENDAR`) at feature enablement; handle denial without crashing or loop-prompting.
  - User-controlled foreground sync service (`foregroundServiceType="remoteMessaging"`) with `relay_status` ongoing notification and visible stop/disable path; `BootReceiver` restores opt-in state and schedules allowed work safely; `NetworkCallback` triggers reconnect; periodic WorkManager (>=15 min, network-constrained) fetches `GET /v1/mobile/events` and `GET /v1/mobile/calendar?includeDeleted=true`.
  - Four Material 3 Compose screens: (1) Setup / Connection (URL, Bearer token, `/v1/healthz` reachability test, separate authenticated token check, target calendar picker, permission statuses, background service toggle); (2) Recent Mail Inbox (Room offline list + mail detail, stale/offline indication); (3) Synced Meetings (upcoming locally synced events, refresh/status, selected target calendar indication); (4) Sync Diagnostics (connection/service state, `hello.lastSeq`, local `lastSeq`, `lastAckSeq`, latest daemon heartbeat/event time, last REST sync, retained-history-gap indication, sanitized last error; no token or message bodies).

- **S6 — Required RED-first verification suites (§7):**
  - WS + REST dedupe (WS + REST overlap including restart; same `dedupeKey` with different `eventId` -> 1 mail row, 1 notification).
  - Calendar mapper/provider (insert, no-op same hash, changed hash update, retry no duplicate, delete/tombstone idempotency, all-day UTC boundaries, reminders, nullable fields, unknown enums).
  - Catch-up pagination (`hasMore=true` via last returned `seq`, cursor untouched by calendar `lastSeq`/`hello.lastSeq`, WS overlap, sequence gaps).
  - Auth/network resilience (HTTP `401`, WS `401`, offline, reconnect backoff/cap, token replacement, malformed payloads, connectivity callback).
  - Permissions/provider errors (denied permissions, no writable calendar, `_SYNC_ID` rejected, externally deleted row).

## Tasks

- `T1` | Specs: `S1, S2` | Route: `inline` | Status: `done` | Gradle 8.11.1 + AGP 8.7.3 + Kotlin 2.0.21 scaffold (`dev.j3pf.outlookbridge`) & pure-Kotlin `domain/` layer + RED-first unit tests (7/7 pass, `NO_ANDROID_IMPORTS_IN_DOMAIN`) | Commit: `9f1a9af` (Slice 1: `main..9f1a9af`, 1308 lines incl. wrapper script)
- `T2` | Specs: `S1, S2, S6` | Route: `gentle-ai-worker` (parallel batch A) | Status: `in_progress` | `data/network/` Relay HTTP/WS OkHttp client, Kotlinx DTOs, TLS/URL guard & MockWebServer RED-first tests | Commit: pending
- `T3` | Specs: `S1, S3, S6` | Route: `gentle-ai-worker` (parallel batch A) | Status: `in_progress` | `data/local/` Room DB (`seen_events`, `mail_messages`, `synced_calendar_mappings`, `notification_outbox`, `sync_state`), atomic processor, Keystore AES-GCM token store, DataStore settings & RED-first tests | Commit: pending
- `T4` | Specs: `S4, S6` | Route: `gentle-ai-worker` (parallel batch A) | Status: `in_progress` | `calendar/` `CalendarContract` adapter, `_SYNC_ID` identity/recovery, field/UTC/reminder/enum mapper, idempotent sync/tombstones & RED-first tests | Commit: pending
- `T5` | Specs: `S3, S5, S6` | Route: `gentle-ai-worker` (parallel batch A) | Status: `in_progress` | `notifications/` channels (`mail_alerts`, `calendar_sync`, `relay_status`), `BigTextStyle` renderer, outbox dispatcher, tap routing & RED-first tests | Commit: pending
- `T6` | Specs: `S2, S3, S4, S5, S6` | Route: `inline` | Status: `pending` | `sync/` `SyncCoordinator`, connection state machine, catch-up pagination, `NetworkCallback`, `RelayForegroundService` (`remoteMessaging`), `BootReceiver`, WorkManager fallback & RED-first tests | Commit: pending
- `T7` | Specs: `S1, S5, S6` | Route: `inline` | Status: `pending` | `ui/` + App DI (`OutlookBridgeApp`, `MainActivity`, Compose M3 navigation, 4 screens + mail detail, runtime permissions) & UI/state-holder tests | Commit: pending
- `T8` | Specs: `S1-S6` | Route: `inline` + `gentle-ai-verify` + `gentle_review` | Status: `pending` | Full test/lint/assembleDebug run, independent high-risk verification (`Risk: item 1, 2, 4`), and RDD review resolution | Commit: pending

## Log

- **L1 (2026-12-15):** `/Users/drift/Downloads/android-app-spec.md necesito que implementes esto`
- **L2 (2026-12-15):** User confirmed layout at repo root (`/Users/drift/Projects/outlook-auto`), `applicationId` / namespace `dev.j3pf.outlookbridge`, and Git initialization (`main` -> `feat/android-client`). Local SDK environment verified: `android-35` platform, `build-tools 35.0.0`, Gradle `8.11.1` cached, OpenJDK 21.
- **L3 (2026-12-15):** `T1` completed (`9f1a9af`). Observed RED (`compileDebugUnitTestKotlin` failed before `domain/`), then GREEN (`./gradlew :app:testDebugUnitTest --no-daemon`: 7/7 passed in `DomainRulesTest`, 0 skipped, 0 failures; `NO_ANDROID_IMPORTS_IN_DOMAIN`). Launching parallel batch A (`T2`, `T3`, `T4`, `T5`) with disjoint edit surfaces.
