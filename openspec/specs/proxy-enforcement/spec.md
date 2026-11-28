# proxy-enforcement Specification

## Purpose
Describes how the Velocity proxy plugin lets staff issue and revoke punishments, enforces active bans and mutes on players connected to the proxy, feeds chat and session data to the backend, and stays in sync with backend punishment state through a shared Redis mirror.

## Requirements

### Requirement: Plugin configuration
The proxy plugin SHALL read its settings from `config.json` in its data directory, containing `baseUrl` (default `http://localhost:8080`), `redisUri` (default `redis://localhost:6379`) and an `auth` object with `tenantId`, `clientId`, `clientSecret`, `scope` (default `api://<API id>/.default`) and an optional development-only `tokenUrl`. The `BLACKHOLE_*` environment variables for these auth keys MUST override the file. A missing file MUST be created with defaults.

#### Scenario: First start without a config file
- **WHEN** the proxy starts and `config.json` does not exist in the plugin data directory
- **THEN** the plugin writes `config.json` with `baseUrl` `http://localhost:8080`, `redisUri` `redis://localhost:6379` and an empty `auth` object, and uses those values

#### Scenario: Existing config file
- **WHEN** the proxy starts and `config.json` exists
- **THEN** the plugin sends backend API calls to the configured `baseUrl` and connects to Redis at the configured `redisUri`

#### Scenario: Secret from the environment
- **WHEN** `BLACKHOLE_CLIENT_SECRET` is set and `config.json` has a different `clientSecret`
- **THEN** the environment value is used

### Requirement: Player identity hashing
The proxy SHALL identify players to the backend and in Redis only by a SHA hash of their Minecraft UUID (the owner hash), never by the raw UUID, for punishment profile lookups, punishments, chat signals, session info, and Redis keys.

#### Scenario: Profile lookup uses the owner hash
- **WHEN** the proxy fetches a player's punishment profile from the backend
- **THEN** the request identifies the player by the SHA hash of their UUID

### Requirement: Staff target resolution
Commands that target a player by name SHALL resolve the name to a connected player first; when no connected player has that name, the proxy MUST resolve it through the backend player lookup endpoint so offline players can be targeted. If neither yields a player, the command MUST fail with an argument error and no punishment is applied.

#### Scenario: Online target
- **WHEN** a staff member targets a name of a player connected to the proxy
- **THEN** the proxy uses that player's UUID and current username as the target

#### Scenario: Offline target resolved by the backend
- **WHEN** a staff member targets a name that is not connected but the backend player lookup resolves it
- **THEN** the proxy uses the resolved UUID and name as the target and loads that player's punishment profile

#### Scenario: Unknown target
- **WHEN** a staff member targets a name that is neither connected nor resolvable by the backend
- **THEN** the command fails with a "player not found" argument error and nothing is punished

### Requirement: Player name tab completion
For the player argument of the ban, mute and info commands the proxy SHALL suggest the usernames of currently connected players whose name starts with the typed prefix, compared case-insensitively.

#### Scenario: Suggest connected players
- **WHEN** a staff member tab-completes the player argument with prefix `no`
- **THEN** the proxy suggests every connected player whose username starts with `no` ignoring case, and no offline players

### Requirement: Punishment template argument
The template argument SHALL be given as a template key. The proxy MUST select the template with exactly that key from the templates eligible for the command; an unknown key MUST fail the command with `punishment.error.template.not_found` and the entered key, never with an internal error.

#### Scenario: Template selected by reason
- **WHEN** a staff member enters `hacking` and a template with that key exists
- **THEN** that template is used for the punishment

#### Scenario: Server flag restricts candidates
- **WHEN** a staff member enters a key no template has
- **THEN** the command fails with `punishment.error.template.not_found` naming the key and nothing is punished

### Requirement: Template tab completion
For the template argument the proxy SHALL suggest the keys of templates eligible for the command (BAN and SERVER sections for ban, MUTE sections for mute, all for punish) that contain the typed text, compared case-insensitively. When templates cannot be loaded, the proxy MUST suggest nothing instead of failing.

#### Scenario: Suggest matching template reasons
- **WHEN** a staff member tab-completes `/mute Steve sp`
- **THEN** only keys of templates in MUTE sections containing `sp` are suggested

#### Scenario: Backend unavailable during completion
- **WHEN** templates cannot be loaded during tab completion
- **THEN** the proxy returns an empty suggestion list

