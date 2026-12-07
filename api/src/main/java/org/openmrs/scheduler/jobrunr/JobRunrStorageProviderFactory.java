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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.apache.commons.io.IOUtils;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.StorageProviderUtils.DatabaseOptions;
import org.jobrunr.storage.sql.common.DatabaseCreator;
import org.jobrunr.storage.sql.common.SqlStorageProviderFactory;
import org.jobrunr.storage.sql.common.migrations.SqlMigration;
import org.jobrunr.storage.sql.mysql.MySqlStorageProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates JobRunr's {@link StorageProvider}, with the one schema migration JobRunr cannot run on
 * older MySQL replaced by a variant that can.
 * <p>
 * JobRunr's v014 recreates the jobrunr_jobs_stats view selecting from a derived table, which MySQL
 * only allows in a view since 5.7.7. On older servers the migration is replaced with a variant that
 * keeps the view of v010, and that view is replaced with JobRunr's own as soon as the database runs
 * on a version that supports it.
 *
 * @since 2.9.0
 * @see <a href="https://openmrs.atlassian.net/browse/TRUNK-6778">TRUNK-6778</a>
 */
class JobRunrStorageProviderFactory {

	private static final Logger log = LoggerFactory.getLogger(JobRunrStorageProviderFactory.class);

	private static final String MYSQL_JDBC_URL_PREFIX = "jdbc:mysql";

	/** MySQL 5.7.7, encoded the way {@link #mySqlVersion} reports a version. */
	private static final int DERIVED_TABLES_IN_VIEWS_SINCE = 50707;

