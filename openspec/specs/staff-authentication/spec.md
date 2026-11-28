# staff-authentication Specification

## Purpose
Defines how the backend authenticates callers with Microsoft Entra ID access tokens, maps token claims to roles, which role each endpoint group needs, which routes stay public, and how the system runs without Entra in development and tests.

## Requirements

### Requirement: Bearer token validation
The backend SHALL require `Authorization: Bearer <JWT>` on every route except the public routes, and MUST accept a token only if its signature verifies against the configured JWKS, its `iss` equals the configured issuer, its `aud` equals the configured API audience and it is not expired. A request with a missing or invalid token MUST be answered with HTTP 401 and MUST NOT reach a controller. The backend MUST keep no session and set no cookie.

#### Scenario: Valid token
- **WHEN** a request carries a correctly signed, unexpired token with the configured issuer and audience
- **THEN** the request is authenticated and routed

#### Scenario: Missing token
- **WHEN** a request to a protected route carries no `Authorization` header
- **THEN** the response is HTTP 401

#### Scenario: Wrong issuer, audience or signature
- **WHEN** the token has another issuer, another audience, a signature from an unknown key, or `alg` `none`
- **THEN** the response is HTTP 401

#### Scenario: Expired token
- **WHEN** the token's `exp` is in the past
- **THEN** the response is HTTP 401

### Requirement: Insecure issuer guard
The backend MUST refuse to start when the configured issuer uses plain `http` or a `localhost` host and the active environment is neither `dev` nor `test`, unless `blackhole.security.allow-insecure-issuer` is `true`. There SHALL be no setting that disables authentication.

#### Scenario: Production with the local default issuer
- **WHEN** the backend starts in a non-dev environment with the default `http://localhost` issuer
- **THEN** startup fails with a message naming the issuer setting

### Requirement: Role mapping
The backend SHALL derive internal roles `ADMIN`, `MODERATOR`, `VIEWER`, `PROXY` and `METRICS` from token claims, with configurable claim names and accepted values per role, and MUST hard-code no group name or object id. `ADMIN` MUST imply `MODERATOR` and `MODERATOR` MUST imply `VIEWER`. A token without a mapped value MUST have no role and be answered with HTTP 403 on any role-protected route.

#### Scenario: Human role from a group object id
- **WHEN** the moderator group object id is configured and a delegated token's `groups` contains it
- **THEN** the caller has `MODERATOR` and `VIEWER` but not `ADMIN`

#### Scenario: Machine role from an app role
- **WHEN** an app-only token's `roles` contains `Blackhole.Proxy`
- **THEN** the caller has `PROXY`

#### Scenario: Switching to app-role assignment is configuration only
- **WHEN** `claim-human` is set to `roles` and the per-role values to app role values such as `Blackhole.Moderator`
- **THEN** a delegated token whose `roles` contains that value grants `MODERATOR` without any code change

#### Scenario: Groups overage
- **WHEN** a delegated token has no `groups` claim but carries `_claim_names` or `hasgroups` for groups
- **THEN** the caller has no role, a role-protected route answers HTTP 403 with the reason `groups-overage`, the event is logged without the token, and no Microsoft Graph call is made

#### Scenario: Signed in without a mapped group
- **WHEN** a valid delegated token carries `groups` but none of the configured object ids
- **THEN** every role-protected route answers HTTP 403

#### Scenario: Unmapped token
- **WHEN** a valid token carries no recognised value in the claim for its kind
- **THEN** a protected route answers HTTP 403

### Requirement: Human and machine tokens are separated
On delegated tokens (those carrying `scp`) the backend SHALL read the claim named by `blackhole.security.roles.claim-human` (default `groups`, values are Entra group object ids) and MAY grant `ADMIN`, `MODERATOR`, `VIEWER` and `METRICS`. On app-only tokens (no `scp`) it SHALL read `blackhole.security.roles.claim-machine` (default `roles`, values are app role values) and MAY grant `PROXY` and `METRICS`. A value in the claim of the other token kind MUST grant nothing.

#### Scenario: App-only token with a human role
- **WHEN** an app-only token carries the moderator value in its `roles` claim
- **THEN** the moderator role is not granted

#### Scenario: Delegated token with the proxy role
- **WHEN** a user token carries the proxy value
- **THEN** the proxy role is not granted

#### Scenario: Metrics group member
- **WHEN** a delegated token's `groups` contains the configured metrics group object id
- **THEN** the caller has `METRICS` and can call `GET /prometheus`

