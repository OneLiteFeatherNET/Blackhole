# evasion-detection Specification

## Purpose
Detects likely ban evasion by correlating login sightings of different player accounts that
share an IP address, without ever storing the IP in a reversible form. Correlation data is
treated as personal data with its own bounded retention period.

## Requirements

### Requirement: Login sighting recording
The system SHALL accept login sightings via `POST /evasion/record` with an `owner` (a 128-character hex SHA-512 player hash) and a non-blank `ip`, and SHALL respond with HTTP 200 once the sighting is recorded and checked for evasion.

#### Scenario: Sighting is recorded
- **WHEN** the proxy reports a login for a hashed owner and an IP while detection is configured
- **THEN** the response is HTTP 200
- **AND** a sighting linking the owner to the IP's keyed hash exists

#### Scenario: Malformed owner hash
- **WHEN** a sighting is submitted with an `owner` that is not a 128-character hex string
- **THEN** the request is rejected with a validation error

### Requirement: Keyed, non-reversible IP storage
The system MUST store only an HMAC-SHA512 of the IP keyed with `blackhole.evasion.ip-salt` for every sighting recorded through `POST /evasion/record`, and MUST NOT persist the raw IP address in any form on that path. Sessions recorded through `player-intelligence` store the clear IP as stated there and also store the same keyed token, so that correlation reads one token for both sources.

#### Scenario: Stored token is not the IP
- **WHEN** a sighting is recorded for an IP through `POST /evasion/record` or through a session report
- **THEN** the persisted record contains a 128-character hex token derived from the IP and salt
- **AND** a sighting recorded through `POST /evasion/record` does not persist the raw IP

#### Scenario: Same IP yields the same token
- **WHEN** two sightings for the same IP are recorded under the same salt, one through each path
- **THEN** both are stored under the same token so they can be correlated

### Requirement: Detection disabled without a salt
When `blackhole.evasion.ip-salt` is unset or blank, the system MUST respond to `POST /evasion/record` with HTTP 503 and MUST NOT record, hash or correlate anything.

#### Scenario: Salt not configured
- **WHEN** a sighting is submitted while no IP salt is configured
- **THEN** the response is HTTP 503
- **AND** nothing is stored

### Requirement: Sighting refresh
For an owner and IP token pair that was already recorded, the system SHALL update the existing sighting's last-seen time and increment its occurrence count instead of creating a duplicate.

#### Scenario: Repeat login from the same IP
- **WHEN** the same owner logs in again from the same IP
- **THEN** a single sighting exists for that pair with an occurrence count of 2 and a refreshed last-seen time

### Requirement: Evasion signal on shared IP
After each recorded sighting or session, the system SHALL check whether more than one distinct owner has a sighting on the same IP token with a last-seen time within `blackhole.evasion.detection-window-days` (default 7), reading both the legacy sightings and the session records, and if so MUST publish an `evasion.detected` event containing the token and the list of distinct owner hashes.

#### Scenario: Two accounts share an IP within the window
- **WHEN** owner B logs in from an IP that owner A used 2 days earlier
- **THEN** an `evasion.detected` event is published listing both owner hashes and the token

#### Scenario: One account on a legacy row and one on a session
- **WHEN** owner A has a legacy sighting for an IP and owner B reports a session from the same IP within the window
- **THEN** an `evasion.detected` event is published listing both owner hashes

### Requirement: No signal for a single account
The system MUST NOT raise an evasion signal when only one distinct owner has used the IP token within the detection window, including when other owners used it only before the window started.

#### Scenario: Single account on an IP
- **WHEN** an owner logs in repeatedly from the same IP and no other owner has used it
- **THEN** no `evasion.detected` event is published

#### Scenario: Other account outside the window
- **WHEN** owner B logs in from an IP that owner A last used 10 days earlier with a 7-day window
- **THEN** no `evasion.detected` event is published

### Requirement: Retention sweep
The system SHALL periodically, on the `blackhole.evasion.retention-sweep-cron` schedule (default 03:30 daily), permanently delete every legacy sighting whose last-seen time is older than `blackhole.evasion.retention-days` (default 90). Session records are deleted by the session retention in `player-intelligence`, not by this sweep.

#### Scenario: Stale sighting is purged
- **WHEN** the retention sweep runs and a legacy sighting was last seen 100 days ago
- **THEN** that sighting is deleted

