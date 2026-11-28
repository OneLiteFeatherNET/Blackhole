# admin-web-ui Specification

## Purpose
Provides a browser-based management interface for admins and staff to configure sections and templates and to review players, reports and appeals without calling the API by hand.

## Requirements

### Requirement: Material Design 3 appearance
The UI SHALL use Material Design 3 color roles, type scale, shapes and elevation derived from a single seed color, and SHALL support light and dark schemes following the operating system preference with a manual override that is remembered.

#### Scenario: Dark mode
- **WHEN** the operating system prefers dark mode and no override is set
- **THEN** the UI renders with the dark MD3 scheme

#### Scenario: Manual override persists
- **WHEN** a user switches to light mode and reloads the page
- **THEN** the light scheme is still applied

### Requirement: Localised interface
The UI SHALL provide all texts in German and English, defaulting to German, with a language switch that is remembered.

#### Scenario: Switch to English
- **WHEN** a user selects English
- **THEN** all navigation, labels and messages are shown in English

### Requirement: Dashboard
The UI SHALL show a dashboard with active punishments per section, open reports, pending appeals and the most recent automatic permanent escalations.

#### Scenario: Open dashboard
- **WHEN** a user opens the UI start page
- **THEN** the counts and the latest escalations are displayed

### Requirement: Player lookup and detail
The UI SHALL let users look up a player by name and show the player's score per section against its soft and permanent thresholds, active punishments per section, punishment history and ELO history.

#### Scenario: Look up a player
- **WHEN** a user searches for `Steve`
- **THEN** the player detail shows Steve's section scores, active punishments and history

#### Scenario: Unknown player
- **WHEN** the name cannot be resolved
- **THEN** the UI shows a not-found message and no detail page

### Requirement: Staff actions from the player detail
The player detail SHALL allow applying a template, revoking an active punishment per section and adjusting a section score with a mandatory note, each after a confirmation that previews the resulting score and whether it will cause a permanent escalation.

#### Scenario: Apply template with escalation preview
- **WHEN** a user selects a template whose ELO cost would drop the score below the permanent threshold
- **THEN** the confirmation shows the escalation step that will be used and warns that the player will be permanently punished in that section before anything is applied

#### Scenario: Revoke permanent ban
- **WHEN** a user confirms revoking a permanent punishment
- **THEN** the punishment is lifted and the detail shows the score reset to the section's pardon score

### Requirement: Template management
The UI SHALL list, create, edit and delete templates with key, reason, section, escalation group, escalation window and an ordered list of steps (duration and ELO cost each, add/remove/reorder), showing validation errors returned by the API next to the affected field. Deleting a template still referenced MUST show the conflict instead of failing silently.

#### Scenario: Create template
- **WHEN** a user submits a valid template form
- **THEN** the template appears in the list

#### Scenario: Invalid duration
- **WHEN** a user submits a template with a step that has no positive duration
- **THEN** that step's duration field shows the validation error and nothing is saved

#### Scenario: Edit escalation steps
- **WHEN** a user adds a third step P30D/250 to template `hacking` and saves
- **THEN** the template list shows three steps for `hacking`

### Requirement: Section configuration
The UI SHALL list sections and let users create, edit and disable them, editing enforcement kind, server patterns (only for SERVER sections), base score, soft threshold and duration, permanent threshold, pardon score and permanent reason.

#### Scenario: Change permanent threshold
- **WHEN** a user changes the `network` permanent threshold to 250 and saves
- **THEN** the section list shows the new threshold

#### Scenario: Create a server section
- **WHEN** a user creates section `bedwars` with enforcement SERVER and pattern `bedwars-*`
- **THEN** the section list shows `bedwars` with its pattern

### Requirement: Report and appeal queues
The UI SHALL list open reports and pending appeals and let users resolve reports and decide appeals with the decisions the API supports.

#### Scenario: Grant an appeal
- **WHEN** a user grants a full lift on a pending appeal
- **THEN** the appeal leaves the pending queue and the punishment is lifted

