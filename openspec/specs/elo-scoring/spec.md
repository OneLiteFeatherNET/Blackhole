# elo-scoring Specification

## Purpose
Maintain a dual-ELO behavior standing (chat and gameplay) for every player, fed by chat toxicity scoring, reports and applied punishments, so that crossing configured thresholds automatically punishes a player without requiring a moderator to be online.

## Requirements

### Requirement: Independent chat and gameplay tracks
The system SHALL maintain, per player profile keyed by the SHA-512-hashed owner, two independent scores: a CHAT track and a GAMEPLAY track. A delta applied to one track MUST NOT change the score of the other track.

#### Scenario: Chat delta leaves gameplay untouched
- **WHEN** a negative delta is applied to a player's CHAT track
- **THEN** the CHAT score changes by that delta
- **AND** the GAMEPLAY score remains unchanged

### Requirement: Baseline score for new profiles
The system SHALL create an ELO profile lazily on the first delta for an owner, initializing both tracks to the configured baseline (`blackhole.elo.baseline`, default 1000) before applying that delta.

#### Scenario: First delta for an unknown player
- **WHEN** a delta of -50 is applied to the CHAT track of an owner that has no ELO profile
- **THEN** a profile is created with both tracks starting at the baseline
- **AND** the resulting CHAT score is baseline minus 50 while GAMEPLAY stays at baseline

### Requirement: Audited score changes
Every change to a track score, including decay recovery, SHALL be recorded as an immutable history event containing the owner, track, signed delta, reason code, optional evidence reference, resulting score, timestamp and free-form metadata. Reason codes MUST distinguish toxicity flags, reports actioned, reporter rewards, applied punishments, decay recovery and other signal sources.

#### Scenario: Delta produces a history event
- **WHEN** any delta is applied to a track
- **THEN** a history event is persisted with the delta, reason code and resulting score

#### Scenario: Decay produces a history event
- **WHEN** decay recovery raises a track score
- **THEN** a history event with reason code DECAY_RECOVERY and the number of elapsed intervals is persisted

### Requirement: Soft threshold triggers automatic temporary punishment
When a track score crosses below `blackhole.elo.soft-threshold` (default 700) but not below the perma-ban threshold, the system SHALL automatically apply a temporary punishment attributed to the fixed ELO system source: a CHAT mute for the chat track (duration `auto-ban.chat-soft-duration`, default PT24H) or a NETWORK ban for the gameplay track (duration `auto-ban.gameplay-soft-duration`, default P3D).

#### Scenario: Chat score drops below the soft threshold
- **WHEN** a player's CHAT score moves from at or above the soft threshold to below it
- **THEN** a temporary CHAT punishment is applied using the automatic chat timeout template
- **AND** the punishment metadata records the reason code of the triggering signal

#### Scenario: Automatic template is created on demand
- **WHEN** a soft-threshold crossing occurs and no automatic template for that track exists yet
- **THEN** the system creates one with the configured soft duration and an ELO delta of zero, and reuses it for later crossings

### Requirement: Perma-ban threshold triggers permanent ban
When a track score crosses below `blackhole.elo.perma-ban-threshold` (default 300), the system SHALL apply the operator-configured perma-ban template for that track (`perma-ban-template.chat-id` / `perma-ban-template.gameplay-id`), attributed to the ELO system source. If no template is configured or the configured template no longer exists, the system MUST skip the ban, log a warning and never invent a template.

#### Scenario: Configured perma-ban template is applied
- **WHEN** a player's GAMEPLAY score crosses below the perma-ban threshold and a gameplay perma-ban template is configured
- **THEN** that template is applied to the player
- **AND** the soft-threshold punishment is not additionally applied for the same delta

#### Scenario: No perma-ban template configured
- **WHEN** a player's CHAT score crosses below the perma-ban threshold and no chat perma-ban template is configured
- **THEN** no punishment is applied and a warning is logged
- **AND** the threshold-crossed event reports `templateConfigured` as false

### Requirement: Thresholds act only on genuine downward crossings
The system SHALL trigger an automatic punishment only when the score before the delta was at or above a threshold and the score after the delta is below it. Further violations while already below a threshold MUST NOT re-trigger that threshold's punishment.

#### Scenario: Player already below the soft threshold
- **WHEN** a player whose CHAT score is already below the soft threshold (but above the perma-ban threshold) receives another negative delta that keeps the score above the perma-ban threshold
- **THEN** no new automatic punishment is applied

### Requirement: Threshold crossing event
Every soft or hard threshold crossing SHALL publish an `elo.threshold_crossed` domain event containing the owner, track, tier (SOFT or HARD) and resulting score; HARD events MUST additionally include whether a perma-ban was actually applied (`templateConfigured`).

#### Scenario: Soft crossing publishes event
- **WHEN** a GAMEPLAY score crosses below the soft threshold
- **THEN** an `elo.threshold_crossed` event with tier SOFT and the resulting score is published

