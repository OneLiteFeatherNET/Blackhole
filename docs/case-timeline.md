# Punishment case timeline

Every punishment has a **case**: one row for its state and one append-only log of everything that happened to it.
Staff read the log on the case page of the panel, through `GET /case/{reference}/timeline`. A player sees the part
of it that the appeal conversation shows them.

This page is for operators and staff. The decisions are in `openspec/changes/add-punishment-case-timeline/design.md`;
the implementation rules are in `.claude/rules/case-timeline.md`.

## What an entry is

Each entry is one event in `case_event`. It has a type, a time, a sequence number, an actor, a trust level, a
visibility, an origin and a payload. The payload holds ids, codes and the changed fields (`from` and `to`), never
free text, except in note and message types.

Entries are never edited or deleted. Two things change a row, and both are deliberate:

- a **redaction** of a note or message, which keeps the type, time, trust and visibility, and removes the text;
- the **cascade** when the punishment record itself is deleted.

### Event types

| Group                | Types                                                                                                  |
|----------------------|---------------------------------------------------------------------------------------------------------|
| Punishment lifecycle | `punishment.applied`, `revoked`, `lifted`, `retemplated`, `expired`, `kicked`, `warned`, `acknowledged` |
| Appeal               | `appeal.filed`, `appeal.decided`, `protocol.stored`, `transcript.exported`                              |
| Case state           | `case.status_changed`, `case.assignee_changed`, `case.priority_changed`, `case.tags_changed`, `case.bulk_edited` |
| Notes                | `note.added`, `note.edited`, `note.redacted`                                                            |
| Conversation         | `message.added`, `message.edited`, `message.deleted`, `message.redacted`                                |
| Evidence             | `evidence.attached`, `evidence.lifted`, `evidence.revoked`, `evidence.shared`, `evidence.share_revoked`  |
| Ban ID               | `ban_id.leak_marked`, `ban_id.reissued`                                                                 |
| Discord tickets      | `ticket.opened`, `ticket.transcript_complete`, `ticket.archived`, `ticket.channel_deleted`, `ticket.frozen` |

A type this release does not know is read as unknown and shown, never dropped. New types can be added without a
migration.

### Event keys on the bus

Each change is also published on the event bus after its write, with an envelope of ids, the hashed owner, `seq`,
the trust level and `occurredAt`, plus the non-content change (`from`/`to`, tag lists, a note id, a reason code).
Keys are `case.note_added|edited|redacted`, `case.status_changed`, `case.assignee_changed`, `case.tags_changed`,
`case.priority_changed`, and `case.message_added|edited|deleted|redacted`, `case.ban_id_leak_marked`,
`case.ban_id_reissued`. Lifecycle facts keep their `punishment.*`, `appeal.*` and `evidence.*` keys. Nothing
consumes most of them yet. A consumer is only a hint: the timeline in the database is the truth.

## Trust levels

Every entry says how far its actor can be trusted. The panel never shows `UNVERIFIED` like `VERIFIED`.

| Trust        | Meaning                                                                                                    |
|--------------|-------------------------------------------------------------------------------------------------------------|
| `VERIFIED`   | The actor's id came from a staff login or a live staff link.                                               |
| `UNVERIFIED` | Only a source name is known: legacy rows, unlinked in-game staff, or no actor at all.                      |
| `SYSTEM`     | The system itself: escalation, the expiry sweeper, the reconciler, an automatic reopen.                    |
| `PLAYER`     | The player wrote it, through the portal (later Discord). Claimed through the Ban ID only, never verified.  |

Legacy actors are never `VERIFIED`. A staff member's name is not stored in the timeline: it is read from the staff
record when the case is shown, so anonymising a staff member removes the name everywhere at once.

## Origin and backfill markers

Each entry has an origin:

- `LIVE`: written when the thing happened.
- `BACKFILLED`: created by the migration from the existing punishment, appeal and evidence rows. These entries are
  dated by their source row.
- `RECONSTRUCTED`: written by the reconciler when a live recording was lost. It is dated by the source row and
  attributed to the row's actor. The panel marks these as reconstructed.

The reconciler runs every `BLACKHOLE_CASE_RECONCILE_INTERVAL` (default `10m`), looks back `BLACKHOLE_CASE_RECONCILE_LOOK_BACK`
(default `P2D`) and ignores rows younger than `BLACKHOLE_CASE_RECONCILE_GRACE_PERIOD` (default `PT5M`), because their
live recording may still be in flight. Setting the interval to `0` switches it off. Repeats are harmless: every
lifecycle entry has a deterministic key, so a retry or a replay adds nothing twice.

