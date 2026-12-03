# Facebook Messenger — System Design, Built for Real

Learning project for topic 5/30 of the system design series: **Facebook Messenger**. The design references are
[the detailed explanation](docs/reference/05_Facebook_Messenger_System_Design_Detailed_Explanation.pdf) and
[the short summary](docs/reference/05_Facebook_Messenger_System_Design_Short_Summary.pdf); this repository
implements their ideas as a working Spring Boot service with tests for every claim (ordering, idempotency,
races, at-least-once delivery).

## What is implemented

| Ticket | PDF | Feature |
|---|---|---|
| FACEBOOK-1 | 1 | Users, direct and group conversations, messages with a gap-free per-conversation `sequence`, idempotent send (`clientMessageId`), cursor-based sync (`afterSequence`) |
| FACEBOOK-2 | 2, 3 | Devices; **SENT / DELIVERED / READ** as cursors — delivery per device, read per user; forward-only updates that ignore duplicate and out-of-order acknowledgements |
| FACEBOOK-3 | 4, 5 | Materialized **unread count** per user and conversation; a read racing a new message never clears the newer message |
| FACEBOOK-4 | 1 | **Real time**: transactional outbox → Kafka → WebSocket gateway; ACKs over the socket; demo page |

## Architecture

```
 phone / laptop / tablet                         phone / laptop / tablet
        │  REST: send, sync, ack                        ▲  WebSocket /ws: push
        ▼                                               │
 ┌──────────────────────────────┐              ┌────────┴──────────────────┐
 │ MessageService/ReceiptService │              │ GatewayEventListener      │
 │  one DB transaction:          │              │  Kafka → sockets of the   │
 │   message / cursor change     │              │  members on this instance │
 │   + unread counts             │              └────────▲──────────────────┘
 │   + outbox row                │                       │
 └──────────────┬───────────────┘              Kafka topic messenger-events
                ▼                               (key = conversation id)
          PostgreSQL ── OutboxPublisher (polls every 100 ms) ──┘
```

Every app instance plays both roles: API server and WebSocket gateway.

**Why an outbox.** A message must reach Kafka exactly when it is committed. "Save, then send to Kafka" loses
the event if the process dies between the two; "send, then save" announces messages that may roll back. The
event row is written in the same transaction as the message, and a separate publisher moves committed rows to
Kafka. While Kafka is down, sending still works: events wait in the outbox and go out when it is back.

**Delivery guarantees.** Outbox → Kafka → socket is *at-least-once*. Every push is idempotent on the client:
a message frame carries `id` and `sequence` (keep one), receipt frames carry cursors (keep the larger). Ordering
is per conversation: the Kafka key is the conversation id, and outbox ids follow sequence order because a message's
outbox row is inserted while the conversation's sequence lock is held. A client that sees a gap in `sequence`
syncs over REST.

**The socket is a fast path, not the truth.** A gateway reads Kafka from `latest` and pushes only to sockets that
are connected right now. A client that (re)connects first syncs over REST, then applies pushes.

## Key design decisions

- **Per-conversation sequence.** `UPDATE conversations SET last_sequence = last_sequence + 1 ... RETURNING`
  in the send transaction. The row lock serializes senders of one conversation; a rollback gives the number back,
  so sequences have no gaps and become visible in order.
- **Idempotent send.** `UNIQUE (sender_id, client_message_id)`. A retry returns the original message (200
  instead of 201); concurrent duplicates hit the constraint, roll back (no gap, no event), and return the original.
  The same id with different content is `409`.
- **Cursors, not per-message rows.** DELIVERED is "this device has everything up to N"
  (`device_delivery_cursors`), READ is "this user has seen everything up to N" (`conversation_read_state`). One
  row per device or user and conversation instead of one per message. Read implies delivered; sending implies
  having read everything before.
