/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.scheduler;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.api.context.Context;

import com.mchange.v2.c3p0.ComboPooledDataSource;
import com.mchange.v2.c3p0.DataSources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the connection pool JobRunr's storage provider and ShedLock share, without a Spring
 * context.
 */
public class SchedulerConfigTest {

	private Properties runtimeProperties;

	@BeforeEach
	public void pointTheSchedulerAtAnEmbeddedDatabase() {
		runtimeProperties = Context.getRuntimeProperties();

		Properties properties = new Properties();
		properties.setProperty("connection.driver_class", "org.h2.Driver");
		properties.setProperty("connection.url", "jdbc:h2:mem:schedulerConfigTest");
		properties.setProperty("connection.username", "sa");
		properties.setProperty("connection.password", "");
		Context.setRuntimeProperties(properties);
	}

	@AfterEach
	public void restoreRuntimeProperties() {
		Context.setRuntimeProperties(runtimeProperties);
	}

	/**
	 * JobRunr stops its background job server when a heartbeat fails, so a connection a database
	 * restart broke must not be handed to the next one. The unpooled DataSource used before 2.9.0
	 * opened a connection per call and could not hand out a broken one.
	 */
	@Test
	public void dataSource_shouldNotHandOutAConnectionBrokenByADatabaseRestart() throws Exception {
		DataSource dataSource = new SchedulerConfig().dataSource();
		try {
			query(dataSource);

			// ends the database under the pool, as a restart does, breaking every connection it holds
			shutdownDatabase(dataSource);

			query(dataSource);
		} finally {
			DataSources.destroy(dataSource);
		}
	}

	@Test
	public void dataSource_shouldSizeThePoolFromTheRuntimeProperties() throws Exception {
		Properties properties = Context.getRuntimeProperties();
		properties.setProperty("scheduler.datasource.min_size", "3");
		properties.setProperty("scheduler.datasource.max_size", "7");
		Context.setRuntimeProperties(properties);

		ComboPooledDataSource dataSource = (ComboPooledDataSource) new SchedulerConfig().dataSource();
		try {
			assertEquals(3, dataSource.getMinPoolSize());
			assertEquals(7, dataSource.getMaxPoolSize());
		} finally {
			DataSources.destroy(dataSource);
		}
	}

	@Test
	public void dataSource_shouldSizeThePoolWithoutRuntimeProperties() throws Exception {
		ComboPooledDataSource dataSource = (ComboPooledDataSource) new SchedulerConfig().dataSource();
		try {
			assertEquals(2, dataSource.getMinPoolSize());
			assertEquals(10, dataSource.getMaxPoolSize());
			// a finite checkout timeout, so an exhausted pool fails instead of hanging JobRunr's threads
			assertEquals(30000, dataSource.getCheckoutTimeout());
		} finally {
			DataSources.destroy(dataSource);
		}
	}

	private void query(DataSource dataSource) throws Exception {
		try (Connection connection = dataSource.getConnection();
		        Statement statement = connection.createStatement();
		        ResultSet resultSet = statement.executeQuery("select 1")) {
			assertTrue(resultSet.next());
		}
	}

	private void shutdownDatabase(DataSource dataSource) throws Exception {
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.execute("shutdown");
		} catch (SQLException closedAsItShutDown) {
			// H2 closes the connection while running the statement
		}
	}
}