### Requirement: Staff ban command
The proxy SHALL provide `/ban <user> <template>` and `/blackhole <user> ban <template>`, requiring permission `blackhole.ban` and accepting only templates of sections with enforcement BAN or SERVER. It MUST apply the template via the backend with the sender's UUID as `onBehalfOf`, disconnect a connected target (BAN) or move it off matching servers (SERVER) with the rendered punishment message, and reply with target, section, duration, escalation step and the ELO change; if the backend escalated, the reply MUST also state the permanent ban.

#### Scenario: Ban an online player
- **WHEN** a staff member with `blackhole.ban` runs `/ban Steve hacking` and Steve is connected
- **THEN** the backend records a temporary `network` ban, Steve is disconnected with the rendered message, and the sender sees the duration, the step (e.g. "2/3") and the `network` score change

#### Scenario: Ban escalates to permanent
- **WHEN** the backend reports that the ban's ELO cost triggered a permanent `network` ban
- **THEN** the sender is told the player is now permanently banned from `network` and the target is disconnected with the permanent ban message

#### Scenario: Ban an offline player
- **WHEN** a staff member with `blackhole.ban` bans a player who is not connected
- **THEN** the backend records the punishment, no disconnect is attempted, and the sender receives the ban result

#### Scenario: Server flag with a non-server template
- **WHEN** a staff member runs `/ban Steve spam` where `spam` belongs to a MUTE section (the former `--server` flag is replaced by SERVER sections)
- **THEN** nothing is applied and the sender receives `punishment.error.template.wrong_section`

#### Scenario: Backend rejects the ban
- **WHEN** the backend call to apply the ban fails
- **THEN** the sender receives `punishment.error.ban` and the target is not disconnected

#### Scenario: Missing permission
- **WHEN** a sender without `blackhole.ban` runs the ban command
- **THEN** the command is not executed

### Requirement: Staff mute command
The proxy SHALL provide `/mute <user> <template>` and `/blackhole <user> mute <template>`, requiring permission `blackhole.mute` and accepting only templates of sections with enforcement MUTE. It MUST apply the template via the backend with the sender's UUID as `onBehalfOf`, inform a connected target, and reply with section, duration, ELO change and any escalation. On backend failure the sender MUST receive `punishment.error.mute`.

#### Scenario: Mute a player
- **WHEN** a staff member with `blackhole.mute` runs `/mute Steve spam`
- **THEN** the backend records a temporary `chat` mute, Steve is told he is muted, and the sender sees duration and `chat` score change

#### Scenario: Backend rejects the mute
- **WHEN** the backend call to apply the mute fails
- **THEN** the sender receives `punishment.error.mute`

#### Scenario: Missing permission
- **WHEN** a sender without `blackhole.mute` runs the mute command
- **THEN** the command is not executed

### Requirement: Staff unban command
The proxy SHALL provide `/unban <user> [section]` and `/blackhole <user> unban [section]`, requiring `blackhole.unban`; the section defaults to `network` and must have enforcement BAN or SERVER. Targets resolve like ban targets, including offline players. Lifting a permanent punishment MUST additionally require `blackhole.pardon.permanent`. The sender receives `punishment.success.unban`, `punishment.error.unban.none_active` or `punishment.error.unban`.

#### Scenario: Revoke an active ban by UUID
- **WHEN** a staff member with `blackhole.unban` runs `/unban Steve` while Steve is offline with an active temp `network` ban
- **THEN** the backend revokes the ban and the sender receives the unban success message

#### Scenario: Permanent ban without pardon permission
- **WHEN** a staff member without `blackhole.pardon.permanent` tries to unban a player whose `network` ban is permanent
- **THEN** nothing is revoked and the sender receives `punishment.error.pardon.permanent_permission`

#### Scenario: No active ban
- **WHEN** the target has no active punishment in the section
- **THEN** nothing is revoked and the sender receives `punishment.error.unban.none_active`

#### Scenario: Offline name that is not a UUID
- **WHEN** the target argument is neither a connected player, a resolvable player name nor a UUID
- **THEN** the command fails with an argument error and nothing is revoked

#### Scenario: Backend rejects the unban
- **WHEN** the backend revoke call fails
- **THEN** the sender receives `punishment.error.unban`

