# punishment-management Specification

## Purpose
Define reusable punishment templates, apply them to player profiles keyed by hashed UUIDs, track the active ban and chat slots with full history, expire and revoke punishments, and propagate every change to proxies through domain events and Redis.

## Requirements

### Requirement: Punishment templates
The system SHALL let callers create, update, list, fetch and delete punishment templates under `/template`. A template MUST carry a unique kebab-case key, a reason, a section key of an existing section, an escalation group, an optional escalation window, one or more ordered steps each with a positive ISO-8601 duration and a non-negative `eloCost`, and a metadata map. Creation MUST reject a supplied identifier; update MUST require the identifier of an existing template.

#### Scenario: Create a template
- **WHEN** `POST /template/` is called with key `hacking`, reason, section `network`, steps P1D/100, P7D/150, P30D/250 and no identifier
- **THEN** the template is stored with its three steps in order and returned with a generated identifier
- **AND** its escalation group defaults to `hacking`

#### Scenario: Create with identifier rejected
- **WHEN** `POST /template/` is called with an identifier set
- **THEN** the request is rejected and no template is created

#### Scenario: Permanent template rejected
- **WHEN** a template is submitted without steps, or with a step that has no duration, a zero or negative duration, or a negative eloCost
- **THEN** the request is rejected with a validation error

#### Scenario: Unknown section rejected
- **WHEN** a template references a section key that does not exist
- **THEN** the request is rejected and no template is stored

#### Scenario: Update a missing template
- **WHEN** `POST /template/update` references an identifier that does not exist
- **THEN** the response is 404

#### Scenario: Update without identifier
- **WHEN** `POST /template/update` is called without an identifier
- **THEN** the response is 400

#### Scenario: Duplicate key rejected
- **WHEN** a template is created with a key another template already uses
- **THEN** the response is 409

### Requirement: Template duration determines expiry
A punishment applied from a template SHALL receive an expiration date equal to the application time plus the duration of the selected escalation step. Only punishments created by the system's permanent escalation MAY be permanent.

#### Scenario: Temporary template
- **WHEN** a template whose selected step has duration P3D is applied
- **THEN** the created punishment expires three days after application

#### Scenario: Permanent template
- **WHEN** the system escalates a player in a section
- **THEN** the created punishment has no expiration date, no template and is marked permanent

### Requirement: Template deletion blocked while referenced
The system SHALL refuse to delete a template that is referenced by any punishment, responding with 409 Conflict and leaving the template intact. Deleting an unknown template MUST respond 404.

#### Scenario: Delete a referenced template
- **WHEN** `DELETE /template/delete/{identifier}` targets a template used by at least one punishment
- **THEN** the response is 409 and the template still exists

#### Scenario: Delete an unused template
- **WHEN** `DELETE /template/delete/{identifier}` targets a template with no punishments
- **THEN** the template is removed and returned

