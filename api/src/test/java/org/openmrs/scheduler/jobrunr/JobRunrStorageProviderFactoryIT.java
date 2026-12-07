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

import javax.sql.DataSource;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.jobrunr.JobRunrException;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.scheduler.jobrunr.JobRunrStorageProviderFactory.MySql56DatabaseCreator;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs JobRunr's schema migrations against the oldest MySQL OpenMRS supports, where JobRunr's own
 * v014 cannot run, and against one where it can.
 *
 * @see <a href="https://openmrs.atlassian.net/browse/TRUNK-6778">TRUNK-6778</a>
 */
@Testcontainers(disabledWithoutDocker = true)
public class JobRunrStorageProviderFactoryIT {

	/** The last MySQL 5.6 release, which cannot create a view selecting from a derived table. */
	@Container
	private static final MySQLContainer<?> MYSQL_5_6 = mySql("mysql:5.6.51");

	/** The MySQL the rest of the test suite runs on, new enough for JobRunr's own migrations. */
	@Container
	private static final MySQLContainer<?> MYSQL_5_7 = mySql("mysql:5.7.39");

	private static final String[] DROP_JOBRUNR_OBJECTS = { "drop view if exists jobrunr_jobs_stats",
	        "drop table if exists jobrunr_jobs", "drop table if exists jobrunr_recurring_jobs",
	        "drop table if exists jobrunr_backgroundjobservers", "drop table if exists jobrunr_metadata",
	        "drop table if exists jobrunr_migrations" };

	private static MySQLContainer<?> mySql(String image) {
		return new MySQLContainer<>(image).withUsername("test").withPassword("test").withDatabaseName("test");
	}

	@BeforeEach
	public void dropJobRunrObjects() throws SQLException {
		for (MySQLContainer<?> container : new MySQLContainer<?>[] { MYSQL_5_6, MYSQL_5_7 }) {
			for (String drop : DROP_JOBRUNR_OBJECTS) {
				execute(dataSource(container), drop);
			}
		}
	}

	@Test
	public void shouldRunTheMigrationsOnMySqlWithoutDerivedTablesInViews() throws SQLException {
		DataSource dataSource = dataSource(MYSQL_5_6);

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertFalse(jobStatsViewDefinition(dataSource).contains("job_stat_results"));
		assertTrue(appliedMigrations(dataSource).contains("v014__improve_job_stats.sql"));
	}

	/**
	 * JobRunr's v014 drops the stats view before it fails to create the new one, and MySQL commits that
	 * drop, so the next startup has to cope with the view being gone.
	 */
	@Test
	public void shouldRunTheMigrationsAfterAStartupFailedOnJobRunrsOwnMigration() throws SQLException {
		DataSource dataSource = dataSource(MYSQL_5_6);
		assertThrows(JobRunrException.class, () -> SqlStorageProviderFactory.using(dataSource));

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}
	}

	@Test
	public void shouldRunJobRunrsOwnMigrationsOnMySqlWithDerivedTablesInViews() throws SQLException {
		DataSource dataSource = dataSource(MYSQL_5_7);

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertTrue(jobStatsViewDefinition(dataSource).contains("job_stat_results"));
	}

	@Test
	public void shouldReplaceTheMySql56ViewOnceTheDatabaseSupportsDerivedTablesInViews() throws SQLException {
		DataSource dataSource = dataSource(MYSQL_5_7);
		new MySql56DatabaseCreator(dataSource).runMigrations();
		assertFalse(jobStatsViewDefinition(dataSource).contains("job_stat_results"));

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertTrue(jobStatsViewDefinition(dataSource).contains("job_stat_results"));
	}

	/**
	 * The stats view is created by a migration JobRunr records as applied, so nothing recreates it once
	 * it is gone - which is what a replacement that failed halfway through would leave behind.
	 */
	@Test
	public void shouldCreateTheJobStatsViewWhenItIsMissing() throws SQLException {
		DataSource dataSource = dataSource(MYSQL_5_7);
		JobRunrStorageProviderFactory.create(dataSource).close();
		execute(dataSource, "drop view jobrunr_jobs_stats");

		try (StorageProvider storageProvider = JobRunrStorageProviderFactory.create(dataSource)) {
			assertEquals(0L, storageProvider.getJobStats().getTotal().longValue());
		}

		assertTrue(jobStatsViewDefinition(dataSource).contains("job_stat_results"));
	}

	private DataSource dataSource(MySQLContainer<?> container) {
		return new DriverManagerDataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword());
	}

	private String jobStatsViewDefinition(DataSource dataSource) throws SQLException {
		return queryForString(dataSource, "select view_definition from information_schema.views "
		        + "where table_schema = database() and table_name = 'jobrunr_jobs_stats'");
	}

	private String appliedMigrations(DataSource dataSource) throws SQLException {
		return queryForString(dataSource, "select group_concat(script) from jobrunr_migrations");
	}

	private String queryForString(DataSource dataSource, String sql) throws SQLException {
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement();
		        ResultSet resultSet = statement.executeQuery(sql)) {
			return resultSet.next() && resultSet.getString(1) != null ? resultSet.getString(1) : "";
		}
	}

	private void execute(DataSource dataSource, String sql) throws SQLException {
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.execute(sql);
		}
	}
}
