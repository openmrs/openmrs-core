/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.web;

import java.util.Collections;
import java.util.List;

import jakarta.servlet.http.HttpSessionListener;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.openmrs.api.cache.RegisteredComponentsCache;
import org.openmrs.api.context.Context;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.OpenmrsUtil;
import org.springframework.mock.web.MockServletContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.times;

public class ListenerTest {

	private Listener listener;

	private String originalWebappName;

	private String originalApplicationName;

	private String originalAppDataDirKey;

	private String originalBuildTimestamp;

	private String originalModuleRepoUrl;

	@BeforeEach
	public void beforeEach() {
		listener = new Listener();
		RegisteredComponentsCache.clearAll();
		originalWebappName = WebConstants.WEBAPP_NAME;
		originalApplicationName = OpenmrsUtil.getApplicationName();
		originalAppDataDirKey = OpenmrsConstants.KEY_OPENMRS_APPLICATION_DATA_DIRECTORY;
		originalBuildTimestamp = WebConstants.BUILD_TIMESTAMP;
		originalModuleRepoUrl = WebConstants.MODULE_REPOSITORY_URL;
	}

	@AfterEach
	public void afterEach() {
		RegisteredComponentsCache.clearAll();
		WebConstants.WEBAPP_NAME = originalWebappName;
		OpenmrsUtil.setApplicationName(originalApplicationName);
		OpenmrsConstants.KEY_OPENMRS_APPLICATION_DATA_DIRECTORY = originalAppDataDirKey;
		WebConstants.BUILD_TIMESTAMP = originalBuildTimestamp;
		WebConstants.MODULE_REPOSITORY_URL = originalModuleRepoUrl;
	}

	/**
	 * @see Listener#getHttpSessionListeners()
	 */
	@Test
	public void getHttpSessionListeners_shouldCacheListeners() {
		try (MockedStatic<Context> contextMock = Mockito.mockStatic(Context.class)) {
			contextMock.when(() -> Context.getRegisteredComponents(HttpSessionListener.class))
			        .thenReturn(Collections.singletonList(Mockito.mock(HttpSessionListener.class)));

			Listener.setOpenmrsStarted(true);

			List<HttpSessionListener> first = listener.getHttpSessionListeners();
			List<HttpSessionListener> second = listener.getHttpSessionListeners();

			assertSame(first, second);

			contextMock.verify(() -> Context.getRegisteredComponents(HttpSessionListener.class), times(1));
		} finally {
			Listener.setOpenmrsStarted(false);
		}
	}

	/**
	 * @see Listener#loadConstants(jakarta.servlet.ServletContext)
	 */
	@Test
	public void loadConstants_shouldExposeWebappNameToApi() {
		MockServletContext customContext = new MockServletContext();
		customContext.setContextPath("/customapp");

		listener.loadConstants(customContext);

		assertEquals("customapp", WebConstants.WEBAPP_NAME);
		assertEquals("customapp", OpenmrsUtil.getApplicationName());
		assertEquals("customapp_APPLICATION_DATA_DIRECTORY", OpenmrsConstants.KEY_OPENMRS_APPLICATION_DATA_DIRECTORY);

		MockServletContext defaultContext = new MockServletContext();
		defaultContext.setContextPath("/openmrs");

		listener.loadConstants(defaultContext);

		assertEquals("openmrs", WebConstants.WEBAPP_NAME);
		assertEquals("openmrs", OpenmrsUtil.getApplicationName());
		assertEquals("OPENMRS_APPLICATION_DATA_DIRECTORY", OpenmrsConstants.KEY_OPENMRS_APPLICATION_DATA_DIRECTORY);
	}
}
