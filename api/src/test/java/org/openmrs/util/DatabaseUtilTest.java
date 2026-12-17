/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.util;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ArgumentsProvider;
import org.junit.jupiter.params.provider.ArgumentsSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openmrs.api.db.DAOException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests for the read-only validation of
 * {@link DatabaseUtil#executeSQL(java.sql.Connection, String, boolean)}, exercising the validator
 * directly with no database involved.
 * <p>
 * The read-only transaction opened on the {@link org.openmrs.api.AdministrationService#executeSQL}
 * path is what actually prevents writes (verified against real engines in
 * {@code AdministrationServiceExecuteSQLReadOnlyIT}); this validator only adds the checks that
 * transaction cannot make on its own, so forms that only the transaction can catch - data-modifying
 * CTEs and EXPLAIN-wrapped writes - are accepted here on purpose.
 */
public class DatabaseUtilTest {

	/**
	 * Statements a select-only call allows: ordinary reads the validator must not get in the way of.
	 */
	static class AllowedReadOnlyQueries implements ArgumentsProvider {

		@Override
		public Stream<? extends Arguments> provideArguments(ExtensionContext context) {
			return Stream.of(Arguments.of("SELECT 1"), Arguments.of("SELECT * FROM person WHERE person_id = 1"),
			    // INTO forms other than the MySQL file ones are ordinary reads
			    Arguments.of("SELECT * FROM t INTO @variable"), Arguments.of("SELECT * FROM other INTO t2"),
			    Arguments.of("WITH c AS (SELECT 1) SELECT * FROM c INTO destination"),
			    Arguments.of("        SELECT DISTINCT a INTO t2 FROM t"), Arguments.of("select nightingale from song"),
			    Arguments.of("  select * from t  "), Arguments.of("((SELECT * FROM t))"),
			    Arguments.of("(SELECT current_patient FROM patient)"),
			    // a ';' or a keyword inside a string or comment is content, not structure
			    Arguments.of("SELECT 'a;b' AS mixed_separator"), Arguments.of("SELECT \"quoted;value\" AS mixed_separator"),
			    Arguments.of("SELECT 'it''s ok'"), Arguments.of("SELECT \"it\"\"s ok\""),
			    Arguments.of("SELECT 'load_file(' FROM t"), Arguments.of("SELECT 'lo_import(' FROM t"),
			    Arguments.of("SELECT 'pg_read_file(' FROM t"), Arguments.of("SELECT 'i\"; DELETE FROM anything' AS _"),
			    Arguments.of("SELECT 1 /* please do not delete me */"), Arguments.of("SELECT 'x' --x"),
			    // a leading keyword that only shares a prefix with a write command is still a read
			    Arguments.of("SELECT deletions, updated_by FROM t"), Arguments.of("SELECT mydelete, withreturning FROM t"),
			    Arguments.of("SELECT UPDATE_TIMESTAMP FROM t"), Arguments.of("SELECT replace('a','a','b')"),
			    Arguments.of("SELECT truncate(1.5, 0)"), Arguments.of("SELECT `update` FROM t"),
			    // quoted identifiers and dollar-quoted strings are read content
			    Arguments.of("SELECT \"pg_read_file\" FROM t"), Arguments.of("SELECT 'U&\"example\"' FROM t"),
			    Arguments.of("SELECT $$handled by dollar$$ FROM t"), Arguments.of("SELECT gross$total$ FROM t"),
			    Arguments.of("SELECT value_key FROM t WHERE money$unit$ = 1"),
			    Arguments.of("SELECT $$handled$$ AS piece FROM t"),
			    // trailing semicolon, comments, and no space before '*'
			    Arguments.of("SELECT * FROM t;"), Arguments.of("SELECT * FROM t;  "), Arguments.of("SELECT* FROM t"),
			    Arguments.of("SELECT* FROM t ORDER BY actor_id DESC;"), Arguments.of("SELECT 1 -- only\nAND related FROM t"),
			    Arguments.of("WITH c AS (SELECT 1) SELECT /* delete */ * FROM c"),
			    Arguments.of("WITH cte AS (SELECT 1) SELECT * FROM cte"),
			    Arguments.of("WITH cte AS (SELECT replace ('a','a','b')) SELECT * FROM cte"),
			    Arguments.of("WITH cte AS (SELECT replace /*x*/ ('a','a','b')) SELECT * FROM cte"),
			    Arguments.of("WITH total AS (SELECT replace('a','a','b')) SELECT * FROM total"),
			    // read commands the validator leaves alone
			    Arguments.of("VALUES (1, 2, 3)"), Arguments.of("SHOW TABLES"), Arguments.of("TABLE t"),
			    Arguments.of("DESC t"), Arguments.of("DESCRIBE t"), Arguments.of("DESCRIBE   t"),
			    Arguments.of("EXPLAIN SELECT * FROM t"), Arguments.of("EXPLAIN ANALYZE SELECT * FROM t"),
			    Arguments.of("EXPLAIN(ANALYZE, FORMAT JSON) SELECT * FROM t"),
			    Arguments.of("EXPLAIN VERBOSE SELECT * FROM t"));
		}
	}

	/**
	 * Data-modifying forms the validator accepts on purpose: the read-only transaction on the service
	 * path refuses them at run time (proven in {@code AdministrationServiceExecuteSQLReadOnlyIT}), and
	 * trying to recognise them here is the fragile parsing this change removes.
	 */
	static class EnforcedByReadOnlyTransaction implements ArgumentsProvider {

		@Override
		public Stream<? extends Arguments> provideArguments(ExtensionContext context) {
			return Stream.of(
			    // data-modifying common table expressions
			    Arguments.of("WITH c AS (SELECT 1) DELETE FROM t"),
			    Arguments.of("WITH c AS (SELECT 1) INSERT INTO t VALUES (2)"),
			    Arguments.of("WITH c AS (SELECT 1) DELETE FROM t WHERE id IN (SELECT 2)"),
			    // EXPLAIN that would run the explained write on some engines
			    Arguments.of("EXPLAIN DELETE FROM t"), Arguments.of("EXPLAIN UPDATE t SET id = 2"),
			    Arguments.of("EXPLAIN INSERT INTO t VALUES (2)"), Arguments.of("EXPLAIN ANALYZE DELETE FROM t"),
			    Arguments.of("EXPLAIN (ANALYZE) DELETE FROM t"), Arguments.of("EXPLAIN WITH c AS (SELECT 1) DELETE FROM t"),
			    Arguments.of("EXPLAIN ANALYZE WITH c AS (SELECT 1) DELETE FROM t"),
			    // MySQL executable comments run their body; the transaction refuses the write inside
			    Arguments.of("SELECT 1/*!; DELETE FROM t */"), Arguments.of("SELECT 1 /*M!100005 DELETE FROM t */"));
		}
	}

	/** Statements a select-only call rejects before anything runs. */
	static class RejectedQueries implements ArgumentsProvider {

		@Override
		public Stream<? extends Arguments> provideArguments(ExtensionContext context) {
			return Stream.of(
			    // leading write and schema commands
			    Arguments.of("DELETE FROM t"), Arguments.of("delete from t where id = ((select 1))"),
			    Arguments.of("/* x */ DELETE FROM t"), Arguments.of("-- comments\nDELETE FROM t"),
			    Arguments.of("/* junk */    DELETE FROM t"), Arguments.of("INSERT INTO t VALUES (1)"),
			    Arguments.of("UPDATE t SET id = 1"), Arguments.of("CREATE TABLE x (id INT)"),
			    Arguments.of("ALTER TABLE t ADD col INT"), Arguments.of("DROP TABLE t"),
			    Arguments.of("DROP FUNCTION IF EXISTS f"), Arguments.of("RENAME TABLE t TO t2"),
			    Arguments.of("TRUNCATE TABLE t"), Arguments.of("TRUNCATE t"), Arguments.of("REPLACE INTO t VALUES (1)"),
			    Arguments.of("MERGE INTO t USING s ON (1=1) WHEN MATCHED THEN DELETE"),
			    // leading privilege, session, procedural and transaction-control commands
			    Arguments.of("CALL some_procedure()"), Arguments.of("GRANT ALL PRIVILEGES ON *.* TO 'someone'"),
			    Arguments.of("SET autocommit = 0"), Arguments.of("SET @running = 1"),
			    Arguments.of("SET GLOBAL max_connections = 1000"), Arguments.of("LOCK TABLES t READ"),
			    Arguments.of("VACUUM ANALYZE t"), Arguments.of("DELIMITER ;"),
			    // file and server-side functions that run as ordinary reads
			    Arguments.of("SELECT lo_import('/tmp/data.txt')"), Arguments.of("SELECT lo_export(3, '/tmp/data.bin')"),
			    Arguments.of("SELECT lo_unlink(12345)"), Arguments.of("SELECT pg_read_file('PG_VERSION')"),
			    Arguments.of("SELECT pg_read_binary_file('postmaster.pid')"), Arguments.of("SELECT pg_ls_dir('/')"),
			    Arguments.of("SELECT pg_stat_file('PG_VERSION')"), Arguments.of("SELECT pg_reload_conf()"),
			    Arguments.of("SELECT pg_rotate_logfile()"), Arguments.of("SELECT pg_terminate_backend(12345)"),
			    Arguments.of("SELECT pg_cancel_backend(12345)"), Arguments.of("SELECT pg_advisory_lock(998877)"),
			    Arguments.of("SELECT pg_stat_reset()"), Arguments.of("SELECT pg_create_restore_point('x')"),
			    Arguments.of("SELECT pg_switch_wal()"), Arguments.of("SELECT pg_start_backup('base')"),
			    Arguments.of("SELECT file_read('/etc/hosts')"), Arguments.of("SELECT csvwrite('t', '/tmp/data.csv')"),
			    Arguments.of("SELECT LOAD_FILE('/etc/interfaces') FROM t"),
			    Arguments.of("SELECT a, LOAD_FILE('/etc/interfaces') FROM t"),
			    Arguments.of("LOAD DATA INFILE 'x' INTO TABLE t"), Arguments.of("SELECT * FROM t INTO OUTFILE '/tmp/data'"),
			    Arguments.of("SELECT * FROM t INTO DUMPFILE '/tmp/data'"),
			    Arguments.of("SELECT mark INTO OUTFILE '/tmp/data' FROM t"),
			    // more than one statement (an embedded COMMIT could end the read-only transaction)
			    Arguments.of("SELECT 1; DELETE FROM t"), Arguments.of("SELECT 1;  DELETE FROM t"),
			    Arguments.of("SELECT 1;/* both */ SELECT 2"), Arguments.of("SELECT (1; SELECT 2)"),
			    Arguments.of("selection made; no keyword"), Arguments.of("value; starts with another word"),
			    Arguments.of("SELECT*; DELETE FROM t"), Arguments.of("SELECT 1; -- comment\rDELETE FROM t"),
			    // a backslash is an ordinary character, so these look like a statement list and are refused
			    Arguments.of("SELECT 'x\\'; DELETE FROM t; -- tail' AND filler = 1"),
			    Arguments.of("SELECT 'x\\'; --'\n DELETE FROM t --'"),
			    // forbidden function still visible outside the string
			    Arguments.of("SELECT 'x\\' || pg_read_file('PG_VERSION') FROM t -- tail'"),
			    Arguments.of("SELECT 'x' --'\n || pg_read_file('PG_VERSION') --'"),
			    // nothing left after comments are removed
			    Arguments.of("/* only a comment */"), Arguments.of("-- only a comment"),
			    // the scan cannot see the whole statement
			    Arguments.of("/* unmatched SELECT 1"), Arguments.of("SELECT 'unmatched"), Arguments.of("SELECT `unmatched"),
			    // nested block comments are ambiguous across engines (PostgreSQL nests, MySQL does not); a
			    // mis-located comment end could otherwise hide a forbidden function from the check
			    Arguments.of("SELECT 1 /* a /* b */ c */"),
			    Arguments.of("SELECT 'x' /* outer /* inner */ ' */ || pg_read_file('PG_VERSION') -- '"));
		}
	}

	@ParameterizedTest(name = "{0} is read-only")
	@ArgumentsSource(AllowedReadOnlyQueries.class)
	void validateReadOnlyQuery_shouldAllowReadOnlyStatements(String sql) {
		assertDoesNotThrow(() -> DatabaseUtil.validateReadOnlyQuery(sql));
	}

	@ParameterizedTest(name = "{0} is left to the read-only transaction")
	@ArgumentsSource(EnforcedByReadOnlyTransaction.class)
	void validateReadOnlyQuery_shouldLeaveDataModifyingFormsToTheReadOnlyTransaction(String sql) {
		assertDoesNotThrow(() -> DatabaseUtil.validateReadOnlyQuery(sql));
	}

	@ParameterizedTest(name = "{0} is rejected")
	@ArgumentsSource(RejectedQueries.class)
	void validateReadOnlyQuery_shouldRejectStatementsThatAreNotPlainReads(String sql) {
		assertThrows(DAOException.class, () -> DatabaseUtil.validateReadOnlyQuery(sql));
	}

	@ParameterizedTest
	@ValueSource(strings = { "# MySQL style comment\nSELECT 1", "SELECT 1 # MySQL style comment",
	        "SELECT bit '01' # bit '11'" })
	void validateReadOnlyQuery_shouldRejectHashForms(String sql) {
		// '#' is a comment on MySQL but an operator on PostgreSQL; fail closed rather than guess
		assertThrows(DAOException.class, () -> DatabaseUtil.validateReadOnlyQuery(sql));
	}

	@Test
	void validateReadOnlyQuery_shouldAllowTheDashCommentWhitespaceForm() {
		assertDoesNotThrow(() -> DatabaseUtil.validateReadOnlyQuery("SELECT 1 -- only\nAND related FROM t"));
	}

	@Test
	void validateReadOnlyQuery_shouldRejectNull() {
		assertThrows(DAOException.class, () -> DatabaseUtil.validateReadOnlyQuery(null));
	}

	@Test
	void validateReadOnlyQuery_shouldRejectAnUnterminatedQuotedIdentifier() {
		assertDoesNotThrow(() -> DatabaseUtil.validateReadOnlyQuery("SELECT `update` FROM t"));
		assertThrows(DAOException.class, () -> DatabaseUtil.validateReadOnlyQuery("SELECT `update FROM t"));
	}

	/**
	 * @see DatabaseUtil#executeSQL(java.sql.Connection, String, boolean)
	 */
	@Test
	void executeSQL_withSelectOnlyFalse_shouldKeepExecutingDataRemoval() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit;DB_CLOSE_DELAY=-1", "sa", "");
		        Statement st = conn.createStatement()) {
			st.execute("CREATE TABLE t (id INT)");
			st.execute("INSERT INTO t VALUES (1)");
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit;DB_CLOSE_DELAY=-1", "sa", "")) {
			List<List<Object>> updateCounts = DatabaseUtil.executeSQL(conn, "DELETE FROM t", false);
			assertEquals(1, ((Number) updateCounts.get(0).get(0)).intValue());
		}
	}

	/**
	 * @see DatabaseUtil#executeSQL(java.sql.Connection, String, boolean)
	 */
	@Test
	void executeSQL_withSelectOnlyFalse_shouldKeepExecutingDataAddition() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit2;DB_CLOSE_DELAY=-1", "sa", "");
		        Statement st = conn.createStatement()) {
			st.execute("CREATE TABLE t (id INT)");
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit2;DB_CLOSE_DELAY=-1", "sa", "")) {
			DatabaseUtil.executeSQL(conn, "INSERT INTO t VALUES (1)", false);
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit2;DB_CLOSE_DELAY=-1", "sa", "")) {
			List<List<Object>> rows = DatabaseUtil.executeSQL(conn, "SELECT COUNT(*) FROM t", true);
			assertEquals(1, ((Number) rows.get(0).get(0)).intValue());
		}
	}

	/**
	 * The validator runs when selectOnly is on only. On the other path the engine's own answer decides
	 * the result shape, so a write whose leading keyword hid behind a comment runs and returns its
	 * update count instead of failing as a query.
	 */
	@Test
	void executeSQL_withSelectOnlyFalse_shouldKeepSkippingValidation() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit3;DB_CLOSE_DELAY=-1", "sa", "");
		        Statement st = conn.createStatement()) {
			st.execute("CREATE TABLE t (id INT)");
			st.execute("INSERT INTO t VALUES (7)");
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit3;DB_CLOSE_DELAY=-1", "sa", "")) {
			List<List<Object>> updateCounts = DatabaseUtil.executeSQL(conn, "UPDATE t SET id = 2 WHERE id = 7", false);
			assertEquals(1, ((Number) updateCounts.get(0).get(0)).intValue());
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit3;DB_CLOSE_DELAY=-1", "sa", "")) {
			List<List<Object>> updateCounts = DatabaseUtil.executeSQL(conn, "/* comment */UPDATE t SET id = 3 WHERE id = 2",
			    false);
			assertEquals(1, ((Number) updateCounts.get(0).get(0)).intValue());
		}
	}

	/**
	 * @see DatabaseUtil#executeSQL(java.sql.Connection, String, boolean)
	 */
	@Test
	void executeSQL_withSelectOnly_shouldRejectWritesBeforeExecuting() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit4;DB_CLOSE_DELAY=-1", "sa", "");
		        Statement st = conn.createStatement()) {
			st.execute("CREATE TABLE t (id INT)");
			st.execute("INSERT INTO t VALUES (1)");
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit4;DB_CLOSE_DELAY=-1", "sa", "")) {
			assertThrows(DAOException.class, () -> DatabaseUtil.executeSQL(conn, "TRUNCATE TABLE t", true));
		}

		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit4;DB_CLOSE_DELAY=-1", "sa", "")) {
			List<List<Object>> rows = DatabaseUtil.executeSQL(conn, "SELECT COUNT(*) FROM t", true);
			assertEquals(1, ((Number) rows.get(0).get(0)).intValue(), "nothing was executed");
		}
	}

	/**
	 * @see DatabaseUtil#executeSQL(java.sql.Connection, String, boolean)
	 */
	@Test
	void executeSQL_withSelectOnlyFalse_shouldLetTheDatabaseAnswerInvalidStatements() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:audit5;DB_CLOSE_DELAY=-1", "sa", "")) {
			assertThrows(DAOException.class, () -> DatabaseUtil.executeSQL(conn, "SELECT * FROM missing_table", false),
			    "the statement runs so an engine error reaches the caller as before");
		}
	}
}
