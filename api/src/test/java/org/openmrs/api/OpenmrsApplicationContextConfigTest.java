/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.OpenmrsUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests runtime placeholder resolution in
 * {@link OpenmrsApplicationContextConfig#propertySourcesPlaceholderConfigurer()}.
 */
class OpenmrsApplicationContextConfigTest {

	private static final String TEST_SYS_PROP = "trunk6841.test.systemProperty";

	@TempDir
	Path tempDir;

	private String originalApplicationName;

	private String originalAppDataDirKey;

	private String originalAppDataDir;

	private String originalTestSysProp;

	@BeforeEach
	void setUp() {
		originalApplicationName = OpenmrsUtil.getApplicationName();
		originalAppDataDirKey = OpenmrsConstants.KEY_OPENMRS_APPLICATION_DATA_DIRECTORY;
		originalAppDataDir = System.getProperty(originalAppDataDirKey);
		originalTestSysProp = System.getProperty(TEST_SYS_PROP);
	}

	@AfterEach
	void tearDown() {
		OpenmrsUtil.setApplicationName(originalApplicationName);
		OpenmrsConstants.KEY_OPENMRS_APPLICATION_DATA_DIRECTORY = originalAppDataDirKey;
		if (originalAppDataDir == null) {
			System.clearProperty(originalAppDataDirKey);
		} else {
			System.setProperty(originalAppDataDirKey, originalAppDataDir);
		}
		if (originalTestSysProp == null) {
			System.clearProperty(TEST_SYS_PROP);
		} else {
			System.setProperty(TEST_SYS_PROP, originalTestSysProp);
		}
	}

	@Test
	void propertySourcesPlaceholderConfigurer_shouldResolvePlaceholdersFromDefaultOpenmrsRuntimeProperties()
	        throws IOException {
		OpenmrsUtil.setApplicationDataDirectory(tempDir.toString());
		OpenmrsUtil.setApplicationName("openmrs");
		Files.writeString(tempDir.resolve("openmrs-runtime.properties"),
		    "storage.local.dir=/data/default-storage\ncache.config=default-cache.xml\n"
		            + "hibernate.connection.username=runtime-user\n");

		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
		        PlaceholderTestConfig.class)) {
			PlaceholderTarget target = context.getBean(PlaceholderTarget.class);
			assertEquals("/data/default-storage", target.storageDir);
			assertEquals("default-cache.xml", target.cacheConfig);
			assertEquals("runtime-user", target.hibernateUsername);
			assertEquals("Admin123", target.jobrunrPassword);
			assertEquals(tempDir.toString(), target.appDataDirPlaceholder);
		}
	}

	@Test
	void propertySourcesPlaceholderConfigurer_shouldResolvePlaceholdersForNonDefaultApplicationName() throws IOException {
		OpenmrsUtil.setApplicationDataDirectory(tempDir.toString());
		OpenmrsUtil.setApplicationName("customapp");

		Files.writeString(tempDir.resolve("openmrs-runtime.properties"),
		    "storage.local.dir=/stale/openmrs-storage\ncache.config=stale-cache.xml\n"
		            + "hibernate.connection.username=stale-user\n");
		Files.writeString(tempDir.resolve("customapp-runtime.properties"),
		    "storage.local.dir=/data/customapp-storage\ncache.config=customapp-cache.xml\n");

		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
		        PlaceholderTestConfig.class)) {
			PlaceholderTarget target = context.getBean(PlaceholderTarget.class);
			assertEquals("/data/customapp-storage", target.storageDir);
			assertEquals("customapp-cache.xml", target.cacheConfig);
			assertEquals("test", target.hibernateUsername);
		}
	}

	@Test
	void propertySourcesPlaceholderConfigurer_shouldResolvePlaceholdersFromGetRuntimePropertiesFilePathName()
	        throws IOException {
		OpenmrsUtil.setApplicationDataDirectory(tempDir.toString());
		OpenmrsUtil.setApplicationName("customapp");
		System.setProperty(TEST_SYS_PROP, "from-system-property");

		Files.writeString(tempDir.resolve("openmrs-runtime.properties"),
		    "storage.local.dir=/stale/openmrs-storage\ncache.config=stale-openmrs.xml\n");
		Files.writeString(tempDir.resolve("customapp-runtime.properties"),
		    "storage.local.dir=/stale/customapp-storage\ncache.config=stale-customapp.xml\n");
		Path envDir = Files.createDirectory(tempDir.resolve("external"));
		Path envFile = envDir.resolve("customapp-env-runtime.properties");
		Files.writeString(envFile, "storage.local.dir=/external/env-storage\ncache.config=env-cache.xml\n"
		        + "hibernate.connection.username=env-user\n");

		try (MockedStatic<OpenmrsUtil> utilMock = Mockito.mockStatic(OpenmrsUtil.class, Mockito.CALLS_REAL_METHODS)) {
			utilMock.when(() -> OpenmrsUtil.getRuntimePropertiesFilePathName("customapp")).thenReturn(envFile.toString());

			try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
			        PlaceholderTestConfig.class)) {
				PlaceholderTarget target = context.getBean(PlaceholderTarget.class);
				assertEquals("/external/env-storage", target.storageDir);
				assertEquals("env-cache.xml", target.cacheConfig);
				assertEquals("env-user", target.hibernateUsername);
				assertEquals("from-system-property", target.systemPropertyValue);
			}
		}
	}

	@Test
	void propertySourcesPlaceholderConfigurer_shouldPreserveSystemAndDefaultPropertiesWhenNoRuntimeFileExists() {
		OpenmrsUtil.setApplicationDataDirectory(tempDir.toString());
		OpenmrsUtil.setApplicationName("missingapp");
		System.setProperty(TEST_SYS_PROP, "from-system-property");

		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
		        PlaceholderTestConfig.class)) {
			PlaceholderTarget target = context.getBean(PlaceholderTarget.class);
			assertEquals("", target.storageDir);
			assertEquals("test", target.hibernateUsername);
			assertEquals("from-system-property", target.systemPropertyValue);
		}
	}

	@Configuration
	static class PlaceholderTestConfig {

		@Bean
		public PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
			return new OpenmrsApplicationContextConfig().propertySourcesPlaceholderConfigurer();
		}

		@Bean
		public PlaceholderTarget placeholderTarget(@Value("${storage.local.dir:}") String storageDir,
		        @Value("${cache.config:}") String cacheConfig,
		        @Value("${hibernate.connection.username:}") String hibernateUsername,
		        @Value("${jobrunr.dashboard.password:}") String jobrunrPassword,
		        @Value("${OPENMRS_APPLICATION_DATA_DIRECTORY:}") String appDataDirPlaceholder,
		        @Value("${" + TEST_SYS_PROP + ":}") String systemPropertyValue) {
			return new PlaceholderTarget(storageDir, cacheConfig, hibernateUsername, jobrunrPassword, appDataDirPlaceholder,
			        systemPropertyValue);
		}
	}

	static class PlaceholderTarget {

		final String storageDir;

		final String cacheConfig;

		final String hibernateUsername;

		final String jobrunrPassword;

		final String appDataDirPlaceholder;

		final String systemPropertyValue;

		PlaceholderTarget(String storageDir, String cacheConfig, String hibernateUsername, String jobrunrPassword,
		    String appDataDirPlaceholder, String systemPropertyValue) {
			this.storageDir = storageDir;
			this.cacheConfig = cacheConfig;
			this.hibernateUsername = hibernateUsername;
			this.jobrunrPassword = jobrunrPassword;
			this.appDataDirPlaceholder = appDataDirPlaceholder;
			this.systemPropertyValue = systemPropertyValue;
		}
	}
}