### Requirement: Staff unmute command
The proxy SHALL provide `/unmute <user> [section]` and `/blackhole <user> unmute [section]`, requiring `blackhole.unmute`; the section defaults to `chat` and must have enforcement MUTE. Target rules and the permanent-pardon permission are the same as for unban. The sender receives `punishment.success.unmute`, `punishment.error.unmute.none_active` or `punishment.error.unmute`.

#### Scenario: Revoke an active mute
- **WHEN** a staff member with `blackhole.unmute` runs `/unmute Steve` while Steve is muted in `chat`
- **THEN** the backend revokes the mute and the sender receives "You have unmuted Steve successfully."

#### Scenario: No active mute
- **WHEN** the target has no active punishment in the section
- **THEN** nothing is revoked and the sender receives `punishment.error.unmute.none_active`

### Requirement: Punishment info command
The proxy SHALL provide `/blackhole <user> info`, requiring permission `blackhole.user.info`, which sends the sender a summary of the target's punishment profile labelled with the target's resolved name.

#### Scenario: Show profile summary
- **WHEN** a staff member with `blackhole.user.info` runs `/blackhole Steve info`
- **THEN** the sender receives Steve's punishment profile summary

### Requirement: Punishment history command
The proxy SHALL provide `/blackhole <user> history <sort>`, requiring permission `blackhole.ban.history`, which sends the sender the target's punishment history labelled with the target's resolved name.

#### Scenario: Show history
- **WHEN** a staff member with `blackhole.ban.history` runs `/blackhole Steve history newest`
- **THEN** the sender receives Steve's punishment history

### Requirement: Login enforcement
On every login the proxy SHALL first report an evasion sighting (owner hash and IP) to the backend, then check the player's active punishments in all sections with enforcement BAN using the Redis mirror, falling back to the backend profile when Redis is unavailable. A player with any active punishment in a BAN section MUST be disconnected with its rendered message. Allowed logins record session info.

#### Scenario: Network-banned player connects
- **WHEN** a player with an active `network` punishment logs in
- **THEN** the player is disconnected with the rendered message of that punishment

#### Scenario: Server-scoped ban does not block the proxy
- **WHEN** a player whose only active punishments are in section `chat` or in a SERVER section logs in
- **THEN** the login is allowed and session info is recorded

#### Scenario: Redis unavailable
- **WHEN** a player logs in while Redis is not connected
- **THEN** the proxy fetches the punishment profile over HTTP and applies the same decision

#### Scenario: Evasion sighting recorded for every login
- **WHEN** any player logs in, banned or not
- **THEN** the proxy submits an evasion sighting with the player's owner hash and IP address to the backend

#### Scenario: Backend unreachable on fallback
- **WHEN** Redis is unavailable and the backend profile request fails
- **THEN** the login is allowed

#### Scenario: Backend unreachable during the report
- **WHEN** the backend does not answer the session report
- **THEN** the login decision is unchanged and the report is dropped

### Requirement: Chat enforcement
On every chat message the proxy SHALL check the player's active punishments in sections with enforcement MUTE from the local mirror, or once per session from the backend profile when unknown (then cached). A muted player's message MUST be denied with `punishment.error.muted`. Other messages MUST be delivered and forwarded with the owner hash for toxicity scoring; scoring failures MUST NOT affect delivery.

#### Scenario: Muted player chats
- **WHEN** a player with an active `chat` punishment sends a chat message
- **THEN** the message is not delivered and the player receives "You are currently muted and cannot send chat messages."

#### Scenario: Non-muted player chats
- **WHEN** a player without an active MUTE-section punishment sends a chat message
- **THEN** the message is delivered and submitted to the backend as a chat signal for ELO scoring

#### Scenario: Mute state unknown this session
- **WHEN** a player chats and their mute state was not loaded at login
- **THEN** the proxy fetches the profile from the backend once and caches the result for later messages

#### Scenario: Backend unreachable for unknown mute state
- **WHEN** the mute state is unknown and the backend profile request fails
- **THEN** the message is delivered without being scored

#### Scenario: Muted player with a signed message and no SignedVelocity
- **WHEN** a muted player on a 1.19.1 or newer client sends a chat message and SignedVelocity is not loaded on the proxy
- **THEN** the message is not delivered, the player is disconnected with the mute screen as the reason, and the disconnect is logged once per player without the message text

