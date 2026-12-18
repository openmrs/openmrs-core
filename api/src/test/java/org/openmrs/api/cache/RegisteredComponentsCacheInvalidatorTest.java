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

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openmrs.PrivilegeListener;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.context.event.ContextRefreshedEvent;

import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

public class RegisteredComponentsCacheInvalidatorTest extends BaseContextSensitiveTest {

	/**
	 * @see RegisteredComponentsCacheInvalidator#onApplicationEvent(ContextRefreshedEvent)
	 */
	@Test
	public void onApplicationEvent_shouldClearRegisteredComponentsCaches() {
		RegisteredComponentsCache<PrivilegeListener> cache = new RegisteredComponentsCache<>(PrivilegeListener.class);
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.getRegisteredComponents(PrivilegeListener.class))
			        .thenAnswer(invocation -> new ArrayList<>());

			cache.get();
			applicationContext.getBean(RegisteredComponentsCacheInvalidator.class)
			        .onApplicationEvent(new ContextRefreshedEvent(applicationContext));
			cache.get();

			context.verify(() -> Context.getRegisteredComponents(PrivilegeListener.class), times(2));
		}
	}
}
