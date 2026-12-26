-- Usernames and emails are looked up ignoring case, so two that differ only in case break both accounts.
-- On a database that already has such users this migration fails and the application does not start.
-- This query finds them: rename or delete all but one of each, and start the application again.
--
-- SELECT lower(username) AS value, array_agg(username) AS users FROM users GROUP BY 1 HAVING count(*) > 1
-- UNION ALL
-- SELECT lower(email), array_agg(username) FROM users GROUP BY 1 HAVING count(*) > 1;

CREATE UNIQUE INDEX uq_users_username_lower ON users (lower(username));
CREATE UNIQUE INDEX uq_users_email_lower ON users (lower(email));