- **Forward only.** `ON CONFLICT ... DO UPDATE ... WHERE old < new`: `GREATEST` semantics without rewriting the
  row when nothing changes. Each call reports `advanced`; side effects (events, unread changes) happen only on a
  real move, so a duplicate ACK changes and pushes nothing.
- **Unread count.** Materialized in `conversation_read_state.unread_count`: +1 for every other member in the
  message's transaction; a read up to N subtracts exactly the other members' messages in `(old cursor, N]`.
  Never a blind `= 0`: a message that arrives while the read is processed stays unread. A `CHECK (unread_count >= 0)`
  turns any counting bug into a failed write.
- **Gateway fan-out.** Each instance consumes the whole topic (own consumer group). Fine for a few gateways; at
  scale, a presence registry (user → gateway, e.g. Redis) would route each event only to the gateways holding its
  recipients.

## REST API

Development authentication: `X-User-Id` header (the API-gateway pattern: a gateway validates the token and
forwards the user id). Endpoints that act for a device also need `X-Device-Id` (from `POST /api/devices`).
Ids are strings in JSON (Snowflake ids overflow JavaScript numbers). Non-members get `404`, not `403`, so
conversation ids cannot be probed.

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/users` | Create a user `{username, displayName}` |
| `GET` | `/api/users/{id}` | Get a user |
| `POST` | `/api/devices` | Register a device `{name}` → its id is the `X-Device-Id` |
| `GET` | `/api/devices` | The caller's devices |
| `POST` | `/api/conversations/direct` | Open (or get) the 1-to-1 chat `{peerId}` |
| `POST` | `/api/conversations/groups` | Create a group `{title, memberIds}` (2–250 members) |
| `GET` | `/api/conversations` | The caller's conversations with `lastSequence`, `lastReadSequence`, `unreadCount` |
| `GET` | `/api/conversations/{id}` | One conversation, with member ids |
| `POST` | `/api/conversations/{id}/messages` | Send `{clientMessageId, body}` → `201` new, `200` retry |
| `GET` | `/api/conversations/{id}/messages?afterSequence=N&limit=50` | Sync: messages after N, oldest first |
| `POST` | `/api/conversations/{id}/delivered` | Device ACK `{upToSequence}` (needs `X-Device-Id`) |
| `POST` | `/api/conversations/{id}/read` | Read up to `{upToSequence}` → `{advanced, unreadCount}` (needs `X-Device-Id`) |
| `GET` | `/api/conversations/{id}/receipts` | Every member's `deliveredUpTo` / `readUpTo` |

Acknowledging a sequence the conversation does not have (`< 1` or `> lastSequence`) is `400`.

## WebSocket protocol

Connect to `ws://localhost:8080/ws?userId=...&deviceId=...` (or send the `X-User-Id` / `X-Device-Id` headers;
browsers cannot). The device must belong to the user.

Server → client:

```json
{"type":"hello","userId":"1","deviceId":"7"}
{"type":"message","conversationId":"9","message":{"id":"…","sequence":12,"senderId":"2","clientMessageId":"…","body":"salam","createdAt":"…"}}
{"type":"delivered","conversationId":"9","userId":"1","deviceId":"7","upToSequence":12}
{"type":"read","conversationId":"9","userId":"1","upToSequence":12}
{"type":"read","conversationId":"9","userId":"1","upToSequence":12,"unreadCount":0}
```

The second `read` form goes only to the reader's own devices: reading on the phone clears the badge on the
laptop. Other members never see someone else's unread count.

