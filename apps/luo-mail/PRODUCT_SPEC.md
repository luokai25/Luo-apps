# Luo Mail — Product and Engineering Contract

**Status:** foundation / pre-service implementation  
**Product owner:** Luo Apps  
**Android package:** `com.luo.apps`  
**Minimum Android:** API 26  
**Primary goal:** a first-party messaging system in which Luo Mail users can create accounts and exchange messages with other Luo Mail users, without requiring Gmail, Outlook, or another mail provider.

## Product boundary

Luo Mail is a native mail client backed by a Luo-operated mail service. It is not a wrapper around another provider. The first release is an internal Luo-to-Luo mailbox network. External email interoperability (SMTP delivery and IMAP/SMTP account support) is a separate later milestone and must not be implied by the internal launch.

A working multi-device mail service requires a deployed HTTPS backend, persistent database, private object storage for attachments, domain/DNS ownership, abuse controls, operational monitoring, and a recovery process. Android UI work alone cannot provide cross-user delivery. No production service, domain, or deployment credentials are assumed to exist.

## Product principles

- **Real delivery:** a message is reported as sent only after the service durably accepts it and creates recipient mailbox deliveries.
- **Account identity:** each account receives a unique, case-insensitive Luo Mail address. The final address domain is a launch decision and must be owned and configured by Luo before public signup.
- **Private by default:** mailbox content is visible only to its sender and recipients, plus explicitly authorized service operations. Never expose mailbox existence through unauthenticated lookup endpoints.
- **Secure transport and storage:** HTTPS/TLS for every client-to-service connection; secrets are hashed with a modern password-hashing algorithm; sensitive data is encrypted at rest with managed keys. Do not claim end-to-end encryption until a separately reviewed E2EE protocol is implemented.
- **No silent data loss:** draft autosave, durable send queue, idempotent retries, soft-delete/recovery windows, and clear delivery states.
- **Cross-device consistency:** server is the source of truth; local cache is encrypted and reconciled safely.
- **Accessible and international:** Arabic/English, RTL/LTR, dynamic text sizing, screen-reader labels, and compact-phone layouts.
- **No fake capabilities:** unsupported features are hidden or clearly marked unavailable.

## MVP scope — internal Luo Mail network

### Accounts and identity
- Signup, sign-in, sign-out, session refresh and account recovery.
- Unique username/address reservation with normalization and anti-squatting policy.
- Display name, avatar, profile status, account creation date and basic preferences.
- Secure password reset and revocable sessions per device.
- Rate limits, verification challenge, abuse reporting and account suspension controls before public signup.

### Mailboxes
- Inbox, Sent, Drafts, Archive, Spam and Trash.
- Compose, reply, reply-all, forward, recipient autocomplete for known Luo Mail contacts, CC/BCC.
- Plain text and safely sanitized rich text.
- Read/unread, star/flag, labels/folders, search, sorting and pagination.
- Draft autosave with conflict-safe revisions.
- Message threading with stable conversation IDs.
- Delivery states: queued, accepted, delivered-to-mailbox, failed. Do not call mailbox acceptance "read" or "seen".
- Recipient blocking, spam reporting, and per-account sending quotas.

### Attachments
- Upload/download through short-lived authorized URLs.
- Strict file size/type limits, generated storage names, malware scanning/quarantine hook, content-type sniffing, and safe download headers.
- No public bucket URLs and no trust in client-provided filenames or MIME types.

### Notifications
- Push notification for new mail, with privacy-preserving preview controls.
- In-app unread state remains correct if push delivery is delayed or unavailable.
- Device tokens are scoped to an authenticated account and can be revoked.

## Explicitly out of MVP scope
- Sending to arbitrary external email addresses.
- Public SMTP/IMAP service.
- Mailing lists, shared/team inboxes, calendar, contacts sync, video calls.
- End-to-end encryption claims.
- Ads or selling mailbox data.

## Service architecture

Keep the service independently deployable from the Android APK. The initial implementation should use a versioned HTTPS JSON API and a relational database with migrations.

Suggested logical components:
1. **Identity:** account registration, password hashing, session lifecycle, verification and recovery.
2. **Mailbox:** messages, recipients, folders, labels, thread membership and read state.
3. **Delivery:** transactional outbox; one durable delivery row per recipient; idempotent workers; bounded retries and dead-letter handling.
4. **Attachment storage:** private object storage with short-lived signed access.
5. **Search:** per-account mailbox search with strict authorization filters.
6. **Abuse and operations:** rate limits, quotas, audit events, abuse reports, health checks, metrics and alerting.

A send operation must atomically persist the message and its delivery jobs (transactional outbox). Delivery workers must be idempotent. A retry must never create duplicate messages in a recipient's mailbox.

## Initial API contract

All endpoints are under `/v1`, require HTTPS, validate input sizes and use authenticated sessions except signup/sign-in/recovery/health.

