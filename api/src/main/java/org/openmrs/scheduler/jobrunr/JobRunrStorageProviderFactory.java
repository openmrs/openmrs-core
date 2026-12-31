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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;

import org.apache.commons.io.IOUtils;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates JobRunr's {@link StorageProvider}, repairing on the way a MySQL database that a schema
 * migration failing partway left unable to start.
 * <p>
 * JobRunr runs each statement of a migration on its own, and MySQL commits DDL statement by
 * statement, so a migration failing partway - a lost connection, a missing privilege, a crash -
 * leaves its earlier statements in place with the migration unrecorded, and running it again can
 * fail on them. Two such states fail every later startup and are repaired here before JobRunr runs
 * its migrations: an empty jobrunr_jobs table whose v001 never completed, which fails startup with
 * "Table 'jobrunr_jobs' already exists" - the error of the ticket - and a jobrunr_jobs_stats view
 * dropped by a migration that then failed to recreate it (v014 and v016 both drop it first), which
 * fails that migration's own DROP VIEW on every retry.
 * <p>
 * The checks, the repair and JobRunr's own migrations run under one MySQL advisory lock, so a
 * second server starting at the same time waits and re-checks instead of dropping a table the first
 * has just repaired.
 * <p>
 * 2.9.x repairs the same states and also runs MySQL 5.6 variants of v001 and v014. The variants are
 * deliberately not ported: this version does not run on MySQL below 8 (JobRunr's v016 recreates the
 * stats view with a CTE), and the 5.6 stats view a fixed 2.9.x leaves is replaced by JobRunr's own
 * v016 on the upgrade.
 *
 * @since 2.9.0
 * @see <a href="https://openmrs.atlassian.net/browse/TRUNK-6778">TRUNK-6778</a>
 */
class JobRunrStorageProviderFactory {

	private static final Logger log = LoggerFactory.getLogger(JobRunrStorageProviderFactory.class);

	private static final String MYSQL_JDBC_URL_PREFIX = "jdbc:mysql";

	private static final Pattern CREATE_VIEW = Pattern.compile("^create\\s+view\\s+", Pattern.CASE_INSENSITIVE);

	private static final String JOBS_TABLE = "jobrunr_jobs";

	private static final String MIGRATIONS_TABLE = "jobrunr_migrations";

	private static final String METADATA_TABLE = "jobrunr_metadata";

	private static final String JOB_STATS_VIEW = "jobrunr_jobs_stats";

	/** JobRunr identifies an applied migration by its file name. */
	private static final String JOB_TABLE_MIGRATION = "v001__create_job_table.sql";

	/** The newest migration recreating the stats view. MySQL has no variant of it, so it runs there. */
	private static final String JOBRUNR_JOB_STATS_MIGRATION = "/org/jobrunr/storage/sql/common/migrations/"
	        + "v016__alter_jobs_stats_add_awaiting_jobs.sql";

	/**
	 * A MySQL advisory lock serializing the checks, the repair and JobRunr's migrations across servers.
	 */
	private static final String REPAIR_LOCK = "org.openmrs.jobrunr.repair";

	/**
	 * Seconds to wait for another server's repair and migrations before starting without the repair.
	 */
	private static final int REPAIR_LOCK_TIMEOUT_SECONDS = 300;

	private JobRunrStorageProviderFactory() {
	}

	static StorageProvider create(DataSource dataSource) {
		if (!isMySql(dataSource)) {
			return SqlStorageProviderFactory.using(dataSource);
		}

		try (Connection connection = dataSource.getConnection()) {
			if (acquireRepairLock(connection)) {
				try {
					dropLeftoverJobsTable(connection);
					ensureJobStatsView(connection);
					return SqlStorageProviderFactory.using(dataSource);
				} finally {
					releaseRepairLock(connection);
				}
			}
			log.warn("Timed out waiting for the lock serializing JobRunr schema repair across servers. Starting without "
			        + "looking for a schema left by a migration that did not complete.");
		} catch (SQLException e) {
			log.warn("Failed to take the lock serializing JobRunr schema repair across servers. Starting without "
			        + "looking for a schema left by a migration that did not complete.",
			    e);
		}
		return SqlStorageProviderFactory.using(dataSource);
	}

