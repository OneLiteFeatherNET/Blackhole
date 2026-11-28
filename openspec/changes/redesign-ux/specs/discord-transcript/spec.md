## MODIFIED Requirements

### Requirement: Author attribution
A message SHALL be `VERIFIED` staff only when its author has the staff role at the time of writing and a live Discord link to a staff account, in which case `actor_oid` is the linked `oid`; with the role but no link it is `UNVERIFIED` staff; the ticket's bound user is the player; any other human is external. A later role or link change MUST NOT alter recorded events. The Discord channel SHALL show a verified staff message under the staff member's display name with the avatar as the author icon, and SHALL show an unverified message as "Unverified staff" with the Discord name.

#### Scenario: Linked staff with role
- **WHEN** a linked staff member with the role and a display name writes
- **THEN** the event is `VERIFIED` with their `oid` and the channel shows the display name and avatar

#### Scenario: Role without link
- **WHEN** a member with the role but no link writes
- **THEN** the event is `UNVERIFIED` and the channel shows "Unverified staff" with the Discord name

#### Scenario: Role removed later
- **WHEN** the role is removed after a message was recorded
- **THEN** the recorded event is unchanged

#### Scenario: Discord cannot decide
- **WHEN** a Discord author of any kind writes
- **THEN** no appeal decision, punishment or leak reissue is performed
