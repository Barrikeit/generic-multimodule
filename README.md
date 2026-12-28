# generic-multimodule

A starting point for new projects, with three modules:

- `generic-core`: entities, services and shared configuration. Not to be confused with the `core` library.
- `generic-rest`: login, users and search. It also creates and updates the database.
- `generic-ws`: live messages, with STOMP over WebSocket. It has no login of its own.

Build everything from the root with `mvn clean verify`. The database is described in
`generic-core/src/main/resources/config/application-base.yaml`.

## Running

- **Profile:** `dev` if none is given. In production, always set `SPRING_PROFILES_ACTIVE=prod`: `dev`
  has a public JWT secret.
- **`JWT_SECRET`:** required outside `dev`, with at least 32 characters, or the applications do not
  start. It must be the same in both, because a token from `generic-rest` opens the sockets of
  `generic-ws`.
- **Logins:** the access token lasts 10 minutes (24 hours in `dev`) and the refresh token 7 days. With
  5 open sessions, a new login ends the oldest.
- **Rate limit:** login, registration, verification, refresh and the requests about passwords and codes
  share 5 requests a minute for each client address, or for each /64 network with IPv6; any more get
  429. It is on unless `security.rate-limit.enabled` is `false`. Behind a reverse proxy, set its
  address in `TRUSTED_PROXIES`, or all of its users share them. The settings are in
  `application-security.yaml`.
- **Logs:** in `dev` and `prod`, core's `LoggingAspect` writes when each method of the repositories, services
  and controllers starts and ends. When the packages of the project change, change them in
  `ApplicationLoggingAspect` too. Core's `ServerStatusConfiguration` writes every 15 minutes that the
  application is up and, every hour, the state of the database, the memory and the disk. To stop it, remove
  its import in `ScheduledTasksConfiguration`. Both classes are in `config/logging` of `generic-core`.
- **SQL:** not logged. To see it in `dev`, set `show_sql` to `true` in `application-dev.yaml`.
- **`MAIL_HOST`:** set it, with the other `MAIL_*` variables of `application-mail.yaml`, to send real
  email. If the mail server fails, the application only logs it. Two emails are sent at a time and 100 can
  wait: any more are lost, and logged as failed. When the application stops, it gives the ones left 3
  seconds.
- **Updating:** start `generic-rest` first, because it updates the database. `generic-ws` does not start
  without the new columns.
- **Separate Tomcat:** it has to be Tomcat 11. There, the WARs use that server's Tomcat and not the one in
  the `pom.xml`: update the server too.

## Accounts

The migration `V1_3__inserts.sql` creates the administrator `keit`, with the password `1234`: change it.

Requests to `generic-rest` need the header `app-called-service: generic-rest`, except `/api/v1/version`,
`/api/v1/public/**` and the health check. Without it, the ones below get an empty 400. The addresses go after the context path, which in `dev` is
`/generic-rest`:

```bash
curl -X POST http://localhost:9891/generic-rest/api/v1/auth/login \
  -H "app-called-service: generic-rest" -H "Content-Type: application/json" \
  -d '{"username":"keit","password":"1234"}'
```

**Registration:** `POST /api/v1/auth/register` creates a disabled account with the role `USR` and sends an
email with a code of 8 letters and numbers. The user types it, and the project's frontend verifies the
account with `PUT /api/v1/auth/verify?t=<code>`; only then can the user log in. Lower case, spaces and
hyphens are accepted. Each code works once, for 24 hours (`accounts.verification-code-validity`, in
`application.yaml`), and disabling, banning or enabling the account cancels it.
The response of the registration returns the code too, so that the template works without a mail server.
A real project must stop returning it: otherwise verifying proves nothing about the address.

`POST /api/v1/auth/verify/resend` with `{"email": "..."}` sends a new code, which replaces the old one. The
answer is always the same and does not say whether the account exists or is waiting for a code. At most
one of these emails a minute is sent to each account, not counting the one of the registration.
Registration codes from before the migration `V1_5__account_codes.sql` no longer work: their users can ask
for another one like this.

**Reading users:** the role `ADM` can read and search all of them. Everyone else can only read their own
account, with `GET /api/v1/users/me` or by its name or id: anything else is a 403, whether it exists or not.

**Passwords:** a new one ends all the sessions of the user, who has to log in again.

| Request | Effect |
|---|---|
| `PUT /api/v1/users/me/password` with `{"currentPassword": "...", "newPassword": "..."}` | Changes one's own password |
| `POST /api/v1/auth/password/forgot` with `{"email": "..."}` | Sends an email with a code to reset the password |
| `PUT /api/v1/auth/password/reset` with `{"code": "...", "newPassword": "..."}` | Changes the password with that code |