### Requirement: Permission matrix
The backend SHALL enforce a minimum role per endpoint group: read-only routes (including `GET /cloudnet/catalogue`) need `VIEWER`; moderation routes (apply, preview and revoke punishments, resolve reports, review appeals, adjust ELO, add evidence, profile create and update) and intake routes need `MODERATOR`; section, template and vanilla-import writes, evidence deletion, profile deletion and staff-actor anonymization need `ADMIN`; `PUT /cloudnet/catalogue` needs the `PROXY` role and no human role; `GET /prometheus` needs `METRICS`. A route with no explicit rule MUST be rejected.

#### Scenario: Viewer attempts a moderation action
- **WHEN** a `VIEWER` calls `POST /punishment/apply`
- **THEN** the response is HTTP 403 and nothing is changed

#### Scenario: Moderator attempts admin configuration
- **WHEN** a `MODERATOR` calls `POST /section`
- **THEN** the response is HTTP 403

#### Scenario: Proxy attempts erasure
- **WHEN** a `PROXY` caller calls `DELETE /evidence/{id}`
- **THEN** the response is HTTP 403

#### Scenario: Matrix is checked against every route
- **WHEN** the build runs the route-coverage test
- **THEN** every registered route has a rule and its allowed roles equal the documented matrix

#### Scenario: Admin attempts to write the catalogue
- **WHEN** an `ADMIN` human token calls `PUT /cloudnet/catalogue`
- **THEN** the response is HTTP 403 and nothing is stored

#### Scenario: Viewer reads the catalogue
- **WHEN** a `VIEWER` calls `GET /cloudnet/catalogue`
- **THEN** the request is authorized

### Requirement: Proxy role is least-privilege
The `PROXY` role SHALL be allowed exactly its routes: punishment and profile reads, section and template reads, player lookup, evidence list, punishment apply and revoke, evidence upload, the intake routes, and `PUT /cloudnet/catalogue`. It MUST NOT be allowed any admin, erasure or review route, nor `GET /cloudnet/catalogue`.

#### Scenario: Proxy applies a punishment
- **WHEN** a `PROXY` caller calls `POST /punishment/apply`
- **THEN** the request is authorized

#### Scenario: Proxy resolves a report
- **WHEN** a `PROXY` caller calls `POST /report/{id}/resolve`
- **THEN** the response is HTTP 403

#### Scenario: Proxy reports the catalogue
- **WHEN** a `PROXY` caller calls `PUT /cloudnet/catalogue`
- **THEN** the request is authorized

#### Scenario: Proxy reads the catalogue
- **WHEN** a `PROXY` caller calls `GET /cloudnet/catalogue`
- **THEN** the response is HTTP 403

### Requirement: Public and operational routes
`GET /health` SHALL be the only public route and MUST expose status only, no component details. `GET /prometheus` MUST require `METRICS`. Swagger and OpenAPI views MUST NOT be reachable anonymously; they SHALL be served only when `blackhole.docs.enabled` is `true` and then require `VIEWER`.

#### Scenario: Health probe
- **WHEN** an unauthenticated client calls `GET /health`
- **THEN** the response is HTTP 200 with status only

#### Scenario: Metrics scrape without credentials
- **WHEN** an unauthenticated client calls `GET /prometheus`
- **THEN** the response is HTTP 401

#### Scenario: Swagger disabled by default
- **WHEN** documentation is not enabled and a client requests `/swagger-ui`
- **THEN** the response is not a documentation page

### Requirement: Reserved prefix for the player portal
The route prefix `/public/**` SHALL be used only by the player portal. Every route under it MUST declare an explicit rule that is not a staff role: `POST /public/session` is anonymous and every other route requires a valid player session. No route outside `/public/**` MAY accept a player session, and no staff role MAY authorize a route that needs one.

#### Scenario: No route under the prefix
- **WHEN** the route-coverage test lists all routes under `/public`
- **THEN** each has the anonymous or player-session rule, none uses a staff role, and a route without a rule fails the build

#### Scenario: Player session on a staff route
- **WHEN** a request with a player session token calls a route outside `/public/**`
- **THEN** it is rejected

#### Scenario: Staff token on a session route
- **WHEN** a request with a valid staff token and no player session calls `GET /public/conversation`
- **THEN** the response is HTTP 401

### Requirement: Caller identity endpoint
The backend SHALL provide `GET /auth/me` for any caller with a valid token, including one that has no role, returning the caller's `oid`, display name (if any) and internal roles (an empty list when none is mapped).

