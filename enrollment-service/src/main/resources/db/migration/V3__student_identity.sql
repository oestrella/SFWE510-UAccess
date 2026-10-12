-- Identity ownership is keyed by the verified OIDC subject, never by a user-supplied student ID/email.
ALTER TABLE students ADD COLUMN identity_subject varchar(255);
ALTER TABLE students ADD CONSTRAINT uq_students_identity UNIQUE (identity_subject);