	private static final Pattern VERSION = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)");

	private static final Pattern CREATE_VIEW = Pattern.compile("^create\\s+view\\s+", Pattern.CASE_INSENSITIVE);

	private static final String JOB_STATS_VIEW = "jobrunr_jobs_stats";

	/** JobRunr identifies an applied migration by this file name, so its substitute must share it. */
	private static final String JOB_STATS_MIGRATION = "v014__improve_job_stats.sql";

	private static final String MYSQL_56_JOB_STATS_MIGRATION = "/org/openmrs/scheduler/jobrunr/mysql56/"
	        + JOB_STATS_MIGRATION;

	private static final String JOBRUNR_JOB_STATS_MIGRATION = "/org/jobrunr/storage/sql/mysql/migrations/"
	        + JOB_STATS_MIGRATION;

	/** The derived table of JobRunr's view, by which information_schema tells the two views apart. */
	private static final String DERIVED_TABLE = "job_stat_results";

	private JobRunrStorageProviderFactory() {
	}

	static StorageProvider create(DataSource dataSource) {
		int mySqlVersion = mySqlVersion(dataSource);

		if (mySqlVersion > 0 && mySqlVersion < DERIVED_TABLES_IN_VIEWS_SINCE) {
			new MySql56DatabaseCreator(dataSource).runMigrations();
			return new MySqlStorageProvider(dataSource, null, DatabaseOptions.SKIP_CREATE);
		}

		StorageProvider storageProvider = SqlStorageProviderFactory.using(dataSource);
		if (mySqlVersion >= DERIVED_TABLES_IN_VIEWS_SINCE) {
			replaceMySql56JobStatsView(dataSource);
		}
		return storageProvider;
	}

	/**
	 * MariaDB reached over a MySQL JDBC URL reports itself as 5.5.5, which lands on the MySQL 5.6
	 * variant of the migration. That variant runs on every version, so it is a safe answer.
	 *
	 * @return the MySQL server version as major * 10000 + minor * 100 + patch, or 0 if the database is
	 *         not MySQL or does not report a version this understands
	 */
	private static int mySqlVersion(DataSource dataSource) {
		try (Connection connection = dataSource.getConnection()) {
			DatabaseMetaData metaData = connection.getMetaData();
			if (metaData.getURL() == null || !metaData.getURL().startsWith(MYSQL_JDBC_URL_PREFIX)) {
				return 0;
			}

			String version = metaData.getDatabaseProductVersion();
			Matcher matcher = VERSION.matcher(version);
			if (!matcher.find()) {
				log.warn("Could not read the version of MySQL out of '{}', assuming it runs JobRunr's own "
				        + "schema migrations", version);
				return 0;
			}
			return Integer.parseInt(matcher.group(1)) * 10000 + Integer.parseInt(matcher.group(2)) * 100
			        + Integer.parseInt(matcher.group(3));
		}
		catch (SQLException e) {
			throw new IllegalStateException("Failed to read the version of the database", e);
		}
	}

	/**
	 * Puts JobRunr's own stats view back in a database migrated by {@link MySql56DatabaseCreator} and
	 * since moved to MySQL 5.7.7 or later. Failing to do so costs no more than the slower view, so it
	 * does not fail startup, and the next one tries again.
	 */
	private static void replaceMySql56JobStatsView(DataSource dataSource) {
		try (Connection connection = dataSource.getConnection()) {
			if (!needsJobRunrJobStatsView(connection)) {
				return;
			}

			log.info("Replacing the {} view with the one JobRunr ships", JOB_STATS_VIEW);
			try (Statement createView = connection.createStatement()) {
				createView.execute(createJobStatsViewStatement());
			}
		}
		catch (IOException | SQLException e) {
			log.warn("Failed to replace the {} view with the one JobRunr ships. JobRunr keeps working with the "
			        + "view it finds.", JOB_STATS_VIEW, e);
		}
	}

	private static boolean needsJobRunrJobStatsView(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement("select view_definition from "
		        + "information_schema.views where table_schema = database() and table_name = ?")) {
			statement.setString(1, JOB_STATS_VIEW);
			try (ResultSet resultSet = statement.executeQuery()) {
				// gone, which a failed replacement or a hand-dropped view leaves behind
				if (!resultSet.next()) {
					return true;
				}
				// empty for a user without the SHOW VIEW privilege, in which case the view is left alone
				String definition = resultSet.getString(1);
				return definition != null && !definition.isEmpty() && !definition.contains(DERIVED_TABLE);
			}
		}
	}

	/**
	 * The statement of JobRunr's v014 that creates the stats view, taken from JobRunr itself so that the
	 * view is exactly the one it ships, but as CREATE OR REPLACE: dropping the view first would leave
	 * the database without one if creating it then failed. JobRunr's index statements are left out as
	 * the MySQL 5.6 variant of the migration has run them already.
	 */
	private static String createJobStatsViewStatement() throws IOException {
		for (String statement : readResource(JOBRUNR_JOB_STATS_MIGRATION).split(";")) {
			Matcher matcher = CREATE_VIEW.matcher(statement.trim());
			if (matcher.find()) {
				return matcher.replaceFirst("CREATE OR REPLACE VIEW ");
			}
		}
		throw new IOException("Could not find the statement creating the " + JOB_STATS_VIEW + " view in "
		        + JOBRUNR_JOB_STATS_MIGRATION);
	}

	private static String readResource(String resource) throws IOException {
		try (InputStream stream = JobRunrStorageProviderFactory.class.getResourceAsStream(resource)) {
			if (stream == null) {
				throw new IOException("Could not find " + resource + " on the classpath");
			}
			return IOUtils.toString(stream, StandardCharsets.UTF_8);
		}
	}

	/**
	 * Runs JobRunr's MySQL migrations with the MySQL 5.6 variant of v014 in place of JobRunr's own.
	 */
	static class MySql56DatabaseCreator extends DatabaseCreator {

		MySql56DatabaseCreator(DataSource dataSource) {
			super(dataSource, MySqlStorageProvider.class);
		}

		@Override
		protected Stream<SqlMigration> getMigrations() {
			return super.getMigrations().map(migration -> JOB_STATS_MIGRATION.equals(migration.getFileName())
			        ? new MySql56JobStatsMigration()
			        : migration);
		}
	}

	private static class MySql56JobStatsMigration implements SqlMigration {

		@Override
		public String getFileName() {
			return JOB_STATS_MIGRATION;
		}

		@Override
		public String getMigrationSql() throws IOException {
			return readResource(MYSQL_56_JOB_STATS_MIGRATION);
		}

		@Override
		public String toString() {
			return MYSQL_56_JOB_STATS_MIGRATION;
		}
	}
}