#### Scenario: Moderator asks who they are
- **WHEN** a moderator calls `GET /auth/me`
- **THEN** the response contains their `oid`, name and the roles `MODERATOR` and `VIEWER`

#### Scenario: Signed-in user without a mapped group
- **WHEN** a user with a valid token and no mapped group calls `GET /auth/me`
- **THEN** the response is HTTP 200 with an empty role list, so the UI can show its no-access page

### Requirement: Development and test issuer
The system SHALL run and be testable without Microsoft Entra: the local compose file SHALL provide a mock OIDC server (users carry a `groups` claim of fake object ids) whose issuer and JWKS URL are the only differences from production configuration, and backend tests SHALL sign their own JWTs with a per-test key and make no network call.

#### Scenario: Local sign-in with the mock server
- **WHEN** a developer starts compose and the backend with the default dev settings
- **THEN** a token issued by the mock server for the admin test user is accepted

#### Scenario: Tests need no network
- **WHEN** the backend test suite runs offline
- **THEN** all authentication tests pass using self-signed tokens

### Requirement: Report routes in the matrix
`GET /report/{identifier}` SHALL need `VIEWER`. `GET /report/feedback/{owner}` and `POST /report/feedback/{identifier}/ack` SHALL be allowed for `PROXY` only, so the proxy's least-privilege set grows by exactly these two routes.

#### Scenario: Human on a proxy route
- **WHEN** an `ADMIN` calls `GET /report/feedback/{owner}`
- **THEN** the response is HTTP 403

#### Scenario: Proxy reads one report
- **WHEN** a `PROXY` caller calls `GET /report/{identifier}`
- **THEN** the response is HTTP 403

### Requirement: Permission rows for the conversation
The permission matrix SHALL contain: `GET /punishment/{ref}/ban-id` for `MODERATOR` and `PROXY`; case messages `POST` and ban-id leak for `MODERATOR`; message redact, player-side erase, Ban ID reissue and transcript export for `ADMIN`; reading the conversation for `VIEWER`. `PROXY` MUST have no case rule.

#### Scenario: Proxy and case
- **WHEN** a `PROXY` caller posts a case message
- **THEN** the response is HTTP 403

#### Scenario: Matrix test
- **WHEN** the permission-matrix test runs
- **THEN** every new route's allowed roles equal the documented rows

### Requirement: Client rule team routes
Rule reads (`GET /client-rule`, `GET /client-rule/{key}`) SHALL need `VIEWER` or higher, or `PROXY`; rule writes (`POST /client-rule`, `PUT /client-rule/{key}`, `DELETE /client-rule/{key}`) SHALL need `ADMIN`. Hit and catalogue reads (`GET /client-rule/{key}/hits`, `GET /client-rule/hits`, `GET /client-rule/catalogue`) SHALL need `VIEWER` or higher and deny `PROXY`.

#### Scenario: Admin writes
- **WHEN** an `ADMIN` creates a rule
- **THEN** the response is 201

#### Scenario: Proxy cannot edit
- **WHEN** the `PROXY` role creates or deletes a rule
- **THEN** the response is 403

#### Scenario: Proxy cannot read hits
- **WHEN** the `PROXY` role reads hits or the catalogue
- **THEN** the response is 403

### Requirement: Client rule proxy routes
`PUT /client-rule/catalogue`, `POST /client-rule/hit` and `POST /evasion/fingerprint` SHALL be `PROXY` only. `METRICS` and `DISCORD` SHALL be denied on every client rule route, and the permission matrix and route coverage tests SHALL assert each row with every role.

#### Scenario: Staff cannot report
- **WHEN** an `ADMIN` posts a hit or submits a fingerprint
- **THEN** the response is 403

#### Scenario: Discord role
- **WHEN** the `DISCORD` role calls any client rule route
- **THEN** the response is 403

### Requirement: Discord role is least-privilege
The `DISCORD` role SHALL be granted by the app role `Blackhole.Discord` in app-only tokens and SHALL imply no other role. It MUST NOT be allowed any `/case`, `/punishment`, `/appeal`, admin or erasure route, and the staff roles and `PROXY` MUST NOT be allowed `/discord/**`.

#### Scenario: Matrix test
- **WHEN** the permission-matrix test runs
- **THEN** every `/discord/**` route allows only `DISCORD` and `DISCORD` is allowed nowhere else

#### Scenario: Human token on the facade
- **WHEN** an admin token calls `GET /discord/tickets`
- **THEN** the response is HTTP 403