### Requirement: Decay recovery toward baseline
A track score below baseline SHALL recover by `blackhole.elo.decay.recovery-per-day` (default 10) for every full elapsed `decay.interval-ms` (default one day) since the track was last updated. Recovery MUST be capped at the baseline and MUST never raise a score that is already at or above baseline.

#### Scenario: Recovery capped at baseline
- **WHEN** a CHAT score of 995 with baseline 1000 has 3 full decay intervals elapsed
- **THEN** the score recovers to exactly 1000, not 1025

#### Scenario: Score above baseline does not decay
- **WHEN** a track score is above baseline because of rewards
- **THEN** decay leaves it unchanged

### Requirement: Decay is reconciled lazily and by a scheduled sweep
The system SHALL reconcile pending decay on a track before applying any new delta to it, and SHALL also run a scheduled sweep (`blackhole.elo.decay.sweep-cron`, default daily at 03:00) over all ELO profiles so inactive players recover without any new signal.

#### Scenario: Inactive player recovers via sweep
- **WHEN** the scheduled decay sweep runs and a profile has a below-baseline track with elapsed decay intervals
- **THEN** the recovery is applied and persisted without any new delta for that player

#### Scenario: Pending decay applied before a new delta
- **WHEN** a delta is applied to a track that has elapsed decay intervals pending
- **THEN** decay is applied first and the new delta is applied on top of the recovered score

### Requirement: Chat toxicity scoring

The system SHALL expose `POST /elo/chat` accepting a SHA-512-hashed owner and a message of at most 512 characters, score the message with the replaceable toxicity scorer returning a value between 0 and 1, and return whether it was flagged and the score. A message SHALL be flagged when its score reaches `blackhole.elo.chat.toxicity.flag-threshold` (default 0.5). A flagged message in mode `ENFORCE` MUST apply a CHAT delta of `flag-delta` (default -50) multiplied by the score, rounded, with reason code TOXICITY_FLAG.

#### Scenario: Toxic message is flagged

- **WHEN** a chat message scores 0.6 in category `INSULT` against the default flag threshold, in mode `ENFORCE` with the default flag delta
- **THEN** the response reports flagged true with score 0.6
- **AND** a CHAT delta of -30 is applied to the owner

#### Scenario: Clean message is not flagged

- **WHEN** a chat message scores below the flag threshold
- **THEN** the response reports flagged false and no delta or evidence is recorded

### Requirement: Chat evidence stores only a hash

When the automatic toxicity flow flags a chat message in `ENFORCE` mode, the system SHALL persist a CHAT_MESSAGE evidence record containing only a hash of the message, with an expiry `evidence-retention-days` (default 60) in the future, and reference it from the ELO history event. The automatic flow MUST NOT persist the raw message text in the evidence record or the ELO history.

#### Scenario: Flagged message evidence

- **WHEN** a chat message is flagged in `ENFORCE` mode
- **THEN** the stored evidence contains the message hash and no raw text
- **AND** the resulting TOXICITY_FLAG history event references that evidence

#### Scenario: Attached chat log is separate

- **WHEN** a proxy attaches a chat excerpt to a punishment as CHAT_LOG evidence
- **THEN** it is stored as a punishment evidence item under the `punishment-evidence` capability, with its own retention and access rules
- **AND** the toxicity flow's hash-only records are unchanged

#### Scenario: Shadow flag stores no evidence record

- **WHEN** a chat message is flagged in `SHADOW` mode
- **THEN** no CHAT_MESSAGE evidence record is created and no ELO history event is written

### Requirement: Report outcome deltas
When a report is resolved as ACTIONED, the system SHALL apply `blackhole.elo.report.actioned-delta` (default -100) to the reported player's track derived from the report category (CHAT_ABUSE to CHAT; CHEATING and GRIEFING to GAMEPLAY; OTHER to none). If the resolution also applied a punishment, the reporter MUST receive `report.reward-delta` (default 50) on the same track.

#### Scenario: Actioned cheating report with punishment
- **WHEN** a CHEATING report is resolved ACTIONED with a punishment template applied
- **THEN** the reported player's GAMEPLAY track receives -100 with reason REPORT_ACTIONED
- **AND** the reporter's GAMEPLAY track receives +50 with reason REPORT_REWARDED

#### Scenario: Actioned report in category OTHER
- **WHEN** a report in category OTHER is resolved ACTIONED
- **THEN** no ELO delta is applied to either party

### Requirement: ELO profile and history read endpoints
The system SHALL expose `GET /elo/{owner}` returning the owner's current chat and gameplay scores, or 404 if no ELO profile exists, and `GET /elo/{owner}/history` returning that owner's ELO history events paginated.

#### Scenario: Profile not found
- **WHEN** `GET /elo/{owner}` is requested for an owner with no ELO profile
- **THEN** the response is 404