### Requirement: Single-origin deployment
The UI SHALL be served by a Nitro server that also forwards requests under `/api/` to the backend at `BLACKHOLE_BACKEND_URL` (read from the environment at container start, default `http://backend:8080`) with the `/api` prefix removed, so the browser talks to one origin and the backend requires no cross-origin configuration.

#### Scenario: API call from the browser
- **WHEN** the UI requests `/api/player/resolve/Steve`
- **THEN** the request goes to the UI's own origin and the server forwards it to `<backend>/player/resolve/Steve` with its method, query and body, and answers with `Cache-Control: no-store`

#### Scenario: Backend URL comes from the runtime environment
- **WHEN** the container is started with `BLACKHOLE_BACKEND_URL=http://other:9000` without rebuilding the image
- **THEN** `/api/x` is forwarded to `http://other:9000/x`

#### Scenario: Path cannot change the target
- **WHEN** a request path contains `..`, an encoded slash, a backslash or a `//host` authority after `/api/`
- **THEN** the server answers 400 and sends no request to any host

#### Scenario: Backend unreachable
- **WHEN** the backend refuses the connection or does not answer within the timeout
- **THEN** the server answers 502 or 504 and keeps running

#### Scenario: Evidence upload
- **WHEN** the UI uploads a video of 100 MiB to `/api/evidence/file`
- **THEN** the body is streamed to the backend (the UI server caps request bodies at 128 MiB on this route, 413 above, and 1 MiB on other API routes) with a 120 second timeout

### Requirement: No personal data retained by the UI
The UI MUST NOT persist player names, UUIDs, owner hashes or IP addresses in browser storage; only theme, language and the optional acting-as label MAY be stored.

#### Scenario: Reload after lookup
- **WHEN** a user looks up a player and reloads the browser
- **THEN** no player identifier or IP address is restored from browser storage

### Requirement: Static files and single-page fallback
The server SHALL serve the built UI files, answer any other `GET` path that is not an asset, `/api/` or an operational route with `index.html` and status 200, and cache content-hashed files under `/assets/` for one year as immutable while `index.html` is revalidated.

#### Scenario: Deep link
- **WHEN** a browser requests `/players/abc123`
- **THEN** `index.html` is returned with status 200 and `Cache-Control: no-cache`

#### Scenario: Hashed asset
- **WHEN** a browser requests an existing file under `/assets/`
- **THEN** it is returned with `Cache-Control: public, max-age=31536000, immutable`

#### Scenario: Missing asset
- **WHEN** a browser requests a file under `/assets/` that does not exist
- **THEN** the server answers 404 and not `index.html`

### Requirement: Runtime configuration with fail-fast validation
The server SHALL read its `BLACKHOLE_UI_*` settings and `BLACKHOLE_BACKEND_URL` from the environment once at startup, validate them with strict patterns, and serve the result as `GET /config.json` with `Cache-Control: no-store`. When a value is missing or malformed the process MUST exit non-zero before accepting connections and name every offending variable.

#### Scenario: Valid configuration
- **WHEN** the container starts with a UUID in `BLACKHOLE_UI_SOURCE`
- **THEN** `GET /config.json` returns `source` and `reviewer` (defaulting to the source) as JSON

#### Scenario: Missing required variable
- **WHEN** the container starts without `BLACKHOLE_UI_SOURCE`
- **THEN** it exits non-zero with a message naming `BLACKHOLE_UI_SOURCE` and never starts listening

#### Scenario: Injection attempt
- **WHEN** `BLACKHOLE_UI_SOURCE` contains `"` or other characters outside the UUID pattern
- **THEN** startup fails and no config is served

#### Scenario: Evidence limits
- **WHEN** `BLACKHOLE_UI_EVIDENCE_MAX_IMAGE_BYTES=2048` and `BLACKHOLE_UI_EVIDENCE_ALLOWED_TYPES=image/png,video/mp4` are set
- **THEN** `/config.json` contains `evidence.maxImageBytes` 2048 and `evidence.allowedTypes` `["image/png","video/mp4"]`

