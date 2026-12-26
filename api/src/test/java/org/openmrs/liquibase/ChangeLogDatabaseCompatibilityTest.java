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

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import liquibase.changelog.ChangeLogParameters;
import liquibase.changelog.ChangeSet;
import liquibase.changelog.DatabaseChangeLog;
import liquibase.changelog.filter.DbmsChangeSetFilter;
import liquibase.database.Database;
import liquibase.database.core.MariaDBDatabase;
import liquibase.database.core.MySQLDatabase;
import liquibase.parser.ChangeLogParser;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.resource.ClassLoaderResourceAccessor;
import liquibase.resource.ResourceAccessor;
import liquibase.sql.Sql;
import liquibase.sql.visitor.SqlVisitor;
import liquibase.sqlgenerator.SqlGeneratorFactory;
import liquibase.statement.SqlStatement;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ChangeLogDatabaseCompatibilityTest {

	private static final String CHANGELOG = "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.1.x.xml";

	@Test
	public void shouldSelectMariaDbChangesetsAndGenerateUuidSqlForMysqlDatabases() throws Exception {
		assertChangeSetsAndUuidSql(new MariaDBDatabase());
		assertChangeSetsAndUuidSql(new MySQLDatabase());
	}

	private void assertChangeSetsAndUuidSql(Database database) throws Exception {
		DatabaseChangeLog changeLog = parseChangeLog(database);

		ChangeSet mysqlSpecificChangeSet = findChangeSet(changeLog, "201609171146-2.1");
		assertTrue(new DbmsChangeSetFilter(database).accepts(mysqlSpecificChangeSet).isAccepted(),
		    database.getShortName() + " should select the mysql,mariadb changeset");

		ChangeSet uuidChangeSet = findChangeSet(changeLog, "201610042145-2.1");
		SqlStatement[] statements = uuidChangeSet.getChanges().get(0).generateStatements(database);
		Sql[] sql = SqlGeneratorFactory.getInstance().generateSql(statements, database);
		String generatedSql = Arrays.stream(sql).map(Sql::toSql).reduce("", String::concat);

		List<SqlVisitor> applicableVisitors = uuidChangeSet.getSqlVisitors().stream()
		        .filter(visitor -> visitor.getApplicableDbms().contains(database.getShortName())).toList();
		assertFalse(applicableVisitors.isEmpty(),
		    database.getShortName() + " should use the mysql,mariadb UUID SQL visitor");

		for (SqlVisitor visitor : applicableVisitors) {
			generatedSql = visitor.modifySql(generatedSql, database);
		}

		assertTrue(generatedSql.contains("UUID()"),
		    database.getShortName() + " should generate UUID() in the UUID update SQL");
	}

	private DatabaseChangeLog parseChangeLog(Database database) throws Exception {
		try (ResourceAccessor resourceAccessor = new ClassLoaderResourceAccessor(getClass().getClassLoader())) {
			ChangeLogParser parser = ChangeLogParserFactory.getInstance().getParser(CHANGELOG, resourceAccessor);
			return parser.parse(CHANGELOG, new ChangeLogParameters(database), resourceAccessor);
		}
	}

	private ChangeSet findChangeSet(DatabaseChangeLog changeLog, String id) {
		return changeLog.getChangeSets().stream().filter(changeSet -> id.equals(changeSet.getId())).findFirst()
		        .orElseThrow(() -> new AssertionError("Missing changeset " + id));
	}
}