#### Scenario: Muted player with an unsigned message and no SignedVelocity
- **WHEN** a muted player on a client older than 1.19.1 sends a chat message and SignedVelocity is not loaded on the proxy
- **THEN** the message is not delivered and the player receives the mute notice, without a disconnect

### Requirement: Client brand reporting
When a connected player's client brand becomes known, the proxy SHALL send it to the backend as session info for that player's owner hash and as an update of that player's session record, including the brand version when the client provides it; failures MUST be ignored.

#### Scenario: Brand reported
- **WHEN** a player's client reports the brand `vanilla`
- **THEN** the proxy updates that player's session info in the backend with client brand `vanilla`
- **AND** the proxy updates the player's current session record with the same brand

### Requirement: Redis punishment mirror
The backend SHALL be the sole writer of active-punishment state to Redis keys `blackhole:punish:ban:<ownerHash>` and `blackhole:punish:chatban:<ownerHash>`, holding a JSON message (owner, slot BAN/CHAT_BAN, state SET/CLEARED, type, punishmentIdentifier, templateIdentifier, expiresAt), and SHALL publish each change on channel `blackhole.punishment.sync`. Proxies MUST only read.

#### Scenario: Punishment created
- **WHEN** the backend processes a `punishment.created` event of type CHAT
- **THEN** it writes the chat-ban key for the owner with state SET and publishes the same JSON on `blackhole.punishment.sync`

#### Scenario: Non-chat punishment created
- **WHEN** the backend processes a `punishment.created` event of type NETWORK or SERVER
- **THEN** it writes the ban key for the owner with state SET and that type, and publishes it

#### Scenario: Temporary punishment
- **WHEN** a created punishment has an expiry in the future
- **THEN** the Redis key is written with a TTL ending at that expiry, and a punishment already expired at processing time deletes the key instead

#### Scenario: Punishment lifted
- **WHEN** the backend processes `punishment.expired`, `punishment.revoked`, or `appeal.resolved` with decision `GRANTED_FULL_LIFT`
- **THEN** it deletes the matching key and publishes a CLEARED message on `blackhole.punishment.sync`

#### Scenario: Redis write failure
- **WHEN** a Redis write fails in the backend
- **THEN** the failure is logged, the event is acknowledged without retry, and the originating request is unaffected

### Requirement: Proxy-side sync cache
The proxy SHALL subscribe to `blackhole.punishment.sync` and keep a per-player local cache of active punishments per section, seeded at login by reading the key of every known section and updated from received messages; entries MUST be removed on disconnect. The proxy MUST reload the section list when sections change. Without Redis at startup it MUST keep working via HTTP checks only.

#### Scenario: Login seeds both slots
- **WHEN** a player logs in while Redis is connected
- **THEN** the keys of all known sections are read and cached so the following chat check needs no network call

#### Scenario: Mute applied elsewhere
- **WHEN** a SET message for a MUTE section arrives for a cached player
- **THEN** that player's next chat message is denied without contacting the backend

#### Scenario: Redis down at startup
- **WHEN** the proxy cannot connect to Redis on startup
- **THEN** it logs the error and enforcement continues via backend HTTP calls

### Requirement: Cross-proxy ban kick
When a SET message for a section with enforcement BAN is received and the owner hash matches a player connected to this proxy, the proxy SHALL disconnect that player with the rendered punishment message, regardless of which proxy issued the ban.

#### Scenario: Ban issued on another proxy
- **WHEN** a `network` ban is applied for a player connected to a different proxy than the one where staff issued it
- **THEN** the proxy hosting the player disconnects them immediately

### Requirement: Localized messages
The proxy SHALL render player- and staff-facing messages from translation keys with English as the default locale and German available, including `punishment.error.muted`, `punishment.success.ban`, `punishment.success.unban`, `punishment.success.unmute` and the related error keys.

#### Scenario: German client
- **WHEN** a muted player whose client locale is German sends a chat message
- **THEN** the denial message is shown in German

### Requirement: Machine authentication to the backend
The proxy plugin SHALL obtain an access token with the OAuth2 client credentials grant and send it as a bearer token on every backend call. It MUST NOT log the secret or the token, and MUST send the executing staff member's UUID as `onBehalfOf` on punishment, revocation and evidence calls.

#### Scenario: Staff ban in game
- **WHEN** a staff member runs `/ban`
- **THEN** the backend call carries a bearer token and their UUID as `onBehalfOf`

