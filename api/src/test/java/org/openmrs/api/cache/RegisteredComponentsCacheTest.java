/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.cache;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openmrs.PrivilegeListener;
import org.openmrs.UserSessionListener;
import org.openmrs.api.context.Context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

public class RegisteredComponentsCacheTest {

	private final RegisteredComponentsCache<PrivilegeListener> cache = new RegisteredComponentsCache<>(
	        PrivilegeListener.class);

	@Test
	void get_shouldLookUpComponentsOnceAndReuseTheResult() {
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.getRegisteredComponents(PrivilegeListener.class))
			        .thenReturn(new ArrayList<>(Collections.singletonList(mock(PrivilegeListener.class))));

			List<PrivilegeListener> first = cache.get();

			assertSame(first, cache.get());
			assertThrows(UnsupportedOperationException.class, () -> first.add(mock(PrivilegeListener.class)));
			context.verify(() -> Context.getRegisteredComponents(PrivilegeListener.class), times(1));
		}
	}

	@Test
	void get_shouldCacheAnEmptyResult() {
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.getRegisteredComponents(PrivilegeListener.class)).thenReturn(new ArrayList<>());

			cache.get();
			cache.get();

			context.verify(() -> Context.getRegisteredComponents(PrivilegeListener.class), times(1));
		}
	}

	@Test
	void clear_shouldCauseTheNextGetToLookUpComponentsAgain() {
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.getRegisteredComponents(PrivilegeListener.class))
			        .thenAnswer(invocation -> new ArrayList<>());

			cache.get();
			cache.clear();
			cache.get();

			context.verify(() -> Context.getRegisteredComponents(PrivilegeListener.class), times(2));
		}
	}

	@Test
	void clearAll_shouldCauseEveryCacheToLookUpComponentsAgain() {
		RegisteredComponentsCache<UserSessionListener> other = new RegisteredComponentsCache<>(UserSessionListener.class);
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.getRegisteredComponents(PrivilegeListener.class))
			        .thenAnswer(invocation -> new ArrayList<>());
			context.when(() -> Context.getRegisteredComponents(UserSessionListener.class))
			        .thenAnswer(invocation -> new ArrayList<>());

			cache.get();
			other.get();
			RegisteredComponentsCache.clearAll();
			cache.get();
			other.get();

			context.verify(() -> Context.getRegisteredComponents(PrivilegeListener.class), times(2));
			context.verify(() -> Context.getRegisteredComponents(UserSessionListener.class), times(2));
		}
	}

	@Test
	void get_shouldNotCacheALookupThatOverlapsAClear() {
		PrivilegeListener fromRefreshedContext = mock(PrivilegeListener.class);
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			// the first lookup reads the old context, and the context is refreshed before it returns
			context.when(() -> Context.getRegisteredComponents(PrivilegeListener.class)).thenAnswer(invocation -> {
				cache.clear();
				return new ArrayList<>();
			}).thenReturn(new ArrayList<>(Collections.singletonList(fromRefreshedContext)));

			assertEquals(Collections.emptyList(), cache.get());

			assertEquals(Collections.singletonList(fromRefreshedContext), cache.get());
		}
	}
}
