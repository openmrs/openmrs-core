/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.web.filter.initialization;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class InitializationFilterPasswordTest {

	@Test
	public void generateDatabaseUserPassword_shouldReturnTwelveCharactersFromTheAllowedSet() {
		String password = InitializationFilter.generateDatabaseUserPassword();

		assertEquals(12, password.length());
		assertTrue(password.matches("[acdeghijklmnopqrtvwxyzACDEGHIJKLMNOPQRTVWXYZ0-9.|~@#^&]{12}"), password);
	}

	@Test
	public void generateDatabaseUserPassword_shouldReturnANewPasswordEachTime() {
		assertNotEquals(InitializationFilter.generateDatabaseUserPassword(),
		    InitializationFilter.generateDatabaseUserPassword());
	}
}