#### Scenario: Recent sighting is kept
- **WHEN** the retention sweep runs and a legacy sighting was last seen 10 days ago
- **THEN** that sighting is retained

#### Scenario: Session records are not touched by the evasion sweep
- **WHEN** the evasion retention sweep runs and a session record is 30 days old
- **THEN** the session record is retained

### Requirement: Configurable windows
The detection window, retention period and retention sweep schedule SHALL each be configurable through `blackhole.evasion.detection-window-days`, `blackhole.evasion.retention-days` and `blackhole.evasion.retention-sweep-cron` (environment-variable overridable), independently of one another.

#### Scenario: Shortened detection window
- **WHEN** the detection window is configured to 1 day
- **THEN** only sightings last seen within the past day are considered for correlation

### Requirement: Read sightings for a player
The system SHALL answer `GET /evasion/{owner}/sightings` for VIEWER and above (not PROXY) with the other owners that shared a hashed address with `owner` inside the detection window, each with its owner hash, the reason `SHARED_IP`, the number of shared addresses and its first and last sighting, at most 50 and newest first. A malformed owner SHALL be answered with 400.

#### Scenario: Two owners on one address
- **WHEN** owners A and B were recorded from the same IP and a viewer requests the sightings of A
- **THEN** the response lists B with reason `SHARED_IP` and no IP or token

#### Scenario: No shared address
- **WHEN** a viewer requests the sightings of an owner nobody shares an address with
- **THEN** the response is 200 with an empty `linkedOwners`

### Requirement: Sightings carry no address
The sightings response MUST NOT contain an IP, a token or a raw UUID.

#### Scenario: Response is free of addresses
- **WHEN** a viewer requests the sightings of an owner that shares an address
- **THEN** the body contains no IP, no token and no raw UUID

### Requirement: Sightings without a salt
When `blackhole.evasion.ip-salt` is unset the sightings response SHALL be 200 with `detectionEnabled` false and no owners.

#### Scenario: Detection is off
- **WHEN** a viewer requests sightings while no salt is configured
- **THEN** the response is 200 with `detectionEnabled` false and no owners

### Requirement: Client fingerprint signal
The system SHALL link two distinct owners that share a stored client fingerprint inside the fingerprint window (default 14 days) and SHALL report each link with its origin: `IP`, `CLIENT` or `BOTH`. A fingerprint shared by more than the configured maximum of owners (default 5) inside the window MUST link nobody. A `CLIENT`-only link SHALL be presented as a weak hint.

#### Scenario: Same fingerprint, different accounts
- **WHEN** two owners submit the same rare fingerprint within the window
- **THEN** each is linked to the other with origin `CLIENT`

#### Scenario: Same fingerprint and same IP
- **WHEN** the owners also share an IP token inside the IP window
- **THEN** the link has origin `BOTH`

#### Scenario: Common fingerprint
- **WHEN** six owners share one fingerprint inside the window
- **THEN** none of them is linked by it

#### Scenario: Outside the window
- **WHEN** the other owner was last seen with the fingerprint before the window
- **THEN** no link is reported

### Requirement: Client signal events
For links with origin `CLIENT` or `BOTH` the system SHALL publish an `evasion.client_match` event with the hashed owners and the origin and MUST NOT include the fingerprint, any trait or any IP. The existing `evasion.detected` event SHALL keep being published for the IP signal only.

#### Scenario: Event content
- **WHEN** a client match is found
- **THEN** the event holds owner hashes and the origin and no fingerprint value

### Requirement: Sightings response carries the origin
`GET /evasion/{owner}/sightings` SHALL add the origin to each linked owner and MUST still contain neither an address nor a fingerprint. With fingerprinting disabled only the IP origin is reported.

#### Scenario: Response content
- **WHEN** staff read the sightings of an owner linked by fingerprint
- **THEN** the linked owner appears with origin `CLIENT` and no fingerprint or address is returned

### Requirement: Fingerprint submission route
`POST /evasion/fingerprint` SHALL accept the owner hash, the brand, channels and mods from the `PROXY` role only, SHALL answer 200 once stored, 503 when fingerprinting is off and a validation error for a malformed owner hash or oversized trait lists (at most 64 characters brand, 256 channels, 256 mods, 128 characters each).

#### Scenario: Oversized list
- **WHEN** more than 256 channels are submitted
- **THEN** the request is rejected with a validation error and nothing is stored