If recording an entry fails, the flow still succeeds. The failure is logged and counted in
`blackhole.case.record.failures`, and the reconciler repairs it.

## Notes

- A note is 1 to 4000 characters, visible to staff only.
- The verified author, or an administrator, may edit a note. An edit is recorded as a `note.edited` entry.
- An administrator redacts a note with a reason code. The text is removed, the entry stays, and a
  `note.redacted` entry records it once.

## Erasure

Erasure removes personal text while keeping the structure of the timeline:

- **Player messages** can be erased for a case (`POST /case/{ref}/transcript/erase-player`, administrator). The
  player's message text and attachments are removed, the entries stay, and the appeal protocol files are
  regenerated without the text.
- **A Discord participant** can be erased (`POST /case/{ref}/participants/{id}/erase`, administrator). Their Discord
  id and name are cleared and the erasure is marked on the participant.
- **A staff member** who is anonymised loses the name shown on every entry they wrote.

A failed protocol regeneration is counted in `blackhole.protocol.failures` and finished by the protocol reconciler.

## Who sees what

- **Staff** (viewers and up) read the timeline, the case list and the groups. Moderators write: case fields, notes,
  staff messages. Administrators redact and export.
- **Players** see only the part of the conversation that the portal allows. The allow-list is in code
  (`CaseEventPayload.PORTAL_VISIBLE_TYPES`): the message types, the appeal and ban ID markers, the ticket markers
  `ticket.opened` and `ticket.transcript_complete`, and shared evidence. `appeal.filed` and `appeal.decided` appear
  as bare markers whatever their visibility. Everything else stays staff-only, including `ticket.archived` and
  `ticket.channel_deleted`.
- **Discord** writes messages only. It cannot decide, reissue or change a punishment.

## Transcripts and protocols

An administrator can export the conversation of a case as JSON or text (`GET /case/{ref}/transcript`). The export
is recorded as a `transcript.exported` entry (format and entry count, never content) before the file is handed out.
The protocol of a decided appeal is generated from the stored entries only and kept as evidence; see
`BLACKHOLE_PROTOCOL_*` in `application.yml`.

## Configuration reference

| Key                                      | Env variable                                | Default |
|------------------------------------------|---------------------------------------------|---------|
| `blackhole.case.reconcile.interval`      | `BLACKHOLE_CASE_RECONCILE_INTERVAL`         | `10m`   |
| `blackhole.case.reconcile.look-back`     | `BLACKHOLE_CASE_RECONCILE_LOOK_BACK`        | `P2D`   |
| `blackhole.case.reconcile.grace-period`  | `BLACKHOLE_CASE_RECONCILE_GRACE_PERIOD`     | `PT5M`  |

Metrics: `blackhole.case.record.failures`, `blackhole.protocol.failures` (by reason) and `blackhole.protocol.stored`.

## Routes

All under `/case`:

| Method and path                                  | Purpose                                      |
|--------------------------------------------------|----------------------------------------------|
| `GET /case`, `GET /case/groups`                  | List cases and group them by player          |
| `GET /case/{reference}`                          | One case                                     |
| `GET /case/{reference}/timeline`                 | The timeline, paged by `occurredAt:seq`      |
| `PATCH /case/{reference}`, `POST /case/bulk`     | Case fields, one case or many                |
| `POST /case/{reference}/notes`, `PUT .../notes/{noteId}`, `POST .../notes/{noteId}/redact` | Notes |
| `POST /case/{reference}/messages`, `PUT`/`DELETE .../messages/{messageId}`, `POST .../messages/{messageId}/redact` | Conversation |
| `GET /case/{reference}/transcript`, `POST /case/{reference}/transcript/erase-player` | Export and erasure |
| `POST /case/{reference}/ban-id/leak`, `POST /case/{reference}/ban-id/reissue` | Ban ID state |
| `POST /case/{reference}/participants/{participantId}/erase` | Discord participant erasure      |
| `GET /case/{reference}/protocol`, `GET /case/{reference}/protocol/{evidenceId}[/download]` | Appeal protocols |
| `GET /case/{reference}/events`                   | Live change signal (SSE)                     |

`GET` never creates a case row. The first write does.
