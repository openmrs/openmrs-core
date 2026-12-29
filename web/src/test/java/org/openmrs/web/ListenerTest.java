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

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.times;

public class ListenerTest {

	private Listener listener;

	@BeforeEach
	public void beforeEach() {
		listener = new Listener();
		RegisteredComponentsCache.clearAll();
	}

	@AfterEach
	public void afterEach() {
		RegisteredComponentsCache.clearAll();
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
}
