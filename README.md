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
- **`MAIL_HOST`:** set it, with the other `MAIL_*` variables of `application-mail.yaml`, to send real
  email. If the mail server fails, the application only logs it. Two emails are sent at a time and 100 can
  wait: any more are lost, and logged as failed. When the application stops, it gives the ones left 3
  seconds.

## Accounts

The migration `V1_3__inserts.sql` creates the administrator `keit`, with the password `1234`: change it.

Requests to `generic-rest`, except `/api/v1/version`, need the header `app-called-service: generic-rest`.
Without it, the ones below get an empty 400. The addresses go after the context path, which in `dev` is
`/generic-rest`:

```bash
curl -X POST http://localhost:9891/generic-rest/api/v1/auth/login \
  -H "app-called-service: generic-rest" -H "Content-Type: application/json" \
  -d '{"username":"keit","password":"1234"}'
```

**Registration:** `POST /api/v1/auth/register` creates a disabled account with the role `USR`. It can log
in after `PUT /api/v1/auth/verify?t=<token>`, and each token works once. The email of the registration
already carries the token, but the response returns it too, so that the template works without a mail
server. A real project must stop returning it: otherwise verifying proves nothing about the address.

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
| `PUT /api/v1/users/id/{id}/unban` | Lifts a ban, or the lockout after failed logins |

A user who is both disabled and banned needs `enable` and `unban`. Disabling and banning end the user's
sessions at once, and their sockets in `generic-ws` within 30 seconds. Any other code that blocks users
must call `UserSessionService.revokeAll` too. The lockout after more than 10 failed logins keeps the
sessions: otherwise, anyone who guesses passwords could log the real user out.

The error texts, in English and Spanish, are in `generic-rest/src/main/resources`: `i18n/` and, for
invalid fields, `ValidationMessages*.properties`.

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
