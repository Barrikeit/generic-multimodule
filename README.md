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
- **IDE:** if a main class doesn't start and says that `jakarta/servlet/Filter.class` doesn't exist, the Tomcat of the
  `pom.xml` is missing: its scope is `provided`, so that a separate Tomcat can use its own. In IntelliJ, turn on **Add
  dependencies with "provided" scope to classpath** in the run configuration.

## Deployment

`mvn clean package`, from the root, leaves `dist/generic-rest.war` and `dist/generic-ws.war`. The same files start with
`java -jar` and run in a separate Tomcat.

### Database

PostgreSQL 17, the same database for both, with a schema `generic` and the extension `unaccent`. `generic-rest` creates
the tables, so **start it before `generic-ws`**, which doesn't start without them:

```sql
-- in psql, as an administrator of the server
CREATE ROLE <user> WITH LOGIN PASSWORD '<password>';
ALTER ROLE <user> SET search_path TO generic;
CREATE DATABASE <database>;
\c <database>
CREATE SCHEMA generic AUTHORIZATION <user>;
CREATE EXTENSION unaccent SCHEMA generic;
```

### Settings

As environment variables, for both applications unless it says otherwise:

| Variable | Value |
|----------|-------|
| `SPRING_PROFILES_ACTIVE` | `prod`. Without it the application runs as `dev`, whose secret is public |
| `JWT_SECRET` | At least 32 random characters, or the application doesn't start. The same in both |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://<server>:5432/<database>` |
| `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Those of the database |
| `SECURITY_CORS_ALLOWED_ORIGINS` | The addresses of the frontend, separated by commas. The default ones are of `localhost` |
| `TRUSTED_PROXIES` | `generic-rest`, only behind a reverse proxy: its address, or several or CIDR ranges separated by commas. The proxy must send `X-Forwarded-For`. Without this, all the users share one rate limit |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USER`, `MAIL_PASS`, `MAIL_FROM` | `generic-rest`: the mail server and the sender. Set them: the default server is an example, and the application tries to use it |

Then change the password of the administrator that `V1_3` creates: it is public. See "Accounts".

**Before updating a database that already has users, to `V1_7` or later, make a copy of it**: 5 minutes after starting,
`generic-rest` deletes the accounts that nobody verified in 7 days. To prevent it, start it with
`ACCOUNTS_DELETEUNVERIFIED=false`. See "Unverified accounts", in "Accounts".

### With `java -jar`

It needs Java 21. With the variables set:

```bash
java -jar generic-rest.war --server.port=9891
curl http://localhost:9891/actuator/health   # 200 before starting the other one
java -jar generic-ws.war --server.port=9892
```

Those are the ports by default. In `prod` there is no context path: the login is `/api/v1/auth/login` and the socket
`/api/v1/ws`. Don't give passwords as arguments, because other users of the machine could see them.

### In a separate Tomcat

It has to be Tomcat 11, with Java 21. The WAR uses that server's Tomcat and not the one in the `pom.xml`: update the
server too.

1. Put the variables in `bin/setenv.sh` of Tomcat, with `export NAME='value'`, or in `bin\setenv.bat`, with
   `set "NAME=value"`. All the applications of that Tomcat get them. To give one its own value, write it in
   `conf/Catalina/localhost/<name of the WAR>.xml`, with the name of the setting:

   ```xml
   <Context>
     <Parameter name="spring.datasource.url" value="jdbc:postgresql://..." override="false"/>
   </Context>
   ```

2. Copy `generic-rest.war` to `webapps`. **The name of the file is the context path**: the login is
   `/generic-rest/api/v1/auth/login`.
   Tomcat ignores `SERVER_PORT` and `server.servlet.context-path`: the port is in its `conf/server.xml`.
3. When `generic-rest` answers, copy `generic-ws.war`. Its socket is `/generic-ws/api/v1/ws`. To update, do it in the same
   order. When Tomcat starts with both already there, the tables exist and the order doesn't matter.
   `generic-boot-ws` has a `generic-ws.war` too. To have both in the same Tomcat, rename one: its context path, and so
   the address of its socket, changes with it.

