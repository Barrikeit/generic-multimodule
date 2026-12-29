-- To find the accounts that nobody verified in time, which the application deletes
CREATE INDEX idx_user_security_unverified ON user_security (registration_date)
    WHERE verification_token IS NOT NULL;
