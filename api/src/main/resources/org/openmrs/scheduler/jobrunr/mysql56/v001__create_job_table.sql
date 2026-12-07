-- JobRunr's own v001 indexes the whole of jobSignature, 512 characters, which in utf8 is past the
-- 767 bytes InnoDB indexes under the file format MySQL 5.6 defaults to. A server left at 5.6's
-- default sql_mode truncates the index to what fits and warns, a strict one fails the migration, so
-- index a prefix that fits in utf8 and utf8mb4 alike. See
-- https://openmrs.atlassian.net/browse/TRUNK-6778
--
-- JobRunr splits this file on semicolons and executes each statement on its own, hence none after
-- the last one -- it would leave an empty statement that MySQL rejects.
CREATE TABLE jobrunr_jobs
(
    id           NCHAR(36) PRIMARY KEY,
    version      int          NOT NULL,
    jobAsJson    text         NOT NULL,
    jobSignature VARCHAR(512) NOT NULL,
    state        VARCHAR(36)  NOT NULL,
    createdAt    DATETIME(6)  NOT NULL,
    updatedAt    DATETIME(6)  NOT NULL,
    scheduledAt  DATETIME(6)
);
CREATE INDEX jobrunr_state_idx ON jobrunr_jobs (state);
CREATE INDEX jobrunr_job_signature_idx ON jobrunr_jobs (jobSignature(191));
CREATE INDEX jobrunr_job_created_at_idx ON jobrunr_jobs (createdAt);
CREATE INDEX jobrunr_job_updated_at_idx ON jobrunr_jobs (updatedAt);
CREATE INDEX jobrunr_job_scheduled_at_idx ON jobrunr_jobs (scheduledAt)
