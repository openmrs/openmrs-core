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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.hibernate.Session;
import org.openmrs.api.db.DAOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

/**
 * Utility class that provides database related methods
 *
 * @since 1.6
 */
public class DatabaseUtil {

	private static final Pattern FIRST_TOKEN = Pattern.compile("\\A\\s*([a-z]+)");

	private static final Pattern LOAD_DATA = Pattern.compile("\\bload\\s+data\\b");

	private static final Pattern INTO_OUTFILE = Pattern.compile("\\binto\\s+outfile\\b");

	private static final Pattern INTO_DUMPFILE = Pattern.compile("\\binto\\s+dumpfile\\b");

	private static final Pattern LOAD_FILE = Pattern.compile("\\bload_file\\s*\\(");

	/**
	 * File and server-side functions that run as ordinary reads, which a read-only transaction does not
	 * stop. The call form is matched so a column of the same name stays readable.
	 */
	private static final Pattern SERVER_SIDE_FUNCTIONS = Pattern
	        .compile("\\b(lo_(import|export|unlink)|pg_(read_file|read_file_text|read_binary_file|stat_file|ls_dir"
	                + "|reload_conf|rotate_logfile|terminate_backend|cancel_backend|advisory_\\w+|stat_reset\\w*"
	                + "|stat_clear_snapshot|create_restore_point|switch_wal|switch_xlog|start_backup|backup_start)"
	                + "|file_read|csvread|csvwrite)\\s*\\(");

	/**
	 * Leading commands that are not reads. The read-only transaction already refuses the writes among
	 * these; listing them also fails fast for the {@link #executeSQL} callers that run without a
	 * transaction, and refuses the privilege, session and transaction-control commands it cannot stop.
	 */
	private static final Set<String> FORBIDDEN_LEADING_COMMANDS = Set.of(
	    // data and schema writes
	    "insert", "update", "delete", "replace", "merge", "truncate", "create", "alter", "drop", "rename",
	    // privilege, session and server state
	    "grant", "revoke", "set", "lock", "unlock", "flush", "reset", "kill", "shutdown", "vacuum", "reindex", "cluster",
	    "analyze",
	    // procedural, file and transaction control
	    "call", "do", "use", "handler", "load", "copy", "begin", "start", "commit", "rollback", "savepoint", "release",
	    "prepare", "execute", "deallocate", "delimiter");

	private DatabaseUtil() {
	}

	private static final String MYSQL_DRIVER = "com.mysql.cj.jdbc.Driver";

	private static final String MYSQL_LEGACY_DRIVER = "com.mysql.jdbc.Driver";

	private static final String MARIADB_DRIVER = "org.mariadb.jdbc.Driver";

	private static final String POSTGRESQL_DRIVER = "org.postgresql.Driver";

	private static final String H2_DRIVER = "org.h2.Driver";

	private static final String HSQLDB_DRIVER = "org.hsqldb.jdbcDriver";

	private static final String ORACLE_DRIVER = "oracle.jdbc.driver.OracleDriver";

	private static final String JTDS_DRIVER = "net.sourceforge.jtds.jdbc.Driver";

	private static final String SQLSERVER_DRIVER = "com.microsoft.jdbc.sqlserver.SQLServerDriver";

	private static final Set<String> ALLOWED_JDBC_DRIVERS = Set.of(MYSQL_DRIVER, MYSQL_LEGACY_DRIVER, MARIADB_DRIVER,
	    POSTGRESQL_DRIVER, H2_DRIVER, HSQLDB_DRIVER, ORACLE_DRIVER, SQLSERVER_DRIVER, JTDS_DRIVER);

	private static final Logger log = LoggerFactory.getLogger(DatabaseUtil.class);

	public static final String ORDER_ENTRY_UPGRADE_SETTINGS_FILENAME = "order_entry_upgrade_settings.txt";