### Requirement: Token caching and refresh
The plugin MUST cache the token until 60 seconds before expiry, refresh it without concurrent duplicate token requests, and on HTTP 401 refresh once and retry the call once.

#### Scenario: Token reuse
- **WHEN** two backend calls happen within the token's lifetime
- **THEN** only one token request is made

#### Scenario: Token near expiry
- **WHEN** a call happens within 60 seconds of expiry
- **THEN** a new token is requested first

#### Scenario: Rejected token
- **WHEN** the backend answers 401
- **THEN** the plugin fetches a fresh token and repeats the call once

### Requirement: Incomplete credentials fail safe
When the credentials are incomplete the plugin MUST log an error at startup, backend-bound commands MUST fail with a localized message, and Redis-based login and chat enforcement SHALL continue.

#### Scenario: Missing credentials
- **WHEN** `clientSecret` is empty and no environment override is set
- **THEN** an error is logged, `/ban` answers with a localized configuration error, and Redis-based enforcement still runs

### Requirement: Staff warn command

The proxy SHALL provide `/warn <player> <template>` for players with `blackhole.warn`, with player and template tab completion. It SHALL send the request through the backend's template apply route, so the player may be on any proxy, and the escalation step of the template decides what is recorded.

#### Scenario: Warn a player on another proxy

- **WHEN** a staff member with `blackhole.warn` runs `/warn Alex spam` and Alex is on a different proxy
- **THEN** the backend records the warning or the escalated step, that proxy shows the message, and the command reports the step applied

#### Scenario: Missing permission

- **WHEN** a player without `blackhole.warn` runs `/warn Alex spam`
- **THEN** the command is refused and nothing is sent to the backend

### Requirement: Warning shown and acknowledged online

The proxy SHALL subscribe, subscribe-only and without a JetStream consumer, to `blackhole.events.punishment.warned`. For a connected owner it SHALL read the warning text with `GET /warn/{id}` and show it in chat with a clickable acknowledge line.

#### Scenario: Warning shown online

- **WHEN** a `punishment.warned` event arrives for an owner connected to this proxy
- **THEN** the proxy shows the warning once with the acknowledge line

#### Scenario: Warning does not touch the cache

- **WHEN** a `punishment.warned` event arrives
- **THEN** the proxy's punishment cache for that player is unchanged

### Requirement: Acknowledgement is posted only for the owner

The acknowledge command `/blackhole warning ack <id>` SHALL act only for the owner of the warning, and SHALL post `POST /warn/{id}/acknowledge` with the owner hash. A command from any other player SHALL post nothing to the backend.

#### Scenario: Acknowledge by the owner

- **WHEN** the owner of a pending warning runs the acknowledge command
- **THEN** the proxy posts the acknowledgement with the owner hash

#### Scenario: Acknowledge by another player

- **WHEN** a player other than the owner runs the acknowledge command for a warning
- **THEN** nothing is posted to the backend and the player sees a refusal

### Requirement: Pending warnings shown on login

On login the proxy SHALL read the owner's pending warnings with `GET /warn/pending` and show each once for that login. A failed read SHALL be logged without player names and SHALL NOT refuse the login.

#### Scenario: Pending warning on login

- **WHEN** a player with one pending warning logs in
- **THEN** the proxy shows the warning once and the login proceeds

#### Scenario: Read fails on login

- **WHEN** the pending read fails
- **THEN** the login proceeds and the failure is logged once

### Requirement: Warnings stay out of the mirror

Warnings SHALL NOT be written to the proxy-facing Redis mirror and SHALL NOT be enforced by the proxy. The mirror keeps its existing rules for kind `PUNISHMENT`.

#### Scenario: Warning does not reach the mirror

- **WHEN** a warning is applied to a player
- **THEN** the mirror entry for that player and section is unchanged

### Requirement: Warning screens are English only

Warning messages SHALL be English for every client locale, as kick and ban messages are.

#### Scenario: Warning for a German client

- **WHEN** a German client receives a warning
- **THEN** the text is English

### Requirement: Muted command enforcement
The proxy SHALL deny the commands listed in its `mute.commands` setting when the sender has an active mute. A denied command MUST NOT be run or forwarded, and the player receives `punishment.error.muted`. A command with signed arguments MUST follow the signed-chat rule of the chat enforcement requirement.

