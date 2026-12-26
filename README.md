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
- **Banned users:** `UserCrudService.toggleEnableUser` ends the sessions of the users it disables or
  bans. Any other code that does so must call `UserSessionService.revokeAll`. The lockout after failed
  logins keeps the sessions.

## WebSocket

Log in to `generic-rest`, connect to `/api/v1/ws` in `generic-ws` (after its context path, which in
`dev` is `/generic-ws`), and send the access token in the `CONNECT` frame, with
`app-called-service: generic-ws`.

- Clients can only send to `/app/**`, and subscribe to `/user/queue/**` and the topics listed in
  `security.websocket.topics`.
- Browsers can only connect from the origins in `security.cors.allowed.origins`.
- When the login ends, the socket closes with status 4401. A refresh ends the old session too, so
  connect again with the new token.

The full guide, with the error codes, is in the README of `generic-boot-ws`, which works the same way.

If the project has no live messages, delete the `generic-ws` folder and its `<module>` line in the root
`pom.xml`. Nothing else depends on it.