#### Scenario: Malformed backend URL
- **WHEN** `BLACKHOLE_BACKEND_URL` is not an `http` or `https` URL
- **THEN** startup fails with a message naming `BLACKHOLE_BACKEND_URL`

### Requirement: Security headers
Every response of the server, including static files, the single-page fallback, API proxy responses and errors, SHALL carry `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` and a `Content-Security-Policy` of `default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'`, and MUST NOT disclose the server software in `Server` or `X-Powered-By`.

#### Scenario: Headers on the start page
- **WHEN** a browser requests `/`
- **THEN** the response carries the four headers

#### Scenario: Headers on a proxied response
- **WHEN** `/api/x` is forwarded
- **THEN** the response carries the four headers as well

#### Scenario: No software disclosure
- **WHEN** any response is inspected
- **THEN** it has neither `Server` nor `X-Powered-By`

### Requirement: Health endpoint and container runtime
The server SHALL answer `GET /healthz` with status 200 and body `ok`, and the container image SHALL run the server as a non-root user on port 8080 with a healthcheck against `/healthz`.

#### Scenario: Health check
- **WHEN** `GET /healthz` is requested
- **THEN** the answer is 200 with body `ok`

#### Scenario: Non-root
- **WHEN** the container is running
- **THEN** the server process runs with a uid other than 0

#### Scenario: Read-only root filesystem
- **WHEN** the container runs with a read-only root filesystem
- **THEN** it starts and serves requests, because it writes no files

### Requirement: Evasion hints on the player page
The player page SHALL show a "Possible alt accounts" panel, for every role that may open the page, built from `GET /evasion/{owner}/sightings`. Each linked account SHALL link to its player page and show the reason, the number of shared addresses and the first and last sighting. The panel MUST NOT show an IP, a token or a full owner hash as text, SHALL say when detection is switched off instead of claiming there are no alts, and SHALL announce its state in a polite live region.

#### Scenario: Linked account
- **WHEN** the backend lists one linked owner
- **THEN** the panel shows a link to that player with the reason in words

#### Scenario: Nothing linked
- **WHEN** the backend lists no linked owners and detection is enabled
- **THEN** the panel says no other account shared an address in the detection window

### Requirement: Import panel requires a template
The vanilla import panel on the admin page SHALL require a template before it offers the preview or the import, offering only templates whose section is not a mute section. It SHALL let the admin map an original reason of the file to another template, send only complete mappings, show the template each reason gets (as a table with the preview and after the import) and name the template in the confirmation. Texts MUST be available in German and English.

#### Scenario: No template chosen
- **WHEN** a list is pasted but no template is chosen
- **THEN** the preview and import buttons are disabled

#### Scenario: Mute templates are not offered
- **WHEN** the template picker is opened
- **THEN** the templates of mute sections are not among the options

#### Scenario: Preview shows the template of each reason
- **WHEN** the preview finishes
- **THEN** a table lists each original reason with its template and count

### Requirement: Imported punishments section
The admin page SHALL have an "Importierte Strafen" (Imported punishments) section listing the imported punishments that have no template, grouped by original reason, with a template picker per group (mute templates not offered) and a link action that is disabled until a template is picked. The section SHALL say so when every imported punishment has a template.

#### Scenario: Nothing to link
- **WHEN** no imported punishment is without a template
- **THEN** the section says every imported punishment is linked

### Requirement: Linking a group asks for confirmation
Applying a template to a group SHALL ask for confirmation naming the count, the reason and the template, send nothing before it is given, show the backend message in the dialog when refused and otherwise reload the list.

#### Scenario: Link a group
- **WHEN** an admin picks a template for the group `Hacking` and confirms
- **THEN** the reason and template are sent once and the list is reloaded

### Requirement: Report detail page
The UI SHALL provide a page `/reports/:id`, linked from every row of the reports list and reachable through the global search with `report:` and the report id. It SHALL show the reported player (linked, by hash or known name), the reporter by hash only and marked as pseudonymous, the category, the text, the time and, once resolved, the resolution note. A raw player UUID MUST NOT be shown.