Client → server (same rules as the REST endpoints, the device is the socket's device):

```json
{"type":"delivered","conversationId":"9","upToSequence":12}
{"type":"read","conversationId":"9","upToSequence":12}
```

Replies: `{"type":"ack","request":"read","upToSequence":12,"advanced":true,"unreadCount":0}` or
`{"type":"error","request":"read","status":400,"message":"…"}`.

Client loop: connect → sync over REST (`GET /api/conversations`, then `messages?afterSequence=<last held>`) →
apply pushes → send `delivered` as soon as messages are stored and `read` when the user sees them → on disconnect,
reconnect with backoff and sync again.

## Data model

| Table | Holds |
|---|---|
| `users`, `devices` | Accounts and their devices |
| `conversations` | `type` (DIRECT/GROUP), `direct_key` (unique pair), `last_sequence` (the counter) |
| `conversation_members` | Who is in which conversation |
| `messages` | One row per message; unique `(conversation_id, sequence)` and `(sender_id, client_message_id)` |
| `device_delivery_cursors` | DELIVERED: per device and conversation |
| `conversation_read_state` | READ cursor and `unread_count`: per user and conversation |
| `outbox` | Events waiting for / sent to Kafka; published rows are deleted after 24 hours |
| `snowflake_workers` | Leased worker ids for the Snowflake id generator |

Schema changes are Liquibase changesets in [src/main/resources/db/changelog](src/main/resources/db/changelog).

## Run locally

Requirements: JDK 26, Docker, PostgreSQL on `localhost:5433` with a `facebook` database.

```bash
docker compose -f docker/docker-compose.yml up -d     # Kafka on localhost:9094
./gradlew bootRun                                     # http://localhost:8080
```

Configuration (environment variables, or a `.env` file — see [.env.example](.env.example)):

| Variable | Default |
|---|---|
| `SERVER_PORT` | `8080` |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9094` |
| `OUTBOX_POLL_INTERVAL_MS` | `100` |

Kafka uses host port 9094 so it can run next to the twitter/youtube projects' Kafka on 9092. Stop it with
`docker compose -f docker/docker-compose.yml down` (add `-v` to wipe topics).

### Demo page

Open <http://localhost:8080/>, click **Demo yarat**: it creates Əhməd and Nurlan, their devices and a chat, and
shows one link per device. Open them in separate tabs (or windows) and chat: messages arrive live, ✓ turns into
✓✓ when the other device stores the message and blue ✓✓ when its window is focused, and the unread badge follows.
Every WebSocket frame is logged at the bottom of the page.

## Tests

```bash
./gradlew test               # unit tests
./gradlew integrationTest    # *IT: the whole app against PostgreSQL and Kafka containers (Testcontainers)
```

| Test | Proves |
|---|---|
| `MessageSequenceIT` | Concurrent senders get 1..N with no gaps; retries and concurrent duplicates store once |
| `ReceiptServiceIT` | Per-device delivery, per-user read; old, repeated and concurrent shuffled ACKs end at the maximum |
| `UnreadCountIT` | Counts under sends, reads, retries and groups; the read/new-message race, forced step by step; a concurrent stress test against a recount |
| `OutboxIT` | One event per real change, none for retries, rolled-back duplicates or ignored ACKs; everything reaches Kafka |
| `RealtimeIT` | Real WebSocket clients: every member's devices get the message, strangers do not; per-conversation order; delivered/read reach the sender; badge sync across devices; handshake and frame validation |

## Project layout

```
src/main/java/az/facebook
├── controller/   REST endpoints
├── service/      business logic and transactions (Message, Receipt, Conversation, Device, User, Outbox)
├── repository/   JPA repositories and JdbcClient SQL (sequence, cursors, outbox)
├── event/        events written to the outbox and sent through Kafka
├── realtime/     WebSocket gateway: handshake, sessions, Kafka listener, frames
├── worker/       outbox publisher and cleanup
├── security/     development auth (X-User-Id, X-Device-Id)
└── config/, entity/, dto/, util/ (Snowflake ids)
```

## Not done yet

- Real authentication (JWT) instead of trusted headers.
- Presence (online / last seen) and typing indicators.
- Routing events only to the gateways holding the recipients (presence registry) instead of every gateway
  reading every event.
- Push notifications (APNs / FCM) for devices that are offline.
- Message edit and delete, attachments, end-to-end encryption.
- A Redis cache in front of unread counts, and paging backwards through history (`beforeSequence`).
