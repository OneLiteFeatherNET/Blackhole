# Join guard

The join guard decides, at login, whether a player may join the network while nobody on staff is online. It
is a filter on top of the VPN policy and the area bans: it refuses connections from VPN, hosting and proxy
addresses, and, at the strictest level, refuses every owner the network does not know yet.

This page is for operators and staff. The decisions behind it are in `openspec/changes/add-join-guard/design.md`.

## Levels

| Level      | Effect on a login                                                                                              |
|------------|-----------------------------------------------------------------------------------------------------------------|
| `OFF`      | Only area bans and the VPN policy apply.                                                                        |
| `STRICT`   | A login from a VPN, hosting or proxy address is refused (`GUARD_STRICT`).                                       |
| `LOCKDOWN` | As `STRICT`, and an owner who is not known is refused (`GUARD_LOCKDOWN`). Staff are never refused by the guard. |

An owner is **known** when the recorded playtime is at least `BLACKHOLE_GUARD_LOCKDOWN_MIN_PLAYTIME` (default
`PT60M`). An owner with no recorded sessions is not known. Having joined once is not enough: a bot account can
be created at will.

Two sources set the level, and the one in force is the **higher** of them:

- **Manual level.** Set by staff in the panel, with `/guard` or from Discord. It stays until someone changes it.
  A manual `LOCKDOWN` is not undone when staff come online.
- **Unattended level.** Written only by the backend's unattended evaluator (below). It is `OFF` or the configured
  unattended level.

Lowering a level is open to moderators and administrators alike, because it only opens the network. Raising it is
also open to moderators. The panel shows both levels and says which one is in force.

## Unattended triggers

The backend re-evaluates the unattended level every `BLACKHOLE_GUARD_TICK_INTERVAL` (default `PT30S`) from the
staff presence and the clock:

1. **Staff on a proxy:** the unattended level is `OFF`. Presence comes from a heartbeat each Velocity proxy sends
   every 30 seconds with the number of its online players that hold the `blackhole.staff` permission. A proxy whose
   last heartbeat is older than `BLACKHOLE_GUARD_PRESENCE_TTL` (default `PT5M`) no longer counts, so a dead proxy
   does not keep the network open.
2. **Staff absent** for at least `BLACKHOLE_GUARD_UNATTENDED_ABSENCE_THRESHOLD` (default `PT20M`): the unattended
   level applies. If no staff member has ever been seen, the network counts as absent.
3. **Night window:** inside `BLACKHOLE_GUARD_UNATTENDED_NIGHT_WINDOW` (default `01:00-07:00`), read in the zone
   `BLACKHOLE_GUARD_UNATTENDED_ZONE` (default `Europe/Berlin`), the unattended level applies even if staff were
   seen recently. The window is end-exclusive and may cross midnight.

The unattended level is `BLACKHOLE_GUARD_UNATTENDED_LEVEL`, default `STRICT`. It may be `STRICT` or `LOCKDOWN`,
never `OFF`. **`LOCKDOWN` is never automatic by default.** Set it only when unknown players must be kept out
while nobody is watching.

A night with staff online at 03:00 stays open. A night with nobody online from 01:00 closes at 01:00, not at 01:20.

The `unattended.*` values seed the stored settings on the first start only. After that the stored settings win:
change them in the panel or with `PUT /guard/settings`. A later change to these environment variables has no effect.

## Burst rule (off by default)

`BLACKHOLE_GUARD_BURST_ENABLED=false` by default. When enabled, refusals from one ASN are counted in a sliding
window (`BLACKHOLE_GUARD_BURST_WINDOW`, default `PT5M`). When the count reaches `BLACKHOLE_GUARD_BURST_THRESHOLD`
(default `10`), an automatic area ban on that ASN is created for `BLACKHOLE_GUARD_BURST_BAN_DURATION` (default
`PT2H`). Area bans and VPN policy refusals are not counted.

It stays off until the team has a week of summaries without false alarms. Enable it only then.

## Area bans

An area ban covers a whole ASN or country, not a single address. Moderators may ban an ASN for up to 7 days;
permanent ASN bans and country bans are administrators only. Staff can lift any area ban with a reason. Staff
members are exempt from area bans, so a staff member who must be kept out gets a player ban instead.