#### Scenario: Open from the list
- **WHEN** a user follows "Details" in the reports list
- **THEN** the page of that report opens

#### Scenario: Open from the search
- **WHEN** a user enters `report:` and a report id in the global search
- **THEN** the page of that report opens without a backend call

### Requirement: Context of a report
The page SHALL show the evidence the report references with the existing evidence components, so the chat excerpt can be expanded, the other reports against the same player as links to their pages, and the reported player's active punishments with their evidence and case links. A section that cannot be loaded SHALL say so without hiding the report, and evidence that no longer exists SHALL be counted in a message.

#### Scenario: Chat excerpt
- **WHEN** a report references a `CHAT_LOG` item
- **THEN** the page lists it and expanding it shows the redacted lines

#### Scenario: A section fails
- **WHEN** the player's profile cannot be loaded
- **THEN** the report is still shown and the punishments section says it could not be loaded

### Requirement: Resolving from the report page
For an open report, a `MODERATOR` or `ADMIN` SHALL see "Apply template" and "Dismiss"; other roles and resolved reports MUST NOT. "Dismiss" SHALL require a note and resolve the report as `DISMISSED` through the resolve route. An error of the backend SHALL be shown in the dialog.

#### Scenario: Dismiss needs a note
- **WHEN** a moderator opens "Dismiss" without a note
- **THEN** the confirm button is disabled

#### Scenario: Viewer
- **WHEN** a viewer opens an open report
- **THEN** no action buttons are shown

### Requirement: Apply a template to a report
"Apply template" SHALL use the apply dialog and offer first the templates whose section kind fits the category (mute sections for chat abuse, ban and server sections for cheating and griefing, all for other), with a switch to show all. It SHALL preview the step and resolve the report as `ACTIONED` with the template through the resolve route in one call; it MUST NOT apply the template separately.

#### Scenario: Apply template
- **WHEN** a moderator picks a template and confirms
- **THEN** one resolve call with status `ACTIONED` and the template is made and no separate apply call

### Requirement: Staff rollback page

The UI SHALL offer a staff rollback page under the team administration (the staff accounts tab), visible only to users with the `ADMIN` role. The page SHALL take the staff actor or the unlinked in-game account and a time window, show the preview counts per kind and per section, and then ask for the justification before it starts the job. It SHALL show the job's progress until the job is completed or cancelled. All texts MUST exist in German and English.

#### Scenario: Preview before confirm

- **WHEN** an admin chooses a staff actor and a window
- **THEN** the page shows the preview counts and does not start anything until the admin confirms with a justification

#### Scenario: Moderator does not see the page

- **WHEN** a moderator opens the team administration
- **THEN** the rollback page is not offered in the navigation

#### Scenario: Progress

- **WHEN** a job is running
- **THEN** the page shows how many items are revoked, skipped and pending, and stops polling when the job ends

### Requirement: Warn action on the player and case pages

The panel SHALL offer "Warn" from the player row menu, the player page header and the case page actions. The dialog SHALL ask for a template (required) and show the step the server applied, as a chip: `Warning`, `Kick`, or the ban or mute label. It SHALL call the template apply route; there is no separate warn route in the panel.

#### Scenario: Warn with a warning step

- **WHEN** a moderator warns a player with a template whose current step is `WARN`
- **THEN** the dialog shows the chip `Warning` and the history gains a warning row

#### Scenario: Template required

- **WHEN** no template is selected
- **THEN** submit is disabled

### Requirement: Warning rows in history

The player history SHALL show warning rows with a "Warning" badge and the acknowledged time when acknowledged, or "Pending" when not. Warning rows MUST NOT be counted in "active" counters.

#### Scenario: Pending warning

- **WHEN** a player has one unacknowledged warning and no active punishment
- **THEN** the history shows the warning as "Pending" and the active counter shows zero

