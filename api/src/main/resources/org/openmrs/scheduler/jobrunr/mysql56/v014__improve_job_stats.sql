-- JobRunr's own v014 recreates jobrunr_jobs_stats selecting from a derived table, which MySQL only
-- allows in a view since 5.7.7, so this variant keeps the view of v010 and applies only the index
-- changes. The view is dropped IF EXISTS because a 2.9.0 startup that failed on JobRunr's v014 has
-- already dropped it. See https://openmrs.atlassian.net/browse/TRUNK-6778
--
-- JobRunr splits this file on semicolons and executes each statement on its own, hence none after
-- the last one -- it would leave an empty statement that MySQL rejects.
DROP VIEW IF EXISTS jobrunr_jobs_stats;

CREATE VIEW jobrunr_jobs_stats
as
select count(*)                                                                 as total,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'AWAITING')   as awaiting,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'SCHEDULED')  as scheduled,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'ENQUEUED')   as enqueued,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'PROCESSING') as processing,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'FAILED')     as failed,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'SUCCEEDED')  as succeeded,
       (select cast(cast(value as char(10)) as decimal(10, 0))
        from jobrunr_metadata jm
        where jm.id = 'succeeded-jobs-counter-cluster')                         as allTimeSucceeded,
       (select count(*) from jobrunr_jobs jobs where jobs.state = 'DELETED')    as deleted,
       (select count(*) from jobrunr_backgroundjobservers)                      as nbrOfBackgroundJobServers,
       (select count(*) from jobrunr_recurring_jobs)                            as nbrOfRecurringJobs
from jobrunr_jobs j;

DROP INDEX jobrunr_job_updated_at_idx ON jobrunr_jobs;

CREATE INDEX jobrunr_jobs_state_updated_idx ON jobrunr_jobs (state ASC, updatedAt ASC)
