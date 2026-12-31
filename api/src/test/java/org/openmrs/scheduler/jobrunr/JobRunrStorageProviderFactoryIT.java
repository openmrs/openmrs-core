/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.scheduler.jobrunr;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import javax.sql.DataSource;

import org.jobrunr.JobRunrException;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.sql.common.DatabaseCreator;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.jobrunr.storage.sql.common.migrations.SqlMigration;
import org.jobrunr.storage.sql.mysql.MySqlStorageProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs JobRunr's schema migrations on MySQL, also against the states a migration that failed
 * partway leaves behind, since MySQL commits DDL statement by statement.
 *
 * @see <a href="https://openmrs.atlassian.net/browse/TRUNK-6778">TRUNK-6778</a>
 */
@Testcontainers(disabledWithoutDocker = true)
public class JobRunrStorageProviderFactoryIT {

	/**
	 * The oldest MySQL JobRunr's migrations run on is 8.0.19, where a subquery without a FROM clause
	 * arrived, but images before 8.0.29 publish no arm64 manifest, so this is the oldest 8.0 that also
	 * runs where the suite does.
	 */
	@Container
	private static final MySQLContainer<?> MYSQL_8 = new MySQLContainer<>("mysql:8.0.36").withUsername("test")
	        .withPassword("test").withDatabaseName("test");

	private static final String[] DROP_JOBRUNR_OBJECTS = { "drop view if exists jobrunr_jobs_stats",
	        "drop table if exists jobrunr_jobs", "drop table if exists jobrunr_recurring_jobs",
	        "drop table if exists jobrunr_backgroundjobservers", "drop table if exists jobrunr_metadata",
	        "drop table if exists jobrunr_migrations" };

	@BeforeEach
	public void dropJobRunrObjects() throws SQLException {
		for (String drop : DROP_JOBRUNR_OBJECTS) {
			execute(dataSource(), drop);
		}
	}

	@Test
	public void shouldRunJobRunrsOwnMigrations() throws SQLException {
		DataSource dataSource = dataSource();

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertTrue(appliedMigrations(dataSource).contains("v016__alter_jobs_stats_add_awaiting_jobs.sql"));
	}