	/**
	 * Executes the passed SQL query, enforcing select only if that parameter is set Load the jdbc
	 * driver class for the database which is specified by the connectionUrl and connectionDriver
	 * parameters <br>
	 * <br>
	 * This is only needed when loading up a jdbc connection manually for the first time. This is not
	 * needed by most users and development practices with the openmrs API.
	 *
	 * @param connectionUrl the connection url for the database, such as
	 *            "jdbc:mysql://localhost:3306/..."
	 * @param connectionDriver the database driver class name, such as "com.mysql.cj.jdbc.Driver"
	 * @throws ClassNotFoundException
	 */
	public static String loadDatabaseDriver(String connectionUrl, String connectionDriver) throws ClassNotFoundException {
		if (StringUtils.hasText(connectionDriver)) {
			if (!ALLOWED_JDBC_DRIVERS.contains(connectionDriver)) {
				log.error("Attempted to load an unauthorized database driver: {}", connectionDriver);
				throw new IllegalArgumentException("Database driver '" + connectionDriver + "' is not an allowed driver.");
			}
			Class.forName(connectionDriver);
			log.debug("set user defined Database driver class: " + connectionDriver);
		} else {
			if (connectionUrl.contains("jdbc:mysql")) {
				Class.forName(MYSQL_DRIVER);
				connectionDriver = MYSQL_DRIVER;
			} else if (connectionUrl.contains("jdbc:mariadb")) {
				Class.forName(MARIADB_DRIVER);
				connectionDriver = MARIADB_DRIVER;
			} else if (connectionUrl.contains("jdbc:hsqldb")) {
				Class.forName(HSQLDB_DRIVER);
				connectionDriver = HSQLDB_DRIVER;
			} else if (connectionUrl.contains("jdbc:postgresql")) {
				Class.forName(POSTGRESQL_DRIVER);
				connectionDriver = POSTGRESQL_DRIVER;
			} else if (connectionUrl.contains("jdbc:oracle")) {
				Class.forName(ORACLE_DRIVER);
				connectionDriver = ORACLE_DRIVER;
			} else if (connectionUrl.contains("jdbc:jtds")) {
				Class.forName(JTDS_DRIVER);
				connectionDriver = JTDS_DRIVER;
			} else if (connectionUrl.contains("sqlserver")) {
				Class.forName(SQLSERVER_DRIVER);
				connectionDriver = SQLSERVER_DRIVER;
			} else if (connectionUrl.contains("jdbc:h2")) {
				Class.forName(H2_DRIVER);
				connectionDriver = H2_DRIVER;
			}
		}
		log.info("Set database driver class as " + connectionDriver);
		return connectionDriver;
	}

	/**
	 * Executes the passed SQL query, enforcing select only if that parameter is set for given Session
	 */
	public static List<List<Object>> executeSQL(Session session, String sql, boolean selectOnly) throws DAOException {
		if (sql == null) {
			throw new DAOException("executeSQL.error.nullQuery", new Object[0]);
		}
		sql = sql.trim();
		if (selectOnly) {
			validateReadOnlyQuery(sql);
		}

		final List<List<Object>> result = new ArrayList<>();
		final String query = sql;

		session.doWork(conn -> populateResultsFromSQLQuery(conn, query, result));

		return result;
	}

	/**
	 * Executes the passed SQL query, enforcing select only if that parameter is set for given
	 * Connection
	 */
	public static List<List<Object>> executeSQL(Connection conn, String sql, boolean selectOnly) throws DAOException {
		if (sql == null) {
			throw new DAOException("executeSQL.error.nullQuery", new Object[0]);
		}
		sql = sql.trim();
		if (selectOnly) {
			validateReadOnlyQuery(sql);
		}
		List<List<Object>> result = new ArrayList<>();
		populateResultsFromSQLQuery(conn, sql, result);
		return result;
	}