### Requirement: Join guard settings section
The join guard page SHALL show a settings section with the unattended level, the absence threshold, the night window (enabled flag, start and end) and the time zone. Only an admin SHALL be able to edit and save the section. Viewers and moderators SHALL see the same values read-only, and SHALL NOT see any input control for them.

#### Scenario: An admin edits the settings
- **WHEN** an admin opens the join guard page
- **THEN** the settings section shows editable controls for the five settings, and a save action

#### Scenario: A moderator sees the settings read-only
- **WHEN** a moderator opens the join guard page
- **THEN** the settings section shows the values and no input control for them

#### Scenario: A viewer sees the settings read-only
- **WHEN** a viewer opens the join guard page
- **THEN** the settings section shows the values and no input control for them

### Requirement: Next night window in the viewer's time zone
The join guard page SHALL show the next night window as a start and an end time in the viewer's own time zone, and SHALL name the configured time zone next to it. When the window is disabled, the page SHALL say so and SHALL show no times.

#### Scenario: A viewer in another zone
- **WHEN** the configured zone is `Europe/Berlin`, the window is 01:00-07:00, and the viewer's browser is in `UTC`
- **THEN** the page shows the window in UTC with `Europe/Berlin` named as the configured zone

#### Scenario: A disabled window
- **WHEN** the night window is disabled
- **THEN** the page states that no night window applies and shows no start or end time

### Requirement: Confirmation for LOCKDOWN as the unattended level
Saving the unattended level `LOCKDOWN` SHALL ask for confirmation in a dialog that names the level. Saving any other change SHALL NOT ask again.

#### Scenario: Confirming LOCKDOWN
- **WHEN** an admin selects `LOCKDOWN` as the unattended level and saves
- **THEN** a confirmation dialog names `LOCKDOWN` before the request is sent

#### Scenario: Changing the absence threshold
- **WHEN** an admin changes only the absence threshold and saves
- **THEN** no confirmation dialog is shown

### Requirement: Bounds in the form and German and English texts
The form SHALL refuse a value outside the bounds of the join guard requirements before sending it, using the same numbers as the server. A server refusal SHALL be shown in the form with its message. Every text of the section SHALL exist in German and in English.

#### Scenario: An absence threshold outside the bounds
- **WHEN** an admin enters 300 minutes
- **THEN** the form shows a message with the allowed range and the save action is disabled

#### Scenario: A texts check
- **WHEN** the locale files are compared
- **THEN** every key of the settings section exists in `de.json` and in `en.json`

### Requirement: Conversation on the case page
The case page SHALL show the conversation as a thread with each author labelled (staff by name, the player as "Player", redacted and deleted entries marked), a composer for `MODERATOR` and above (2000 character counter, Ctrl+Enter, PII-guard errors shown inline), and banners for a forfeited right and a frozen ticket. `VIEWER` MUST see the thread without a composer.

#### Scenario: Reply
- **WHEN** a moderator sends a reply
- **THEN** it appears in the thread as staff-authored and the composer is cleared

#### Scenario: Viewer
- **WHEN** a viewer opens the case
- **THEN** the thread is shown and no composer is rendered

#### Scenario: Frozen
- **WHEN** the Ban ID was marked leaked after filing
- **THEN** a banner explains the freeze and the composer remains available to staff

### Requirement: Leak, reissue, reveal and export actions
The case page SHALL offer a masked Ban ID with a reveal button (`MODERATOR`+), a dialog to mark the Ban ID leaked with a reason code (`MODERATOR`+), a dialog to reissue it with a mandatory reason (`ADMIN`), and an export of the transcript as JSON or text (`ADMIN`). Controls a role may not use MUST be absent or disabled with an explanation, and the revealed Ban ID MUST NOT persist in browser storage.

#### Scenario: Reveal
- **WHEN** a moderator presses reveal
- **THEN** the Ban ID is shown until the page is left and is not written to browser storage

#### Scenario: Mark leaked
- **WHEN** a moderator confirms the leak dialog with a reason
- **THEN** the timeline shows the leak event and the banner appears

