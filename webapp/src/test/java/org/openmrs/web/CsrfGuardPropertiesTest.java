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

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.owasp.csrfguard.CsrfGuard;
import org.owasp.csrfguard.CsrfGuardFilter;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Guards the CSRFGuard configuration shipped in {@code WEB-INF/csrfguard.properties}. With the
 * opt-in distributed HTTP session the legacy login form is served without a session, so
 * {@code ValidateWhenNoSessionExists} must stay true: otherwise a login POST carrying no CSRF token
 * would be accepted and another site could log a visitor in under its own account.
 */
class CsrfGuardPropertiesTest {

	@Test
	void aPostWithNoSessionAndNoToken_shouldBeRejected() throws Exception {
		Properties properties = new Properties();
		try (InputStream in = Files.newInputStream(Path.of("src", "main", "webapp", "WEB-INF", "csrfguard.properties"))) {
			properties.load(in);
		}
		CsrfGuard.load(properties);

		MockFilterChain chain = new MockFilterChain();
		new CsrfGuardFilter().doFilter(new MockHttpServletRequest("POST", "/openmrs/ms/legacyui/loginServlet"),
		    new MockHttpServletResponse(), chain);

		assertNull(chain.getRequest(), "the request must not reach the application");
	}
}