### Requirement: Applying a template creates a punishment
`POST /punishment/apply` with owner and template (key or identifier) SHALL, for a caller with at least `MODERATOR` or the `PROXY` role, create a temporary punishment from the template in its section, recording the source from the verified token (or the proxy's `onBehalfOf`) and timestamps, create the profile if absent, and return the punishment, the section, the selected step and step count, the section score before and after the ELO cost, and any escalation it caused. The request MUST NOT carry a client-supplied source; a client-sent source is ignored. Unknown templates, disabled sections or invalid owner hashes MUST produce an error result without any change.

#### Scenario: Apply to a first-time offender
- **WHEN** template `spam` (section `chat`, first step eloCost 50) is applied to an owner without a profile
- **THEN** a profile is created holding the new punishment as the active `chat` punishment
- **AND** the response reports step 1 of the template's steps and `chat` score 1000 before and 950 after
- **AND** `profile.created` and `punishment.created` events are published

#### Scenario: Source is the verified caller
- **WHEN** a moderator applies a template
- **THEN** the punishment's source and `recorded_by_oid` equal the moderator's `oid`

#### Scenario: Unknown template
- **WHEN** a punishment is applied with a template key that does not exist
- **THEN** the response is 404 and no punishment, deduction or profile is created

#### Scenario: Application causes escalation
- **WHEN** the ELO cost drops the section score below its permanent threshold
- **THEN** the response includes the permanent punishment created by the escalation

### Requirement: Active punishment slots with history rotation
Each profile SHALL hold at most one active punishment per section. Applying a punishment MUST move only the currently active punishment of the same section into history and then occupy that section's slot; active punishments of other sections MUST remain untouched. History entries MUST be retained.

#### Scenario: New ban replaces an active ban
- **WHEN** a `network` template is applied to a profile with an active `network` ban
- **THEN** the previous ban is moved to history and the new punishment becomes the active `network` punishment

#### Scenario: Chat punishment slot
- **WHEN** a `chat` template is applied to a profile with an active `network` ban
- **THEN** the new punishment occupies the `chat` slot and the `network` ban stays active

### Requirement: Template ELO delta
When a template is applied by any source other than the ELO system itself, the system SHALL deduct the selected step's `eloCost` from the owner's score in the template's section with reason PUNISHMENT_APPLIED, referencing the punishment and template, and record the deducted cost on the punishment. A cost of 0 MUST NOT create an ELO event.

#### Scenario: Manual ban with ELO delta
- **WHEN** a staff source applies a `network` template whose selected step has eloCost 200
- **THEN** the owner's `network` score decreases by 200 with reason PUNISHMENT_APPLIED
- **AND** the punishment records an ELO cost of 200

#### Scenario: ELO-triggered punishment
- **WHEN** the ELO system itself creates a punishment
- **THEN** no ELO cost is deducted for that punishment

### Requirement: Scheduled expiry sweep
The system SHALL periodically (`blackhole.punishment.expiry.sweep-interval`, default 1 minute) scan profiles with an active punishment and move every punishment whose expiration date has passed into history, clearing its slot and publishing `punishment.expired` with owner, punishment identifier and type.

#### Scenario: Temporary ban expires
- **WHEN** the sweep runs after an active ban's expiration date has passed
- **THEN** the ban moves to history, the ban slot is cleared and `punishment.expired` is published

#### Scenario: Permanent punishment is never swept
- **WHEN** the sweep runs over a profile whose active punishment has no expiration date
- **THEN** the punishment stays active

### Requirement: Expired punishments are cleared on profile read
When a profile is read via `GET /profile/{owner}`, any active punishment whose expiration date has passed SHALL be moved to history and `punishment.expired` published before the profile is returned, so a read never reports an expired punishment as active.

#### Scenario: Read after expiry before the sweep
- **WHEN** a profile is read whose active chat punishment expired since the last sweep
- **THEN** the returned profile has an empty chat slot and the punishment appears in history

### Requirement: Manual revocation
The system SHALL let callers with at least `MODERATOR` or the `PROXY` role revoke an owner's active punishment in a section via `POST /punishment/revoke` with owner and section, recording the verified identity (or the proxy's `onBehalfOf`) in the metadata as `revokedBy` with `recordedByOid`, moving it to history and publishing `punishment.revoked` with the section. Revoking a permanent punishment MUST set the owner's score in that section to the section's pardon score. A staff revoke of a temporary punishment MUST NOT refund the ELO cost it was charged; only a granted appeal that fully lifts it does (see `appeal-workflow`). If there is no active punishment in that section the response MUST be 404.

#### Scenario: Revoke an active mute
- **WHEN** the revoke endpoint is called for section `chat` of an owner with an active chat punishment
- **THEN** the punishment moves to history with `revokedBy` recorded from the token and the `chat` slot is cleared
- **AND** `punishment.revoked` is published with owner, punishment identifier, section and revokedBy

#### Scenario: Revoking a temporary punishment does not refund its cost
- **WHEN** a staff temporary `chat` mute that cost 80 ELO is revoked via the revoke endpoint
- **THEN** the owner's `chat` score is unchanged by the revoke

#### Scenario: Revoke a permanent ban
- **WHEN** a permanent `network` ban is revoked for an owner with `network` score 150 and pardon score 700
- **THEN** the owner's `network` score becomes 700 with reason PARDON_RESET

#### Scenario: Nothing to revoke
- **WHEN** the revoke endpoint is called for a section without an active punishment
- **THEN** the response is 404

### Requirement: Punishment listing
The system SHALL expose `GET /punishment` returning all punishments, active and historical, paginated.

#### Scenario: List punishments
- **WHEN** `GET /punishment` is requested
- **THEN** a page of punishment entries is returned

### Requirement: Profile management and read
The system SHALL expose profile endpoints under `/profile` to create, update, delete, list and fetch punishment profiles by hashed owner, returning 404 when fetching an unknown owner. Every owner path parameter MUST be validated as a 128-character hexadecimal SHA-512 hash, and update MUST reject a body whose owner differs from the path owner.

#### Scenario: Fetch unknown profile
- **WHEN** `GET /profile/{owner}` is requested for an owner without a profile
- **THEN** the response is 404