	/**
	 * A supplementary guard run before a {@code selectOnly} statement executes. The read-only
	 * transaction opened by {@link org.openmrs.api.AdministrationService#executeSQL(String, boolean)}
	 * is what actually prevents writes; this only adds the checks that transaction cannot make on its
	 * own - more than one statement (an embedded {@code COMMIT} could end it), a leading command that
	 * is not a read, and the file and server-side functions that run as ordinary reads - which also
	 * guards the {@link #executeSQL} callers that run without such a transaction.
	 *
	 * @param sql the statement to validate
	 * @throws DAOException when the statement cannot be shown to be read-only
	 */
	static void validateReadOnlyQuery(String sql) {
		if (sql == null) {
			throw new DAOException("executeSQL.error.nullQuery", new Object[0]);
		}

		ScanResult scan = scanCode(sql);
		// the scan could not unambiguously see the whole statement: an unterminated string or comment, or a
		// nested block comment (PostgreSQL nests them, MySQL does not); fail closed rather than guess
		if (scan.unterminated || scan.nestedComment) {
			throw new DAOException("executeSQL.error.unresolvedSyntax", new Object[0]);
		}
		// '#' is a line comment on MySQL but an operator on PostgreSQL; fail closed rather than guess which,
		// so it cannot hide part of the statement from the checks below
		if (scan.hashOutsideString) {
			throw new DAOException("executeSQL.error.unresolvedSyntax", new Object[0]);
		}
		if (scan.multipleStatements) {
			throw new DAOException("executeSQL.error.multipleStatements", new Object[0]);
		}

		String code = scan.codeView.trim().toLowerCase(Locale.ROOT);
		if (code.isEmpty()) {
			throw new DAOException("executeSQL.error.notReadOnly", new Object[0]);
		}

		Matcher firstToken = FIRST_TOKEN.matcher(code);
		if (firstToken.find() && FORBIDDEN_LEADING_COMMANDS.contains(firstToken.group(1))) {
			throw new DAOException("executeSQL.error.notReadOnly", new Object[0]);
		}

		if (containsForbiddenFunction(code)) {
			throw new DAOException("executeSQL.error.forbiddenFunction", new Object[0]);
		}
	}

	/**
	 * One pass that blanks string literals and comments so the leading command and forbidden patterns
	 * are checked against code only. String literals use the SQL-standard doubled-quote escape and
	 * treat a backslash as ordinary, so a MySQL backslash-escaped quote at worst ends a literal early
	 * and makes the statement look like a list, which is rejected rather than run.
	 */
	private static ScanResult scanCode(String sql) {
		StringBuilder codeView = new StringBuilder(sql.length());
		boolean inSingle = false;
		boolean inDouble = false;
		boolean inBacktick = false;
		boolean inLineComment = false;
		boolean inBlockComment = false;
		boolean hashOutsideString = false;
		boolean nestedComment = false;
		int firstSeparator = -1;

		for (int i = 0; i < sql.length(); i++) {
			char c = sql.charAt(i);
			char next = i + 1 < sql.length() ? sql.charAt(i + 1) : '\0';

			if (inLineComment) {
				if (c == '\n' || c == '\r') {
					inLineComment = false;
					codeView.append(c);
				} else {
					codeView.append(' ');
				}
				continue;
			}
			if (inBlockComment) {
				if (c == '*' && next == '/') {
					inBlockComment = false;
					codeView.append("  ");
					i++;
				} else {
					// a '/*' inside a block comment nests on PostgreSQL but not MySQL, so where the comment
					// ends is ambiguous; flag it so the statement is rejected rather than mis-tokenized
					if (c == '/' && next == '*') {
						nestedComment = true;
					}
					codeView.append(' ');
				}
				continue;
			}
			if (inSingle || inDouble || inBacktick) {
				codeView.append(' ');
				char quote = inSingle ? '\'' : inDouble ? '"' : '`';
				if (c == quote) {
					if (next == quote) {
						codeView.append(' ');
						i++;
					} else {
						inSingle = false;
						inDouble = false;
						inBacktick = false;
					}
				}
				continue;
			}

			if (c == '\'') {
				inSingle = true;
				codeView.append(' ');
			} else if (c == '"') {
				inDouble = true;
				codeView.append(' ');
			} else if (c == '`') {
				inBacktick = true;
				codeView.append(' ');
			} else if (c == '-' && next == '-') {
				inLineComment = true;
				codeView.append("  ");
				i++;
			} else if (c == '/' && next == '*') {
				inBlockComment = true;
				codeView.append("  ");
				i++;
			} else if (c == '#') {
				hashOutsideString = true;
				codeView.append(c);
			} else if (c == ';') {
				if (firstSeparator < 0) {
					firstSeparator = codeView.length();
				}
				codeView.append(' ');
			} else {
				codeView.append(c);
			}
		}

		ScanResult result = new ScanResult();
		result.codeView = codeView.toString();
		result.unterminated = inSingle || inDouble || inBacktick || inBlockComment;
		result.hashOutsideString = hashOutsideString;
		result.nestedComment = nestedComment;
		result.multipleStatements = firstSeparator >= 0 && StringUtils.hasText(result.codeView.substring(firstSeparator));
		return result;
	}