#### Scenario: Muted player sends a private message
- **WHEN** a muted player runs `/msg Alex hello` and SignedVelocity is loaded
- **THEN** the command is not run, Alex receives nothing, and the player receives the mute notice

#### Scenario: Muted player with an unsigned command and no SignedVelocity
- **WHEN** a muted player runs `/me waves` from a client that sends it unsigned, and SignedVelocity is not loaded
- **THEN** the command is denied and the player receives the mute notice without a disconnect

#### Scenario: Muted player with a signed command and no SignedVelocity
- **WHEN** a muted player runs `/msg Alex hello` from a 1.19.1 or newer client and SignedVelocity is not loaded
- **THEN** the command is not run and the player is disconnected with the mute screen as the reason

#### Scenario: Namespaced command
- **WHEN** a muted player runs `/minecraft:msg Alex hello` and SignedVelocity is loaded
- **THEN** the command is denied, because `namespace:label` is matched as `label` as well

#### Scenario: Command not in the list
- **WHEN** a muted player runs `/spawn`
- **THEN** the command is run as usual, because only the listed commands are denied for mutes

#### Scenario: Setting empty
- **WHEN** `mute.commands` is set to an empty list
- **THEN** no command is denied for mutes and chat enforcement is unchanged

### Requirement: SignedVelocity relay state
The proxy SHALL check at startup whether SignedVelocity is loaded and log an error line, not only a warning, when it is missing. The proxy SHALL report its relay state (present or absent, and the SignedVelocity version when known) to the backend under its machine identity, and the backend MUST show a banner on the admin panel and set a metric while any proxy reports the relay as absent. A proxy that has not reported is shown as unknown, not as present.

#### Scenario: Proxy starts without SignedVelocity
- **WHEN** the proxy starts and SignedVelocity is not loaded
- **THEN** the proxy logs an error that names the consequence for mutes and reports `signedVelocity: absent`

#### Scenario: Admin sees the banner
- **WHEN** a staff member with the ADMIN or MODERATOR role opens the admin panel while a proxy reports the relay as absent
- **THEN** the panel shows a banner naming the proxy and that signed mutes are blocked by disconnect

#### Scenario: Proxy has not reported
- **WHEN** no proxy has reported its relay state within the configured window
- **THEN** the panel shows the relay state as unknown and the metric is not set to present

### Requirement: Backend server coverage for SignedVelocity
The operator runbook SHALL list every backend server that players can reach through the proxy and state that each one needs the matching SignedVelocity backend plugin. The proxy plugin SHALL NOT be deployed without the backend plugin on every server it can forward a player to.

#### Scenario: New backend server
- **WHEN** an operator adds a backend server to the network
- **THEN** the runbook checklist requires the SignedVelocity backend plugin on it before players are sent there

### Requirement: Ban screen shows the Ban ID
The proxy SHALL show the Ban ID of the active punishment on the ban screen and chat-ban message, fetched from the backend when the screen is rendered and kept only in plugin memory. When the backend cannot be reached it MUST show the screen without a Ban ID and MUST NOT show a legacy hex short id in its place; enforcement MUST NOT depend on this call.

#### Scenario: Banned player joins
- **WHEN** a banned player joins and the backend answers
- **THEN** the screen shows the reason, the duration and the Ban ID

#### Scenario: Backend down
- **WHEN** the backend call fails
- **THEN** the player is still denied and the screen has no Ban ID

#### Scenario: Not persisted
- **WHEN** the plugin restarts
- **THEN** no Ban ID is read from disk or the shared cache

### Requirement: Client trait collection
The proxy SHALL collect, per connected player and in memory only, the protocol version, the client brand, the registered plugin channels and the legacy mod list, from the corresponding Velocity events and values, and SHALL drop them when the player disconnects. The existing client brand reporting to the backend SHALL stay unchanged. Collection SHALL be switchable with `clientRules.enabled` (default on).

#### Scenario: Channels registered mid-session
- **WHEN** a client registers a channel after joining a server
- **THEN** the trait set is updated and the rules are checked again

#### Scenario: Disconnect
- **WHEN** a player disconnects
- **THEN** the proxy keeps none of that player's traits

#### Scenario: Switched off
- **WHEN** `clientRules.enabled` is false
- **THEN** no rule is evaluated and nothing is sent to the backend

