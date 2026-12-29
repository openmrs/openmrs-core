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
import org.openmrs.test.Containers;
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
 * Upgrades the 1.9.x snapshot through 2.1.x on MariaDB and verifies that existing cohort members
 * receive distinct UUIDs and an auto-incrementing primary key.
 */
public class MariaDbChangeSetCompatibilityIT {

	private static final List<String> CHANGELOGS = Collections
	        .unmodifiableList(Arrays.asList("org/openmrs/liquibase/snapshots/schema-only/liquibase-schema-only-1.9.x.xml",
	            "org/openmrs/liquibase/snapshots/core-data/liquibase-core-data-1.9.x.xml",
	            "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.0.x.xml",
	            "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.1.x.xml"));

	private static MariaDBContainer<?> mariadb;

	@BeforeAll
	static void startContainer() {
		mariadb = Containers.newMariaDBContainer().withReuse(false);
		mariadb.start();
	}

	@AfterAll
	static void stopContainer() {
		if (mariadb != null) {
			mariadb.stop();
		}
	}

	@Test
	public void cohortMember_shouldHaveAutoIncrementingPrimaryKeyAndDistinctUuidsAfterMariaDbUpgrade() throws Exception {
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
				if (changelog.contains("core-data")) {
					try (Statement stmt = conn.createStatement()) {
						stmt.execute("INSERT INTO patient (patient_id, creator, date_created) VALUES (1, 1, NOW())");
						stmt.execute(
						    "INSERT INTO cohort (name, creator, date_created) VALUES ('A', 1, NOW()), ('B', 1, NOW())");
						stmt.execute("INSERT INTO cohort_member (cohort_id, patient_id) SELECT cohort_id, 1 FROM cohort");
					}
				}
				liquibaseDb.getConnection().commit();
			}
		}

		try (Connection conn = DriverManager.getConnection(mariadb.getJdbcUrl(), mariadb.getUsername(),
		    mariadb.getPassword()); Statement stmt = conn.createStatement()) {
			try (ResultSet rs = stmt.executeQuery("SHOW COLUMNS FROM cohort_member WHERE Field = 'cohort_member_id'")) {
				assertTrue(rs.next());
				assertEquals("PRI", rs.getString("Key"));
				assertEquals("auto_increment", rs.getString("Extra"));
			}
			try (ResultSet rs = stmt.executeQuery("SELECT COUNT(DISTINCT uuid) FROM cohort_member WHERE uuid <> ''")) {
				assertTrue(rs.next());
				assertEquals(2, rs.getInt(1));
			}
		}
	}
}