#### Scenario: Paginated history
- **WHEN** `GET /elo/{owner}/history` is requested for an owner with recorded events
- **THEN** a page of that owner's history events is returned

### Requirement: Warning template step costs ELO

A `WARN` template step SHALL apply its `eloCost` to the player's score, with the same history event and dedupe as any template step. The default `eloCost` of a warning step SHALL be 0, which changes no score and records no ELO event. A warning appealed and fully lifted SHALL refund its recorded cost once, with reason `APPEAL_REFUND`.

#### Scenario: Warning step with cost

- **WHEN** a template warning step with `eloCost` 5 is applied to a player
- **THEN** the player's score drops by 5 and one audited ELO event is recorded

#### Scenario: Warning step without cost

- **WHEN** a template warning step with `eloCost` 0 is applied
- **THEN** no score changes and no ELO event is recorded

#### Scenario: Lifted warning refunds its cost

- **WHEN** a warning with recorded cost 5 is fully lifted on appeal
- **THEN** the score rises by 5 once with reason `APPEAL_REFUND`

### Requirement: Term-list toxicity scorer

The default `ToxicityScorer` SHALL score a message in-process from configured word lists, one list per category (`INSULT`, `THREAT`, `SEXUAL`, `HATE`, `SPAM`). It SHALL normalise the message before matching, match terms on word boundaries, and remove allow-listed phrases before matching. The score SHALL be the highest weight among the matched categories, or 0 when none matched. A blank message SHALL score 0. The scorer MUST NOT make any network call.

#### Scenario: Obfuscated insult is matched

- **WHEN** a message contains `1d10t` and the list of category `INSULT` contains `idiot`
- **THEN** the category `INSULT` matches

#### Scenario: Spaced insult is matched

- **WHEN** a message contains `i.d.i.o.t`
- **THEN** the category `INSULT` matches

#### Scenario: Word boundaries

- **WHEN** a message contains `class` and the list of category `INSULT` contains `ass`
- **THEN** the category `INSULT` does not match

#### Scenario: Allow-listed phrase is not matched

- **WHEN** a message contains the allow-listed phrase `kill the dragon` and the list of category `THREAT` contains `kill`
- **THEN** the category `THREAT` does not match for that phrase

#### Scenario: Highest weight wins

- **WHEN** a message matches category `INSULT` with weight 0.6 and category `THREAT` with weight 1.0
- **THEN** the score is 1.0

### Requirement: Category weights and flag rule

Each category SHALL have a weight between 0 and 1 in configuration (`blackhole.elo.chat.toxicity.weights.<category>`). A matched category SHALL contribute its weight as the score of the message. A category whose weight is below the flag threshold MUST be reported without being flagged.

#### Scenario: Category below threshold is not flagged

- **WHEN** a message matches only category `SPAM` with weight 0.4 against a flag threshold of 0.5
- **THEN** the message is not flagged and the score is 0.4

#### Scenario: Per-category ELO strength

- **WHEN** a message matches only category `THREAT` with weight 1.0 in mode `ENFORCE` with the default flag delta
- **THEN** a CHAT delta of -50 is applied to the owner

### Requirement: Chat toxicity modes

The system SHALL read one chat toxicity mode from `blackhole.elo.chat.toxicity.mode`, one of `OFF`, `SHADOW` or `ENFORCE`, defaulting to `OFF`. In `OFF` the scorer MUST NOT be called. In `SHADOW` a flagged message MUST NOT change any ELO or create any evidence record. In `ENFORCE` the flag applies as in "Chat toxicity scoring".

#### Scenario: Default mode is off

- **WHEN** `blackhole.elo.chat.toxicity.mode` is not set
- **THEN** the mode is `OFF`

#### Scenario: Mode change takes effect at restart

- **WHEN** the mode is changed in configuration and the backend restarts
- **THEN** the new mode applies to later messages, with no code change

#### Scenario: Off makes no call

- **WHEN** the mode is `OFF` and a chat message is submitted
- **THEN** the scorer is not called and no flag is recorded

#### Scenario: Shadow records without effect

- **WHEN** a message is flagged in mode `SHADOW`
- **THEN** one metric is incremented and one log line is written with the category and the would-be delta
- **AND** the owner's ELO is unchanged

#### Scenario: Shadow log carries no text

- **WHEN** a message is flagged in mode `SHADOW`
- **THEN** the log line does not contain the message text or the owner hash

### Requirement: Fail-open toxicity scoring

A scorer failure SHALL record no delta, no flag and no evidence for that message. The failure MUST NOT block, delay or cancel the response to the chat signal request. The log line for a failure SHALL carry the outcome and the mode, and MUST NOT contain the message text.

#### Scenario: Scorer throws

- **WHEN** the scorer throws an exception for a message in mode `ENFORCE`
- **THEN** no delta and no evidence are recorded for that message
- **AND** the request still answers with flagged false