#### Scenario: Owner mismatch on update
- **WHEN** `POST /profile/update/{owner}` is called with a body owner different from the path owner
- **THEN** the response is 400 and nothing is changed

### Requirement: Owners are hashed identifiers
The system MUST identify players in punishment profiles and punishments only by the SHA-512 hash of their UUID and MUST NOT store raw player UUIDs, so stored and published punishment data contains no directly identifying player key.

#### Scenario: Raw UUID rejected as owner
- **WHEN** a profile request uses a raw UUID instead of a SHA-512 hash as owner
- **THEN** the request fails validation

### Requirement: Punishment domain events
The system SHALL publish domain events for punishment lifecycle changes: `punishment.created` (owner, punishment identifier, template identifier, type, and expiresAt when temporary), `punishment.expired`, `punishment.revoked`, and `profile.created` when a profile is first created, plus `profile.updated` and `profile.deleted` for direct profile writes.

#### Scenario: Temporary punishment event payload
- **WHEN** a temporary punishment is created
- **THEN** the `punishment.created` event includes its expiresAt timestamp

### Requirement: Redis mirroring for proxies
The system SHALL mirror active punishment state per section into Redis key `blackhole:punish:{section}:{owner}` with a TTL equal to the remaining duration (none if permanent) on `punishment.created`, and delete it on `punishment.expired`, `punishment.revoked` or a lifting appeal grant. Each change MUST be published on `blackhole.punishment.sync` including section and enforcement kind; Redis failures MUST NOT fail the originating write.

#### Scenario: Temporary ban mirrored with TTL
- **WHEN** a `punishment.created` event for a temporary `network` ban is processed
- **THEN** key `blackhole:punish:network:<owner>` is set with a TTL equal to the remaining duration and a SET message with enforcement BAN is published

#### Scenario: Revocation clears Redis
- **WHEN** a `punishment.revoked` event for a `chat` punishment is processed
- **THEN** key `blackhole:punish:chat:<owner>` is deleted and a CLEARED message is published on the sync channel

#### Scenario: Expiry of a mute clears the mute key
- **WHEN** a `chat` punishment expires, whether by the sweep or on profile read
- **THEN** key `blackhole:punish:chat:<owner>` is deleted and a CLEARED message for section `chat` is published

### Requirement: Cache invalidation on punishment writes
Every write that changes a profile's punishment state (apply, revoke, expiry sweep, direct profile create/update/delete) SHALL evict the shared cache entry for that owner's profile, so that every replica observes the change on its next read without a separate invalidation broadcast.

#### Scenario: Revocation invalidates cache
- **WHEN** an active ban is revoked
- **THEN** the cached profile for that owner is evicted from the shared cache
- **AND** the next profile read on any replica reflects the revocation

### Requirement: List imported punishments without a template
The system SHALL let an `ADMIN` read `GET /admin/import/punishments`, answering the punishments imported from a vanilla ban list that are linked to no template, grouped by their original reason (`importedReason`, else the stored `reason`, else `Imported vanilla ban`), the largest group first, with the total.

#### Scenario: Grouped by reason
- **WHEN** three imported punishments without a template exist, two with the reason `Hacking` and one with `Spam`
- **THEN** the groups are `Hacking` with count 2, then `Spam` with count 1, and the total is 3

#### Scenario: Not an admin
- **WHEN** a moderator reads the list
- **THEN** the response is HTTP 403

### Requirement: Link imported punishments to a template
The system SHALL let an `ADMIN` link imported punishments that have no template to a template via `POST /admin/import/punishments/retemplate`, selecting those with an original reason (`reason`) or a list (`identifiers`, at most 500), exactly one of the two. The template MUST exist, be in an enabled section and not in a `MUTE` section. Only the template changes: no score, ELO event, escalation field or duration; the original reason is kept as `importedReason`.

#### Scenario: Link by reason
- **WHEN** an admin links the reason `Hacking` to a ban template
- **THEN** every imported punishment without a template and with that reason has the template and keeps `importedReason`
- **AND** no score changed

#### Scenario: Mute template
- **WHEN** the template is in a mute section
- **THEN** the response is HTTP 400 and nothing changes

### Requirement: Re-templating is idempotent and announced
A punishment that already has a template MUST NOT be overwritten, one that already has the target template is counted as unchanged, and a punishment that is not an import, does not exist or lies in another section than the template is counted as skipped, so repeating a request changes nothing. Each change SHALL evict the cached profile and, for an active punishment, publish `punishment.updated` so the proxy mirror carries the template's reason.