#### Scenario: Export as moderator
- **WHEN** a moderator opens the case
- **THEN** no export control is enabled

### Requirement: Queue shows unanswered player messages
The appeals queue SHALL mark appeals whose latest conversation entry is a player message and link to the case conversation.

#### Scenario: Unanswered
- **WHEN** the newest entry of an open appeal is a player message
- **THEN** the queue row is marked unanswered

### Requirement: Appeal protocol on the case page
The case page SHALL list the protocol versions of each appeal (version, time, entry count, status), open the latest human-readable protocol and offer text and JSON downloads to `VIEWER` and above, mark superseded versions, and show a notice when a decided appeal has no protocol yet. Purged versions MUST NOT be listed with content. The opened protocol MUST NOT be written to browser storage.

#### Scenario: Open the latest
- **WHEN** a viewer opens the protocol of a decided appeal
- **THEN** the text is shown with its version and completeness footer

#### Scenario: Superseded version
- **WHEN** a late edit created version 2
- **THEN** version 1 is listed as superseded and version 2 as current

#### Scenario: Not yet created
- **WHEN** a decided appeal has no protocol
- **THEN** a notice says it is being created

### Requirement: Client rules view
The UI SHALL list client rules with kind, scope, action, enabled state and hit count. Users below `ADMIN` SHALL see the view read-only with every edit action disabled.

#### Scenario: List
- **WHEN** a user opens the view
- **THEN** each rule shows kind, scope, action, enabled state and hit count

#### Scenario: Create a notify rule
- **WHEN** an admin submits a valid channel rule
- **THEN** it appears in the list with the action `NOTIFY` and zero hits

#### Scenario: Read-only for a moderator
- **WHEN** a `MODERATOR` opens the view
- **THEN** rules and hits are listed and every edit action is disabled

#### Scenario: Template needs acknowledgement
- **WHEN** an admin chooses the action `TEMPLATE` for a brand rule
- **THEN** the form shows a warning that the client controls this value and requires the acknowledgement checkbox before saving

### Requirement: Client rule editor
An `ADMIN` SHALL be able to create, edit, enable, disable and delete rules with the match fields of the chosen kind, a scope picker (global, section keys, target kind and names, reusing the section target picker and the CloudNet catalogue), the action with the deny message or the template picker, and the hide option for commands. Server validation errors SHALL show next to the affected field. The message field SHALL state that player-facing text is English.

#### Scenario: Validation error
- **WHEN** the server rejects a pattern
- **THEN** the error shows next to the pattern field and nothing is saved

### Requirement: Catalogue pickers
The rule editor SHALL offer the catalogue (brands, channels, commands, protocol versions with their names) as suggestions with the number of players, and MUST allow free-text entry when the catalogue is unavailable.

#### Scenario: Catalogue unavailable
- **WHEN** the catalogue answers `available: false`
- **THEN** the editor still accepts typed patterns and says suggestions are unavailable

### Requirement: Hits list
The view SHALL list the hits of a rule (player link, time, action, enforced or bypassed, server) and the player page SHALL list the player's recent hits. Neither SHALL show a brand, channel, mod or command text.

#### Scenario: Hit with a template
- **WHEN** a hit applied a template
- **THEN** the entry links to the resulting case

### Requirement: Client hint on the player page
The evasion hints on the player page SHALL show the origin of each linked account (IP, client or both), labelling a client-only link as a weak hint that can be faked or shared, and MUST NOT show a fingerprint.

#### Scenario: Client-only link
- **WHEN** the sightings contain a link with origin `CLIENT`
- **THEN** the hint is labelled "weak: same client setup"

### Requirement: Ticket status on the case page
The case page SHALL show, for each Discord ticket of the case, its number, state, transcript status and protocol version (with a link to the protocol list of the case), a banner when a ticket has no `ticket.transcript_complete` or no stored protocol after closing or lost its channel early, and, for Discord-written entries, the channel and author trust (verified, unverified, player, bot). It MUST NOT show Discord user ids.