- `POST /auth/register`
- `POST /auth/login`
- `POST /auth/refresh`
- `POST /auth/logout`
- `POST /auth/recovery/request`
- `POST /auth/recovery/complete`
- `GET /me`
- `GET /mailboxes/{inbox|sent|drafts|archive|spam|trash}`
- `GET /messages/{messageId}`
- `POST /messages` — create/send; accepts an idempotency key
- `PUT /drafts/{draftId}`
- `POST /messages/{messageId}/read`
- `POST /messages/{messageId}/star`
- `POST /messages/{messageId}/archive`
- `POST /messages/{messageId}/report-spam`
- `DELETE /messages/{messageId}` — move to Trash; permanent deletion is a separate explicit operation
- `GET /search?q=...`
- `POST /attachments/upload-intent`
- `POST /devices/push-token`
- `DELETE /devices/{deviceId}`

The API must enforce recipient and mailbox ownership on every request. Message IDs are opaque and unguessable, but authorization must never rely on obscurity.

## Core data model

- Account: immutable ID, normalized username, address domain, password hash, status, verification state, timestamps.
- Session: hashed refresh-token identifier, device metadata, expiry, revocation timestamp.
- Message: immutable ID, sender account ID, thread ID, subject, sanitized body representation, created timestamp.
- Recipient: message ID, recipient account ID, recipient type (to/cc/bcc), delivery state and timestamps.
- MailboxItem: account ID, message ID, folder, read/starred state, deleted timestamp, per-user flags.
- Draft: owner account ID, revision, recipients, subject, body, updated timestamp.
- Attachment: message ID, opaque storage key, safe display name, detected media type, byte length, scan state, checksum.
- OutboxJob: recipient/message pair, attempt count, next attempt, lease and completion state.
- Device: account ID, push token hash/reference, platform, last seen and revoked state.
- AuditEvent: actor, action, target, timestamp and minimal security metadata.

## Security and privacy gates

- Passwords: Argon2id or an equivalently reviewed password-hashing implementation; never reversible encryption or plain SHA-256.
- Sessions: short-lived access tokens; rotating, revocable refresh tokens stored hashed server-side; protect against replay.
- Authorization: deny by default; test cross-account IDOR attempts for every mailbox/message/attachment route.
- Input: strict schema, maximum body/subject/recipient/attachment limits, HTML sanitization, safe URL handling and output encoding.
- Abuse: signup/login/send rate limits, recipient caps, quotas, bounce/complaint handling, block lists and operator suspension.
- Storage: private buckets, encryption at rest, key rotation plan, retention/deletion policy and tested backups.
- Logs: never log passwords, access/refresh tokens, full message bodies, or attachment contents.
- Client: no hardcoded secrets; certificate validation stays enabled; local cached mail is excluded from Android cloud backup unless a secure backup design explicitly opts in.
- Threat model and independent security review are required before public launch.

## Delivery milestones and release gates

### M0 — Product foundation
- Product contract, trust boundaries, API shape, data model, threat model and deployment prerequisites.
- No claim of a working mail network.

### M1 — Native app foundation
- Dedicated Luo Mail activity, icon-only launcher integration, polished mailbox shell, responsive compose and message-detail surfaces.
- Local drafts may be implemented, but sending stays disabled until the authenticated service is available.

### M2 — Service alpha
- Account lifecycle, database migrations, internal recipient resolution, transactional send/outbox, mailbox APIs, integration tests and local deployment instructions.
- Two independent test accounts on separate devices must exchange a message through the service.

### M3 — Private beta
- Attachments, search, push, spam/report/block, recovery, backups, monitoring, abuse limits and security testing.
- Test interruption/retry, duplicate submission, offline mode, revoked sessions, malicious HTML and cross-account authorization.

### M4 — Public readiness
- Owned mail domain and DNS, production hosting, TLS, operational on-call/alerting, data retention/legal review, support/recovery procedures, load tests and independent security review.
- Only after these gates may Luo Mail be described as production-ready.

## Acceptance criteria for the first real send

1. Two separately registered accounts exist in the service.
2. Account A composes a message addressed to account B.
3. Service authenticates A and validates B without revealing whether arbitrary addresses exist to unauthenticated callers.
4. One database transaction persists the message and recipient delivery job.
5. Idempotent worker creates exactly one inbox item for B.
6. B sees the message after refresh or push notification.
7. A sees a truthful accepted/delivered state; retries do not duplicate.
8. A cannot fetch B's message or attachment by guessing IDs.
9. Automated integration tests cover duplicate requests, worker crash/retry, unauthorized reads and recipient blocking.

## Decisions still required before production deployment

- Final owned address domain (do not advertise a guessed `@luo...` domain).
- Backend hosting and database/object-storage provider.
- Email verification and account-recovery channel.
- Data residency, retention and deletion policy.
- Whether internal beta signup is invite-only.
