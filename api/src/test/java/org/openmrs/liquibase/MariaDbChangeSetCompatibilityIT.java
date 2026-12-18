/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.liquibase;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MariaDBContainer;

import liquibase.Contexts;
import liquibase.Liquibase;
import liquibase.database.Database;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test that proves changeset execution on MariaDB via the MariaDB JDBC driver. Runs the
 * 1.9.x snapshot plus updates through 2.1.x on a live container and verifies that
 * {@code cohort_member} has a primary key — a check that fails on master (where those changesets
 * carry {@code dbms="mysql"} and are skipped by the MariaDB driver) and passes after the fix
 * ({@code dbms="mysql,mariadb"}).
 */
public class MariaDbChangeSetCompatibilityIT {

	private static final List<String> CHANGELOGS = Collections
	        .unmodifiableList(Arrays.asList("org/openmrs/liquibase/snapshots/schema-only/liquibase-schema-only-1.9.x.xml",
	            "org/openmrs/liquibase/snapshots/core-data/liquibase-core-data-1.9.x.xml",
	            "org/openmrs/liquibase/updates/liquibase-update-to-latest-1.9.x.xml",
	            "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.0.x.xml",
	            "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.1.x.xml"));

	private static MariaDBContainer<?> mariadb;

	@BeforeAll
	static void startContainer() {
		mariadb = new MariaDBContainer<>("mariadb:10.11.7").withUsername("test").withPassword("test")
		        .withDatabaseName("openmrs").withUrlParam("autoReconnect", "true")
		        .withUrlParam("sessionVariables", "default_storage_engine=InnoDB").withUrlParam("useUnicode", "true")
		        .withUrlParam("characterEncoding", "UTF-8")
		        .withCommand("mysqld --character-set-server=utf8 --collation-server=utf8_general_ci");
		mariadb.start();
	}

	@AfterAll
	static void stopContainer() {
		if (mariadb != null) {
			mariadb.stop();
		}
	}

	@Test
	public void cohortMember_shouldHavePrimaryKeyAfterRunningChangelogsOnMariaDb() throws Exception {
		Class.forName("org.mariadb.jdbc.Driver");

		try (Connection conn = DriverManager.getConnection(mariadb.getJdbcUrl(), mariadb.getUsername(),
		    mariadb.getPassword())) {
			conn.setAutoCommit(false);
			Database liquibaseDb = DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(conn));
			liquibaseDb.setDatabaseChangeLogTableName("liquibasechangelog");
			liquibaseDb.setDatabaseChangeLogLockTableName("liquibasechangeloglock");

			for (String changelog : CHANGELOGS) {
				new Liquibase(changelog,
				        new ClassLoaderResourceAccessor(MariaDbChangeSetCompatibilityIT.class.getClassLoader()), liquibaseDb)
				        .update(new Contexts("some context"));
				liquibaseDb.getConnection().commit();
			}
		}

		try (Connection conn = DriverManager
		        .getConnection(mariadb.getJdbcUrl(), mariadb.getUsername(), mariadb.getPassword());
		        Statement stmt = conn.createStatement();
		        ResultSet rs = stmt.executeQuery(
		            "SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS" + " WHERE TABLE_SCHEMA = DATABASE()"
		                    + " AND TABLE_NAME = 'cohort_member'" + " AND CONSTRAINT_TYPE = 'PRIMARY KEY'")) {
			assertTrue(rs.next());
			assertEquals(1, rs.getInt(1),
			    "cohort_member must have a primary key; without this fix, dbms='mysql' changesets are"
			            + " skipped by the MariaDB driver so the primary key is never created");
		}
	}
}