### Requirement: Rule enforcement on the proxy
The proxy SHALL enforce enabled client rules at login, on server connect, when traits arrive and when commands are executed as described by the client-rules capability, SHALL report each hit to the backend asynchronously and MUST NOT delay a connection on the backend's answer except to learn the result of a `TEMPLATE` hit. Exempt players are those holding `blackhole.clientrules.bypass`.

#### Scenario: Denied connect keeps the player where they are
- **WHEN** a scoped `DENY` rule hits a player who is already on another server
- **THEN** the connect is refused, the player stays and sees the rule's message

#### Scenario: Template hit
- **WHEN** a `TEMPLATE` rule hits and the backend applies a ban
- **THEN** the player is shown the normal punishment screen

### Requirement: Fail-open client rules
When the rules cannot be loaded, the backend cannot be reached or the server is unknown to CloudNet, the proxy SHALL allow the connection or command and SHALL log one warning per cause.

#### Scenario: Rules never loaded
- **WHEN** the plugin starts while the backend is down
- **THEN** no rule is enforced until the rules load

### Requirement: VPN policy on login
After the existing ban checks, the proxy SHALL call `POST /intel/login-check` with the player's owner hash and address. A verdict of `DENY` MUST refuse the login with the `VPN_DENY` screen. A verdict of `ALLOW` or `FLAG` MUST let the login proceed without any visible change for the player.

#### Scenario: Denied VPN login
- **WHEN** a player logs in from a VPN address and the VPN policy is `DENY`
- **THEN** the player is refused with the VPN screen

#### Scenario: Flagged login
- **WHEN** a player logs in from a hosting address and the hosting policy is `FLAG`
- **THEN** the player joins normally and nothing is shown to the player

### Requirement: VPN denial screen
The `VPN_DENY` screen SHALL say that VPN and hosting connections are not allowed on this network. It MUST NOT show the player's address, the classification source or any account detail, and MUST be localized with the English text as fallback, like the other screens.

#### Scenario: German client
- **WHEN** a player with a German client language is denied
- **THEN** the screen is shown in German if the message exists, otherwise in English

#### Scenario: No address on screen
- **WHEN** the screen is rendered for any denial
- **THEN** it contains no IP address

### Requirement: Login check timeout
The login check SHALL use the timeout `blackhole.intel.login-check.timeout` (default `PT1S`) and MUST NOT block the login beyond it. A timeout, error or unknown verdict SHALL allow the login and count a fail-open event.

#### Scenario: Slow backend
- **WHEN** the backend does not answer within the timeout
- **THEN** the login is allowed and the fail-open counter increases

### Requirement: Session end reporting
When a connected player disconnects, the proxy SHALL report the end of that player's session to the backend, once, with the time of the disconnect. Failures MUST be ignored.

#### Scenario: Disconnect after an allowed login
- **WHEN** an allowed player disconnects
- **THEN** the proxy reports the session end once

#### Scenario: Denied login has no open session
- **WHEN** a player was denied at login and the connection then closes
- **THEN** the proxy does not report a second end for that session

### Requirement: Session reporting does not block
The proxy SHALL run session reports on a bounded background executor with a configurable timeout and SHALL drop a report when the executor's queue is full, without blocking the login or the disconnect.

#### Scenario: Queue is full
- **WHEN** the report queue is full
- **THEN** the report is dropped, the login proceeds, and the drop is logged at debug level

### Requirement: Server connect enforcement
When a player connects to a backend server, the proxy SHALL deny the connection if the player has an active punishment in a SERVER section with a pattern matching that server's name, show the rendered punishment message, and keep the player on their current server. When a SERVER punishment becomes active while the player is on a matching server, the proxy MUST move them to the configured fallback server, or disconnect them if none is available.

#### Scenario: Banned from bedwars
- **WHEN** a player with an active `bedwars` punishment (pattern `bedwars-*`) tries to connect to `bedwars-3`
- **THEN** the connection is denied with the punishment message and the player stays on their current server

#### Scenario: Other servers stay reachable
- **WHEN** the same player connects to `skywars-1`
- **THEN** the connection is allowed

#### Scenario: Banned while playing
- **WHEN** a `bedwars` ban is applied while the player is on `bedwars-1`
- **THEN** the player is moved to the fallback server and shown the punishment message

