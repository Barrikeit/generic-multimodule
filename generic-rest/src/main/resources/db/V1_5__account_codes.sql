-- Codes to reset a forgotten password, and registration codes that expire and can be sent again.
-- The registration codes from before this migration have no expiry date and no longer work: whoever is waiting for
-- one can ask for another (POST /api/v1/auth/verify/resend).
ALTER TABLE user_security
    ADD COLUMN verification_expires_at TIMESTAMP WITH TIME ZONE NULL, -- until when verification_token works
    ADD COLUMN verification_resent_at  TIMESTAMP WITH TIME ZONE NULL, -- when the user last asked for another one
    ADD COLUMN reset_code              VARCHAR(64)              NULL, -- sha-256 of the code to reset the password
    ADD COLUMN reset_code_expires_at   TIMESTAMP WITH TIME ZONE NULL, -- until when reset_code works
    ADD COLUMN reset_code_sent_at      TIMESTAMP WITH TIME ZONE NULL; -- when the user last asked for one

CREATE UNIQUE INDEX uq_user_security_reset_code ON user_security (reset_code);