#### Scenario: Repeat is a no-op
- **WHEN** the same request is sent a second time
- **THEN** nothing is linked again and no second case event is recorded

#### Scenario: Never overwrite
- **WHEN** a selected punishment already has another template
- **THEN** it is counted as skipped and keeps that template

### Requirement: Re-templating is recorded on the case
Linking an imported punishment to a template SHALL record `punishment.retemplated` on its case after the write, with the template id, the verified actor of the token and the dedupe key `retemplated:<punishment>:<template>`. A recording failure MUST NOT fail the link.

#### Scenario: Actor from the token
- **WHEN** an admin links a punishment
- **THEN** its case has a `punishment.retemplated` event with that admin as verified actor

### Requirement: Warning punishment kind

The punishment kind set SHALL include `WARN` in addition to the kinds of `add-kick`. A punishment of kind `WARN` MUST NOT be read, expired, revoked or mirrored as an active punishment: active-state reads, expiry, revocation, profile slot placement and the proxy mirror SHALL consider only kind `PUNISHMENT`.

#### Scenario: Revocation of a warning

- **WHEN** staff try to revoke a warning through the active-punishment revoke route
- **THEN** the request is refused with 409 and nothing changes; a warning is lifted only by an appeal

#### Scenario: Warning kind is excluded from active reads

- **WHEN** the active punishments of a player with only a warning are read
- **THEN** the list is empty

### Requirement: Warning template step

A template step of kind `WARN` SHALL apply as a warning: a row of kind `WARN` with the template's reason, no duration and no slot. Its `eloCost` SHALL apply as for any template step, and it SHALL count towards escalation of its group, within the template's `warnWindow` when one is set.

#### Scenario: Warning step creates no ban

- **WHEN** a template whose first step is `WARN` is applied to a player
- **THEN** a warning row is created, the player's active slots are unchanged and no proxy mirror entry is written

#### Scenario: Warning step with a duration

- **WHEN** a template with a `WARN` step carries a duration
- **THEN** the template is refused with 400

#### Scenario: Escalation from warning to kick

- **WHEN** a template has steps `WARN`, `KICK` and `PUNISH P1D`, and a player has one warning in the group within the window
- **THEN** the next application selects the `KICK` step

### Requirement: Warning domain events

The backend SHALL publish `punishment.warned` for each warning after the write, with the payload defined by `player-warning`. A failed publish SHALL NOT fail the write, and the warning stays pending until acknowledged.

#### Scenario: Publish failure

- **WHEN** the NATS publish fails after a warning is written
- **THEN** the warning is kept, the failure is logged without the reason text, and the request still succeeds

### Requirement: Escalation step selection
When a template is applied, the system SHALL select step `min(n, stepCount - 1)` (zero-based), where `n` is the number of the owner's earlier punishments in the template's escalation group created within the escalation window (template value or `blackhole.punishment.escalation.default-window`, default P365D) that were not revoked and not lifted by a granted appeal. Expired punishments MUST count.

#### Scenario: Second offence uses second step
- **WHEN** template `hacking` (steps P1D, P7D, P30D) is applied to a player who has one expired `hacking` punishment from last month
- **THEN** the new punishment lasts 7 days and is recorded as step 2 of 3

#### Scenario: Beyond the last step
- **WHEN** the player already has three counted punishments in the group
- **THEN** the last step (P30D) is applied again

#### Scenario: Old offences outside the window
- **WHEN** the player's only earlier `hacking` punishment is older than the escalation window
- **THEN** the first step is applied

#### Scenario: Lifted punishment does not count
- **WHEN** the player's earlier punishment in the group was revoked or lifted on appeal
- **THEN** it is not counted for step selection

### Requirement: Shared escalation groups
Templates SHALL be able to share an escalation group, so that punishments from any template of the group count towards each other's steps; each template uses its own steps.

#### Scenario: Variants of one offence escalate together
- **WHEN** templates `killaura` and `fly` both use escalation group `hacking` and a player with one counted `killaura` punishment is punished with `fly`
- **THEN** `fly`'s second step is applied

### Requirement: Escalation details are recorded
Every template-based punishment SHALL record its escalation group, selected step, step count and deducted ELO cost, so its history entry stays explainable after the template is edited or deleted.

#### Scenario: Template edited later
- **WHEN** a template's steps are changed after a player was punished with it
- **THEN** the player's history still shows the original step, duration and ELO cost