The code to reset a password works once, for 15 minutes (`accounts.reset-code-validity`). Changing the
password, and disabling or banning the account, cancel it, and a disabled or banned account can't get one.
An account locked by failed logins can, and the new password ends that lock. The answer of `forgot` is
always the same and says none of this; at most one of these emails a minute is sent to each account.
Without a mail server (`mail.host`), neither `forgot` nor `resend` sends anything: they only log a warning.
The emails with codes are in the language of the request.

Usernames and emails are unique ignoring case: the migration `V1_4__users_unique_ignoring_case.sql` creates
an index for each. If a database that already has users contains some that differ only in case, that
migration fails and `generic-rest` doesn't start. This query finds them; rename or delete all but one of
each, and start again:

```sql
SET search_path TO generic;
SELECT lower(username) AS value, array_agg(username) AS users FROM users GROUP BY 1 HAVING count(*) > 1
UNION ALL
SELECT lower(email), array_agg(username) FROM users GROUP BY 1 HAVING count(*) > 1;
```

**Blocking users:** only for the role `ADM`, and never on one's own account when disabling or banning.

| Request | Effect |
|---|---|
| `PUT /api/v1/users/id/{id}/disable` | The user can't log in |
| `PUT /api/v1/users/id/{id}/enable` | The user can log in, verified or not |
| `PUT /api/v1/users/id/{id}/ban`, optionally with `{"reason": "..."}` | The same as disabling, with a date and a reason of up to 255 characters |
| `PUT /api/v1/users/id/{id}/unban` | Lifts a ban, and the lock of the failed logins |

A user who is both disabled and banned needs `enable` and `unban`. Disabling and banning end the user's
sessions at once, and their sockets in `generic-ws` within 30 seconds. Any other code that blocks users
must call `UserSessionService.revokeAll` too. Failed logins do not change a ban.

**Failed logins:** 10 wrong passwords in a row (`accounts.max-failed-logins`) lock the account for 30
minutes (`accounts.lock-duration`). Meanwhile even the right password gets the usual wrong-credentials
error, and more failures neither count nor make it longer. `unban` or a password reset ends it sooner. It
keeps the sessions, which can still be refreshed: otherwise, anyone who guesses passwords could log the
real user out. It is not a ban and never lifts one. Only administrators see it, as `lockedUntil` in the
`security` of a user, which is there only while the account is locked. Up to the migration `V1_5` the lockout
was a ban without an end: the accounts it banned stay banned until an administrator lifts it.

**Checking a session:** `POST /api/v1/auth/check` answers 401 if it is missing, expired, ended or not valid.

**Changing accounts in new code:** call `UserRepository.lockSecurity(id)` at the start of the transaction,
before reading the user, and decide on what is read afterwards, as `UserCrudService` does. Otherwise a ban
made at the same time can be lost.

## Languages

`?language=es` or `?language=en` on any address sets the language of that answer. Without it,
`Accept-Language` decides. Any other language gets English. The texts are in
`generic-rest/src/main/resources`: `i18n/` and, for invalid fields, `ValidationMessages*.properties`. To
add a language, add its files there and the language to `localeResolver`, in the `WebMvcConfiguration` of
`generic-rest`. The class it creates, `RequestLocaleResolver`, is in core. The general titles of core's
errors, such as `Unauthorized`, are always in English.

## API docs and health check

- **Swagger UI:** `/api/v1/public/swagger-ui`. In "Authorize", enter `generic-rest` as the header, and the
  token of a login. The docs themselves are in `/api/v1/public/api-docs`.
- **Health check:** `/actuator/health`, `/actuator/health/liveness` and `/actuator/health/readiness` need
  neither login nor header. The first one answers 503 when the database is down, after up to 30 seconds.
  Its details, and the rest of the actuator except `/actuator/info`, are for the role `ADM`.

## WebSocket

Log in to `generic-rest`, connect to `/api/v1/ws` in `generic-ws` (after its context path, which in
`dev` is `/generic-ws`), and send the access token in the `CONNECT` frame, with
`app-called-service: generic-ws`.

- Clients can only send to `/app/**`, and subscribe to `/user/queue/**` and the topics listed in
  `security.websocket.topics`.
- Browsers can only connect from the origins in `security.cors.allowed.origins`.
- When the login ends, the socket closes with status 4401. A refresh ends the old session too, so
  connect again with the new token.

`/actuator/health`, `/actuator/health/liveness` and `/actuator/health/readiness` need no login.
`/actuator/health` answers 503 when the database is down, after up to 30 seconds. This application has no
HTTP login, so the rest of the actuator answers 401.

The full guide, with the error codes, is in the README of `generic-boot-ws`, which works the same way.

If the project has no live messages, delete the `generic-ws` folder and its `<module>` line in the root
`pom.xml`. Nothing else depends on it.