#### Scenario: Incomplete transcript
- **WHEN** a closed ticket has no completeness event
- **THEN** a banner states that the transcript may be incomplete and since when

#### Scenario: Protocol missing
- **WHEN** a closed ticket is complete but has no stored protocol
- **THEN** a banner states that the channel is not archived or deleted until the protocol exists

#### Scenario: Entry from Discord
- **WHEN** the timeline holds a Discord message by unverified staff
- **THEN** it is labelled Discord and unverified, with no Discord id

### Requirement: Link a Discord account
The account-link dialog SHALL explain that the same code can be used in Discord with `/link`, and show the linked state and an unlink action for Discord next to the Minecraft link.

#### Scenario: Show state
- **WHEN** a staff member has linked Discord
- **THEN** the dialog shows it as linked with an unlink action

### Requirement: Participant erasure
`ADMIN` SHALL be able to erase a Discord participant from the case page with a confirmation; the entry then shows an anonymous author.

#### Scenario: Erase
- **WHEN** an admin confirms the erasure of the player participant
- **THEN** the entries remain with an anonymous author

### Requirement: VPN policy page
The admin panel SHALL provide a policy page showing the three class policies (`VPN`, `HOSTING`, `PROXY`), the hosting ASN list and the list sources with their attribution, refresh time, entry count and status. Only ADMIN SHALL be able to change a policy, and only ADMIN SHALL see the `DENY` option.

#### Scenario: Moderator opens the policy page
- **WHEN** a moderator opens the policy page
- **THEN** the policies are shown read-only and no change control is offered

#### Scenario: Admin changes a policy
- **WHEN** an admin changes the `VPN` policy to `FLAG`
- **THEN** a confirmation shows the previous value before saving

#### Scenario: Source status
- **WHEN** a list source failed its last refresh
- **THEN** its card shows "failed" with the time of the last successful refresh

### Requirement: Allow-list page
The admin panel SHALL provide an allow-list page for adding and removing exemptions. The reason is required. MODERATOR SHALL NOT see the permanent option. Expired entries SHALL be shown as expired.

#### Scenario: Reason required
- **WHEN** an exemption is submitted without a reason
- **THEN** submit is disabled and the field explains why

#### Scenario: Expired entry
- **WHEN** an exemption has passed its expiry
- **THEN** the entry is shown as expired and no longer applies

### Requirement: Hits on the player page
The player page SHALL list the VPN hits of the player with their class, source, verdict and time, and SHALL show whether the player is on the allow-list. Hits SHALL NOT be shown to any caller without a staff role.

#### Scenario: Player with a flagged login
- **WHEN** a moderator opens a player whose last login was flagged
- **THEN** the hit is listed with its class and source

### Requirement: Sessions section on the player page
The player page SHALL show a "Sessions" section for every role that may open the page, listing the player's sessions from `GET /intel/players/{owner}/sessions`, newest first and paginated. Each row SHALL show the start time, the outcome, the IP address, the ASN organisation, the country (marked as approximate), the client brand and version, the protocol version and the virtual host. The section SHALL show the attribution text of the IP database in its footer.

#### Scenario: Sessions listed
- **WHEN** a moderator opens a player with three sessions
- **THEN** the section lists the three sessions newest first with their IP and provider

#### Scenario: Header identifies the player
- **WHEN** a moderator opens the sessions of a player
- **THEN** the section header shows the player's UUID and name

#### Scenario: No sessions
- **WHEN** the backend returns no sessions
- **THEN** the section says no session has been recorded yet

#### Scenario: Enrichment missing
- **WHEN** a session has no ASN or country
- **THEN** those cells show a dash and the row is still listed

### Requirement: Sessions are not kept in the browser
The sessions section MUST NOT write IP addresses, ASN organisations or session data to browser storage.

#### Scenario: Reload after viewing sessions
- **WHEN** a user views a player's sessions and reloads the browser
- **THEN** no IP address is restored from browser storage