### Requirement: Generic punish command
The proxy SHALL provide `/punish <user> <template>` requiring `blackhole.punish`, accepting a template of any section and behaving like the ban or mute command matching that section's enforcement kind.

#### Scenario: Punish with a chat template
- **WHEN** a staff member with `blackhole.punish` runs `/punish Steve spam`
- **THEN** the result is the same as `/mute Steve spam`

### Requirement: ELO info command
The proxy SHALL provide `/elo <user>` requiring `blackhole.elo.view`, showing the target's score in every section together with the section's soft and permanent thresholds and whether a permanent punishment is active.

#### Scenario: Show scores
- **WHEN** a staff member runs `/elo Steve`
- **THEN** the sender sees Steve's `chat` and `network` scores with their thresholds

### Requirement: Staff cannot issue permanent punishments
The proxy SHALL offer no command or argument that creates a permanent punishment; permanent punishments MUST only result from the backend's section escalation.

#### Scenario: No permanent option
- **WHEN** a staff member lists the ban, mute and punish command syntax
- **THEN** none accepts a duration or permanent flag, and every selectable template is temporary

### Requirement: CloudNet server connect enforcement
When a player connects to a backend server, the proxy SHALL deny the connection if the player has an active punishment in a SERVER section whose target kind is `CLOUDNET_TASK`, `CLOUDNET_GROUP` or `CLOUDNET_SERVICE` and the section covers that server according to the `cloudnet-integration` resolution rules. The denial, the player staying on the current server (or being disconnected when they have none) and the rendered punishment message SHALL be the same as for `PATTERN` sections.

#### Scenario: Banned from a task
- **WHEN** a player with an active ban in a section targeting task `BedWars` connects to `BedWars-3` from the lobby
- **THEN** the connect is denied, the player stays in the lobby and sees the punishment message

#### Scenario: Other task is open
- **WHEN** the same player connects to `SkyWars-1`
- **THEN** the connect is allowed

#### Scenario: Banned from a group
- **WHEN** a player with an active ban in a section targeting group `Minigames` connects to any service in that group
- **THEN** the connect is denied

#### Scenario: Banned from one service
- **WHEN** a player with an active ban in a section targeting service `BedWars-3` connects to `BedWars-4`
- **THEN** the connect is allowed

#### Scenario: First connect after login
- **WHEN** the player has no current server and the target is covered
- **THEN** the player is disconnected with the punishment message

### Requirement: Move off a newly covered CloudNet server
When a SERVER punishment of a CloudNet section becomes active while the player is on a covered server, the proxy SHALL move them to the configured fallback server, or disconnect them if none is available or if the fallback server is covered by the same punishment. A player whose current server cannot be resolved MUST be left in place.

#### Scenario: Ban arrives while on the task
- **WHEN** a task ban for `BedWars` is applied to a player on `BedWars-3`
- **THEN** the player is moved to the fallback server and shown the punishment message

#### Scenario: Fallback is covered too
- **WHEN** a group ban covers both the player's server and the fallback server
- **THEN** the player is disconnected with the punishment message

#### Scenario: Current server unknown to CloudNet
- **WHEN** the player is on a server CloudNet does not know
- **THEN** the player stays and a warning is logged once for that server

### Requirement: CloudNet deny screen text
The punishment screen of a CloudNet SERVER section SHALL name the targets: `punishment.screen.target.task`, `punishment.screen.target.group` or `punishment.screen.target.service`, with the target names joined by `, `, in English and German, in the existing screen style and followed by the moved-to-fallback line when applicable.

#### Scenario: German task screen
- **WHEN** a German-speaking player is denied by a section targeting task `BedWars`
- **THEN** the screen contains "Du bist auf BedWars gesperrt"

#### Scenario: English group screen
- **WHEN** an English-speaking player is denied by a section targeting group `Minigames`
- **THEN** the screen states that the player is banned from the group `Minigames`

#### Scenario: Both locales define the keys
- **WHEN** the i18n bundle test runs
- **THEN** every `punishment.screen.target.*` key exists in `blackhole_en.properties` and `blackhole_de.properties`

### Requirement: Section target kind on the proxy
The proxy SHALL read `targetKind` from the section list (shared cache or API) and MUST treat a missing value as `PATTERN`.

#### Scenario: Older section list
- **WHEN** the section list has no `targetKind`
- **THEN** every SERVER section is matched as glob patterns