	/**
	 * JobRunr's v001 creates the jobs table first, so failing on any statement after it leaves the
	 * table behind with the migration unrecorded - the state this ticket reports as "Table
	 * 'jobrunr_jobs' already exists".
	 */
	@Test
	public void shouldRunTheMigrationsWithAJobsTableLeftBehind() throws SQLException {
		DataSource dataSource = dataSource();
		execute(dataSource, "create table jobrunr_jobs (id nchar(36) primary key)");

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}
	}

	/**
	 * The checks, the repair and the migrations of both servers run under one advisory lock, so the
	 * second waits and sees v001 as recorded instead of dropping the table the first just repaired.
	 */
	@Test
	public void shouldStartTwoServersAtOnceAgainstAHalfMigratedDatabase() throws Exception {
		DataSource dataSource = dataSource();
		execute(dataSource, "create table jobrunr_jobs (id nchar(36) primary key)");

		ExecutorService servers = Executors.newFixedThreadPool(2);
		try {
			List<Future<StorageProvider>> started = servers
			        .invokeAll(List.of(() -> JobRunrStorageProviderFactory.create(dataSource),
			            () -> JobRunrStorageProviderFactory.create(dataSource)));
			for (Future<StorageProvider> server : started) {
				try (StorageProvider storageProvider = server.get()) {
					assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
				}
			}
		} finally {
			servers.shutdown();
		}

		assertTrue(appliedMigrations(dataSource).contains("v016__alter_jobs_stats_add_awaiting_jobs.sql"));
	}

	/** A table holding rows is not one a migration left behind, whatever JobRunr has recorded. */
	@Test
	public void shouldNotDropALeftBehindJobsTableHoldingRows() throws SQLException {
		DataSource dataSource = dataSource();
		execute(dataSource, "create table jobrunr_jobs (id nchar(36) primary key)");
		execute(dataSource, "insert into jobrunr_jobs values ('a-job')");

		assertThrows(JobRunrException.class, () -> JobRunrStorageProviderFactory.create(dataSource));
		assertEquals("1", queryForString(dataSource, "select count(*) from jobrunr_jobs"));
	}

	/**
	 * JobRunr's v014 drops the stats view before recreating it, so failing in between leaves the view
	 * gone with v014 unrecorded, and v014 fails on its own DROP VIEW on every start after.
	 */
	@Test
	public void shouldRunTheMigrationsAfterAStartupFailedOnTheStatsViewMigration() throws SQLException {
		DataSource dataSource = dataSource();
		new UpToV013DatabaseCreator(dataSource).runMigrations();
		execute(dataSource, "drop view jobrunr_jobs_stats");
		assertThrows(JobRunrException.class, () -> SqlStorageProviderFactory.using(dataSource));

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertTrue(appliedMigrations(dataSource).contains("v016__alter_jobs_stats_add_awaiting_jobs.sql"));
	}

	/**
	 * A database migrated by a fixed 2.9.x on MySQL 5.6 carries the stats view of v010, which its
	 * variant of v014 keeps, with v014 recorded. Upgraded to MySQL 8 and this version, it needs no
	 * repair: JobRunr's own v016 replaces the view.
	 */
	@Test
	public void shouldReplaceTheStatsViewOfAFixed29xMigratedOnMySql56() throws SQLException {
		DataSource dataSource = dataSource();
		new UpToV013DatabaseCreator(dataSource).runMigrations();
		// the 5.6 variant of v014 keeps the view of v010 and applies only the index changes
		execute(dataSource, "drop index jobrunr_job_updated_at_idx on jobrunr_jobs");
		execute(dataSource, "create index jobrunr_jobs_state_updated_idx on jobrunr_jobs (state asc, updatedAt asc)");
		execute(dataSource, "insert into jobrunr_migrations values (uuid(), 'v014__improve_job_stats.sql', now())");
		assertFalse(jobStatsViewDefinition(dataSource).contains("job_stat_results"));

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertTrue(jobStatsViewDefinition(dataSource).contains("job_stat_results"));
		assertTrue(appliedMigrations(dataSource).contains("v016__alter_jobs_stats_add_awaiting_jobs.sql"));
	}

	/**
	 * The stats view is created by migrations JobRunr records as applied, so nothing of JobRunr's
	 * recreates it once it is gone.
	 */
	@Test
	public void shouldCreateTheJobStatsViewWhenItIsMissing() throws SQLException {
		DataSource dataSource = dataSource();
		JobRunrStorageProviderFactory.create(dataSource).close();
		execute(dataSource, "drop view jobrunr_jobs_stats");

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		// the view of v016, not an older one: only it carries the awaiting column
		assertTrue(jobStatsViewDefinition(dataSource).contains("awaiting"));
	}

	private DataSource dataSource() {
		return new DriverManagerDataSource(MYSQL_8.getJdbcUrl(), MYSQL_8.getUsername(), MYSQL_8.getPassword());
	}

	private String jobStatsViewDefinition(DataSource dataSource) throws SQLException {
		return queryForString(dataSource, "select view_definition from information_schema.views "
		        + "where table_schema = database() and table_name = 'jobrunr_jobs_stats'");
	}

	private String appliedMigrations(DataSource dataSource) throws SQLException {
		return queryForString(dataSource, "select group_concat(script) from jobrunr_migrations");
	}

	private String queryForString(DataSource dataSource, String sql) throws SQLException {
		try (Connection connection = dataSource.getConnection();
		        Statement statement = connection.createStatement();
		        ResultSet resultSet = statement.executeQuery(sql)) {
			return resultSet.next() && resultSet.getString(1) != null ? resultSet.getString(1) : "";
		}
	}

	private void execute(DataSource dataSource, String sql) throws SQLException {
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}

	/**
	 * Applies every migration before v014, the older of the two that drop the stats view before
	 * recreating it.
	 */
	private static class UpToV013DatabaseCreator extends DatabaseCreator {

		UpToV013DatabaseCreator(DataSource dataSource) {
			super(dataSource, MySqlStorageProvider.class);
		}

		@Override
		protected Stream<SqlMigration> getMigrations() {
			return super.getMigrations().filter(migration -> migration.getFileName().compareTo("v014") < 0);
		}
	}
}