## Discord and alerts

Level changes, area bans and lifts are published on the event bus (`guard.level_changed`, `area_ban.created`,
`area_ban.lifted`) and posted to the staff channel at once. Refused joins are not posted one by one: every
`BLACKHOLE_GUARD_SUMMARY_INTERVAL` (default `PT10M`) one `guard.denials.summary` message lists the total and the
ten ASNs with the most refusals. A quiet window posts nothing.

No message carries an IP address, an owner hash, a player name or a UUID.

## Fail mode when the backend does not answer

Each proxy keeps the last level it received (from a heartbeat or a login check) in memory, starting at `OFF`. When
the login check times out, errors or gives no verdict, the proxy decides locally:

| Cached level | Non-staff player                                  | Staff permission holder |
|--------------|----------------------------------------------------|-------------------------|
| `OFF`        | Allowed                                            | Allowed                 |
| `STRICT`     | Allowed (fail-open; area bans are not enforced)    | Allowed                 |
| `LOCKDOWN`   | Refused with the lockdown screen (fail-closed)     | Allowed                 |

Accepted gaps: a proxy that starts during an outage has no level and fails open until its first heartbeat, and a
proxy restart during an outage drops a `LOCKDOWN` it held only in memory. The proxies count these fail-open and
fail-closed logins in memory; the counters are not exported as metrics yet. The backend side shows up in
`blackhole.guard.refusals{reason}`, `blackhole.guard.bursts` and `blackhole.guard.summary.published`.

## Deploy order

1. Deploy the Velocity release first. It needs the lockdown screen, the heartbeat and the fail mode. Until it is
   deployed, a proxy shows the VPN screen for any `DENY` without a denial reason.
2. Deploy the backend with the manual and unattended level at `OFF`, burst disabled and no area bans. Presence and
   the history start to fill, so the team sees real staff presence before any setting changes.
3. Set `STRICT` as the unattended level and watch one week of Discord summaries. Only then add area bans.
4. Enable the burst rule after a week of summaries without false alarms.

## Rollback

1. Set the manual and the unattended level to `OFF` in the panel or with `PUT /guard/settings`. The proxies follow
   within 30 seconds.
2. Lift the area bans in the panel.
3. Drop the join guard tables only if the feature is removed for good.

## Configuration reference

All keys live under `blackhole.guard` in `application.yml`, each with an environment variable and a default.

| Key                                   | Env variable                                    | Default         |
|---------------------------------------|-------------------------------------------------|-----------------|
| `tick-interval`                       | `BLACKHOLE_GUARD_TICK_INTERVAL`                 | `PT30S`         |
| `unattended.level`                    | `BLACKHOLE_GUARD_UNATTENDED_LEVEL`              | `STRICT`        |
| `unattended.absence-threshold`        | `BLACKHOLE_GUARD_UNATTENDED_ABSENCE_THRESHOLD`  | `PT20M`         |
| `unattended.night-window`             | `BLACKHOLE_GUARD_UNATTENDED_NIGHT_WINDOW`       | `01:00-07:00`   |
| `unattended.zone`                     | `BLACKHOLE_GUARD_UNATTENDED_ZONE`               | `Europe/Berlin` |
| `presence.ttl`                        | `BLACKHOLE_GUARD_PRESENCE_TTL`                  | `PT5M`          |
| `snapshot-interval`                   | `BLACKHOLE_GUARD_SNAPSHOT_INTERVAL`             | `PT2M`          |
| `lockdown.min-playtime`               | `BLACKHOLE_GUARD_LOCKDOWN_MIN_PLAYTIME`         | `PT60M`         |
| `summary-interval`                    | `BLACKHOLE_GUARD_SUMMARY_INTERVAL`              | `PT10M`         |
| `burst.enabled`                       | `BLACKHOLE_GUARD_BURST_ENABLED`                 | `false`         |
| `burst.threshold`                     | `BLACKHOLE_GUARD_BURST_THRESHOLD`               | `10`            |
| `burst.window`                        | `BLACKHOLE_GUARD_BURST_WINDOW`                  | `PT5M`          |
| `burst.ban-duration`                  | `BLACKHOLE_GUARD_BURST_BAN_DURATION`            | `PT2H`          |