#### Scenario: Delegated token with the role name
- **WHEN** a delegated (user) token is used on a `/discord/**` route
- **THEN** the response is HTTP 403, because the role is read only from app-only tokens

### Requirement: Discord routes
The `DISCORD` role MUST be allowed exactly the `/discord/**` routes: link confirm, whoami and unlink (phase 0), and later open and list tickets, update a ticket, read the outbox, ingest messages, record relay links, close a ticket (which stores its protocol), ensure its protocol, list staff links, leak check and the notification reads.

#### Scenario: Bot token on a case route
- **WHEN** a token with `Blackhole.Discord` calls `GET /case`
- **THEN** the response is HTTP 403

#### Scenario: Bot token on the facade
- **WHEN** a token with `Blackhole.Discord` calls `POST /discord/tickets/{id}/protocol/ensure`
- **THEN** the call is allowed

### Requirement: Pinned signature algorithm
The backend MUST accept only the RSA signature algorithm `RS256` for bearer tokens. A token signed with any other `alg`, including `none` and HMAC algorithms, MUST be answered with HTTP 401, even when its signature would verify with a key the backend holds.

#### Scenario: HMAC token signed with the public key
- **WHEN** a token is signed with `HS256` using the bytes of the issuer's public key as the secret
- **THEN** the response is HTTP 401 and no controller is reached

#### Scenario: RS256 token from the issuer
- **WHEN** a correctly signed `RS256` token with the configured issuer and audience is presented
- **THEN** the request is authenticated

### Requirement: Audience and tenant are mandatory outside development
When the active environment is neither `dev` nor `test`, the backend MUST refuse to start unless `blackhole.security` has a non-empty audience that is the API application's client id (a GUID) and a non-empty tenant id. The audience MUST equal the `aud` claim of a v2 access token issued for the API. No default audience MAY be used outside development.

#### Scenario: Production start without an audience
- **WHEN** the backend starts in a non-dev environment with no audience configured
- **THEN** startup fails with a message naming the audience setting

#### Scenario: Production start with a non-GUID audience
- **WHEN** the audience is `blackhole-api` or `api://<guid>` in a non-dev environment
- **THEN** startup fails with a message naming the audience setting

#### Scenario: Token for another tenant
- **WHEN** a valid token's `tid` differs from the configured tenant id
- **THEN** the response is HTTP 401

### Requirement: Token version
The backend SHALL accept only v2 access tokens, meaning tokens whose `ver` claim is `2.0`. A token with any other `ver`, or with no `ver`, MUST be answered with HTTP 401.

#### Scenario: v1 token
- **WHEN** a token carries `ver` `1.0`
- **THEN** the response is HTTP 401

### Requirement: Clock skew bound
The backend MUST allow at most 60 seconds of clock skew when checking `exp` and `nbf`, and the bound MUST be configurable only downwards.

#### Scenario: Token not yet valid by more than the bound
- **WHEN** a token's `nbf` is 2 minutes in the future
- **THEN** the response is HTTP 401

#### Scenario: Token expired less than the bound ago
- **WHEN** a token's `exp` passed 30 seconds ago
- **THEN** the request is authenticated

### Requirement: App-only tokens are bound to an allowed client
For an app-only token, a machine role (`PROXY`, `METRICS` or `DISCORD`) MUST be granted only when the token's `azp` claim is in the configured allow-list for that role. A token with the role value and an `azp` not on the list MUST grant no role. The `appid` claim MUST NOT be used for this check.

#### Scenario: Listed client with the proxy role
- **WHEN** an app-only token carries `Blackhole.Proxy` in `roles` and its `azp` is on the proxy allow-list
- **THEN** the caller has `PROXY`

#### Scenario: Unlisted client with the proxy role
- **WHEN** an app-only token carries `Blackhole.Proxy` in `roles` and its `azp` is not on the proxy allow-list
- **THEN** the caller has no role and a `PROXY` route answers HTTP 403

### Requirement: Machine clients send secrets only over https
A machine client (the Velocity plugin and the Discord bot) MUST refuse a token endpoint whose scheme is not `https` unless the environment is `dev` or `test`. The client MUST NOT send its client secret to a non-`https` endpoint in any other environment.

#### Scenario: Plain http token endpoint in production
- **WHEN** a machine client is configured with an `http` token endpoint outside dev and test
- **THEN** the client refuses to start and no request carries the secret

#### Scenario: Https token endpoint
- **WHEN** a machine client is configured with an `https` token endpoint
- **THEN** the client requests a token