### Requirement: CloudNet target picker
For a SERVER section the section editor SHALL offer a target selector (pattern, CloudNet task, CloudNet group, CloudNet service). For `PATTERN` it SHALL keep the free-text pattern input. For a CloudNet kind it SHALL offer a multi-select fed by `GET /cloudnet/catalogue` (tasks, groups or services according to the kind) and SHALL mark chosen names that are not in the catalogue. The section list SHALL show the target kind next to the targets.

#### Scenario: Pick a task
- **WHEN** a user chooses target CloudNet task and the catalogue lists tasks `BedWars` and `SkyWars`
- **THEN** both are offered and choosing `BedWars` saves the section with `targetKind` `CLOUDNET_TASK` and servers `["BedWars"]`

#### Scenario: Name not in the catalogue
- **WHEN** the saved section names a task that the catalogue does not list
- **THEN** the editor marks it as not in the catalogue and still allows saving

#### Scenario: Switching to patterns
- **WHEN** a user switches the target back to pattern
- **THEN** the pattern input is shown and wildcard characters are accepted again

### Requirement: Free-text fallback
For a CloudNet kind the editor SHALL always allow adding a name as free text. When the catalogue is not available, or its request fails, the editor SHALL work in free-text mode, say that no CloudNet data was reported, and MUST NOT block the form.

#### Scenario: No catalogue
- **WHEN** `GET /cloudnet/catalogue` answers `available` false and the user chooses CloudNet group
- **THEN** a free-text input is shown with a hint that no CloudNet data was reported, and typed names are saved

#### Scenario: Catalogue request fails
- **WHEN** `GET /cloudnet/catalogue` fails
- **THEN** the editor falls back to free text without blocking the form

### Requirement: Service target warning
When the target kind is CloudNet service the editor SHALL show a warning that a service name can belong to a different instance after a restart and that a task or group should be used for lasting bans.

#### Scenario: Warning shown
- **WHEN** a user selects CloudNet service
- **THEN** the warning is visible before saving

#### Scenario: Warning hidden for tasks
- **WHEN** a user selects CloudNet task
- **THEN** the warning is not shown

### Requirement: Lock and unlock on the case page

The case page SHALL offer Lock and Unlock of the appeal ticket's channel to MODERATOR and ADMIN users when the case has a ticket. Unlock SHALL NOT be offered for a freeze made by a leak; the control SHALL say why. A conflict or refusal from the server SHALL be shown with the server's text.

#### Scenario: Moderator locks

- **WHEN** a moderator presses Lock on a case with an open ticket
- **THEN** the request is sent and the control shows the locked state

#### Scenario: Leak freeze

- **WHEN** the ticket is frozen by a leak
- **THEN** Unlock is not offered and the control explains that the freeze was made by the leak check

### Requirement: Discord ticket state on the case page

The case page SHALL show the state of the Discord control message next to the ticket status: the staff member who claimed the case, whether the channel is locked and whether the appeal is decided.

#### Scenario: Claimed from Discord

- **WHEN** a staff member claims the case from Discord
- **THEN** the case page shows that staff member as the assignee without a reload

### Requirement: Appeal conditions page
The admin UI SHALL have an "Appeal conditions" page in the navigation rail that shows the current version number and text and the list of earlier versions to every team role. Only `ADMIN` MUST see an editor with a character counter (limit 4000) and a "Save as new version" action; saving MUST never overwrite a version. The strings exist in German and English.

#### Scenario: Viewer
- **WHEN** a viewer opens the page
- **THEN** the current text and the version list are shown and no editor or save action is rendered

#### Scenario: Admin saves
- **WHEN** an administrator edits the text and saves
- **THEN** a new version becomes current and appears at the top of the version list

#### Scenario: Too long
- **WHEN** the text exceeds 4000 characters
- **THEN** the save action is disabled and the counter shows the overflow

#### Scenario: Concurrent save
- **WHEN** the backend answers HTTP 409 on save
- **THEN** the page reloads the current version and tells the administrator to review and save again
