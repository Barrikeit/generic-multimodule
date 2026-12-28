-- Too many failed logins lock an account for a while. That is apart from "banned", which only an administrator sets.
-- The accounts that the old lockout banned stay banned until an administrator lifts it: nothing tells them apart.
ALTER TABLE user_security
    ADD COLUMN locked_until TIMESTAMP WITH TIME ZONE NULL; -- until when failed logins keep the account locked

-- The roles of a user. The primary key starts with the role
CREATE INDEX idx_user_roles_user ON user_roles (id_user);

-- The account that is waiting for a code. Most are not waiting for any
CREATE INDEX idx_user_security_verification_token ON user_security (verification_token)
    WHERE verification_token IS NOT NULL;