	/**
	 * Takes {@value #REPAIR_LOCK} so that of two servers starting at once against a damaged database,
	 * one repairs and migrates while the other waits and then sees the migrations as recorded, instead
	 * of dropping the table the first has just repaired. Returns false when the wait times out.
	 */
	private static boolean acquireRepairLock(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement("select get_lock(?, ?)")) {
			statement.setString(1, REPAIR_LOCK);
			statement.setInt(2, REPAIR_LOCK_TIMEOUT_SECONDS);
			try (ResultSet resultSet = statement.executeQuery()) {
				return resultSet.next() && resultSet.getInt(1) == 1;
			}
		}
	}

	/**
	 * Released explicitly: a pooled connection keeps its session, and with it the lock, when closed.
	 */
	private static void releaseRepairLock(Connection connection) {
		try (PreparedStatement statement = connection.prepareStatement("select release_lock(?)")) {
			statement.setString(1, REPAIR_LOCK);
			statement.executeQuery().close();
		} catch (SQLException e) {
			log.warn("Failed to release the lock serializing JobRunr schema repair across servers", e);
		}
	}

	private static boolean isMySql(DataSource dataSource) {
		try (Connection connection = dataSource.getConnection()) {
			String url = connection.getMetaData().getURL();
			return url != null && url.startsWith(MYSQL_JDBC_URL_PREFIX);
		} catch (SQLException e) {
			throw new IllegalStateException("Failed to read the JDBC URL of the database", e);
		}
	}

	/**
	 * Drops the {@value #JOBS_TABLE} table a startup that failed on v001 left behind, which blocks
	 * JobRunr's migrations with "Table 'jobrunr_jobs' already exists" - the error of this ticket. Only
	 * an empty table is dropped, which is all a v001 that never completed can leave: JobRunr runs no
	 * job until its schema is there.
	 */
	private static void dropLeftoverJobsTable(Connection connection) {
		try {
			if (!tableExists(connection, JOBS_TABLE) || isMigrationApplied(connection, JOB_TABLE_MIGRATION)
			        || !isJobsTableEmpty(connection)) {
				return;
			}

			log.warn("Dropping the empty {} table left behind by a database migration that did not complete, so "
			        + "that JobRunr can run its migrations again",
			    JOBS_TABLE);
			try (Statement dropTable = connection.createStatement()) {
				dropTable.execute("drop table jobrunr_jobs");
			}
		} catch (SQLException e) {
			log.warn("Failed to look for a {} table left behind by a database migration that did not complete", JOBS_TABLE,
			    e);
		}
	}

	private static boolean tableExists(Connection connection, String table) throws SQLException {
		try (ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(), null, table, null)) {
			return tables.next();
		}
	}

	private static boolean isMigrationApplied(Connection connection, String migration) throws SQLException {
		if (!tableExists(connection, MIGRATIONS_TABLE)) {
			return false;
		}

		try (PreparedStatement statement = connection
		        .prepareStatement("select count(*) from jobrunr_migrations where script = ?")) {
			statement.setString(1, migration);
			try (ResultSet resultSet = statement.executeQuery()) {
				return resultSet.next() && resultSet.getInt(1) > 0;
			}
		}
	}

	private static boolean isJobsTableEmpty(Connection connection) throws SQLException {
		try (Statement statement = connection.createStatement();
		        ResultSet resultSet = statement.executeQuery("select count(*) from jobrunr_jobs")) {
			return resultSet.next() && resultSet.getInt(1) == 0;
		}
	}

	/**
	 * Puts back a {@value #JOB_STATS_VIEW} view that is missing, before JobRunr runs its migrations. A
	 * migration that dropped the view and then failed to recreate it leaves it gone and stays
	 * unrecorded, so it runs again and fails on its own DROP VIEW on every start. The view created is
	 * the one JobRunr ships, so a view that is gone with no migration left to recreate it, such as one
	 * dropped by hand, serves job stats again too. Failing leaves JobRunr to report what it makes of
	 * the database, so it does not fail startup, and the next start tries again.
	 */
	private static void ensureJobStatsView(Connection connection) {
		try {
			// nothing to do before the migrations creating the view and the tables it reads have run
			if (!tableExists(connection, METADATA_TABLE) || viewExists(connection, JOB_STATS_VIEW)) {
				return;
			}

			log.info("Creating the missing {} view as the one JobRunr ships", JOB_STATS_VIEW);
			try (Statement createView = connection.createStatement()) {
				createView.execute(createJobStatsViewStatement());
			}
		} catch (IOException | SQLException e) {
			log.warn("Failed to create the missing {} view. JobRunr's migrations may fail dropping it.", JOB_STATS_VIEW, e);
		}
	}

	private static boolean viewExists(Connection connection, String view) throws SQLException {
		try (ResultSet views = connection.getMetaData().getTables(connection.getCatalog(), null, view,
		    new String[] { "VIEW" })) {
			return views.next();
		}
	}

	/**
	 * The statement of JobRunr's v016 that creates the stats view, taken from JobRunr itself so that
	 * the view is exactly the one it ships, but as CREATE OR REPLACE, so two nodes starting at once do
	 * not fail each other. JobRunr's DROP VIEW is left out: the view is only created when it is gone.
	 */
	private static String createJobStatsViewStatement() throws IOException {
		for (String statement : readResource(JOBRUNR_JOB_STATS_MIGRATION).split(";")) {
			Matcher matcher = CREATE_VIEW.matcher(statement.trim());
			if (matcher.find()) {
				return matcher.replaceFirst("CREATE OR REPLACE VIEW ");
			}
		}
		throw new IOException(
		        "Could not find the statement creating the " + JOB_STATS_VIEW + " view in " + JOBRUNR_JOB_STATS_MIGRATION);
	}

	private static String readResource(String resource) throws IOException {
		try (InputStream stream = JobRunrStorageProviderFactory.class.getResourceAsStream(resource)) {
			if (stream == null) {
				throw new IOException("Could not find " + resource + " on the classpath");
			}
			return IOUtils.toString(stream, StandardCharsets.UTF_8);
		}
	}
}