### Behind a proxy

Set `TRUSTED_PROXIES`, as above. For `generic-ws` it must let WebSocket through: HTTP/1.1, with the headers `Upgrade` and
`Connection`.

### Log files

`dist/logs/generic-rest-0.log` and `dist/logs/generic-ws-0.log`, inside the folder that the application, or Tomcat, was
started from. That user must be able to write there. The folder, the size and the name are in the `logger.yaml` of each
application, and the levels in that of `generic-core`. Spring's `logging.*` settings change nothing.

Every line of a request has its correlation id after the thread. It is the `X-Correlation-ID` header of the answer and the
`correlationId` of the errors: search for it to see what happened, also in the emails that the request sent. In
`generic-ws`, each frame of a client has one, but the client doesn't receive it.

In `generic-rest`, an error that no controller sees, such as the 500 of a database that fails or the 400 of a refused
address (`//x`), has the id only in the header, not in the body.

If two copies start from the same folder, the second one writes in `generic-rest-0.log.1`: give each a different folder, or
`logging.file.name` in `logger.yaml`.

### Going back to an older version

A version doesn't start on a database with later migrations: "Detected applied migration not resolved locally: 1.7". Set
`SPRING_FLYWAY_IGNORE_MIGRATION_PATTERNS` to `*:missing,*:future` and it does. Remove it when you update again. Make a copy
of the database before each update.
Do it in `generic-rest`: `generic-ws` doesn't look at the version of the database.

- The version before `V1_7` neither deletes nor replaces unverified accounts. The ones already deleted don't come back.
- In the version before `V1_6`, the 30-minute locks of the failed logins have no effect either. It doesn't start with
  `java -jar`, only in a separate Tomcat.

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
for another one like this. An account registered more than 7 days ago doesn't get another, and a code never
lasts longer than those 7 days: the email says how long. After that, register again.

**Unverified accounts: `generic-rest` deletes accounts by itself, and only a backup of the database brings
them back.** They are the ones that nobody has ever verified and no administrator has enabled, disabled or
banned:

- Every hour, those registered more than 7 days ago, with their roles. The first time is 5 minutes after
  `generic-rest` starts.
- When somebody registers with the email of one whose code has expired. If the new registration fails, the
  old account stays. Its username is free for the new one, but that of any other unverified account is taken
  until it is deleted.

**The accounts from before the migration `V1_7` are included.** So the first deletion comes 5 minutes after
updating: make a copy of the database before. This query, in the version before too, says how many there are:

```sql
SELECT count(*) FROM generic.user_security
WHERE NOT enabled AND NOT banned AND verification_token IS NOT NULL AND login_date IS NULL
  AND registration_date <= now() - interval '7 days';
```

Versions from before 2026-12-27 had a rare failure: a wrong password at the very moment of verifying could
leave the account as if it had not been verified. Those are deleted too.

An account that was verified, enabled, disabled or banned stays, whatever happens to it later. So does one
that has logged in, or that has no registration date. One that the lockout from before `V1_6` banned stays
until its ban is lifted: if it was never verified, enable it before, or it is deleted.

| Setting in the `application.yaml` of `generic-rest` | Default | |
|---|---|---|
| `accounts.unverified-retention` | `7d` | From the registration to the deletion. No code works after it. It can't be shorter than `accounts.verification-code-validity`, or the application doesn't start |
| `accounts.delete-unverified` | `true` | `false` switches off the deletion every hour. An account whose code has expired is still replaced by a new registration |

As environment variables they are `ACCOUNTS_UNVERIFIEDRETENTION` and `ACCOUNTS_DELETEUNVERIFIED`. A number
without a unit is milliseconds.

When it starts, `generic-rest` writes in the log whether it deletes accounts and, in every run, how many.
What it writes in a run has the same id, where the lines of a request have their correlation id. The address
(`directions`) of a deleted user stays. In a project whose own tables refer to `users`, an account in use
there is not deleted: the log names its id. `generic-ws` never deletes accounts.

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