	/** The file and server-side functions that run as ordinary reads a read-only transaction allows. */
	private static boolean containsForbiddenFunction(String code) {
		return SERVER_SIDE_FUNCTIONS.matcher(code).find() || LOAD_FILE.matcher(code).find() || LOAD_DATA.matcher(code).find()
		        || INTO_OUTFILE.matcher(code).find() || INTO_DUMPFILE.matcher(code).find();
	}

	/** Runs the statement on the connection and fills the results. */
	private static void populateResultsFromSQLQuery(Connection conn, String sql, List<List<Object>> results) {
		PreparedStatement ps = null;
		try {
			ps = conn.prepareStatement(sql);
			if (ps.execute()) {
				ResultSet resultSet = ps.getResultSet();

				ResultSetMetaData rmd = resultSet.getMetaData();
				int columnCount = rmd.getColumnCount();

				while (resultSet.next()) {
					List<Object> rowObjects = new ArrayList<>();
					for (int x = 1; x <= columnCount; x++) {
						rowObjects.add(resultSet.getObject(x));
					}
					results.add(rowObjects);
				}
			} else {
				List<Object> row = new ArrayList<>();
				row.add(ps.getUpdateCount());
				results.add(row);
			}
		} catch (Exception e) {
			log.debug("Error while running sql: " + sql, e);
			throw new DAOException("Error while running sql: " + sql + " . Message: " + e.getMessage(), e);
		} finally {
			if (ps != null) {
				try {
					ps.close();
				} catch (SQLException e) {
					log.error("Error generated while closing statement", e);
				}
			}
		}
	}

	/**
	 * Gets all unique values excluding nulls in the specified column and table
	 *
	 * @param columnName the column
	 * @param tableName the table
	 * @param connection
	 * @return set of unique values
	 * @throws Exception
	 */
	public static <T> Set<T> getUniqueNonNullColumnValues(String columnName, String tableName, Class<T> type,
	        Connection connection) throws Exception {
		Set<T> uniqueValues = new HashSet<>();
		final String alias = "unique_values";
		String select = "SELECT DISTINCT " + columnName + " AS " + alias + " FROM " + tableName + " WHERE " + columnName
		        + " IS NOT NULL";
		List<List<Object>> rows = DatabaseUtil.executeSQL(connection, select, true);
		for (List<Object> row : rows) {
			//There can only be one column since we are selecting one
			uniqueValues.add((T) row.get(0));
		}

		return uniqueValues;
	}

	/**
	 * The handful of structural facts {@link #scanCode} reports from its single pass.
	 */
	private static final class ScanResult {

		private String codeView;

		private boolean multipleStatements;

		private boolean hashOutsideString;

		private boolean nestedComment;

		private boolean unterminated;
	}
}
