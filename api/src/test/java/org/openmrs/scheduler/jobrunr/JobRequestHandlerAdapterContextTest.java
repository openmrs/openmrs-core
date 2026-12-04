/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.scheduler.jobrunr;

import org.junit.jupiter.api.Test;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.assertNotNull;

public class JobRequestHandlerAdapterContextTest extends BaseContextSensitiveTest {
	
	@Autowired
	private JobRequestHandlerAdapter adapter;
	
	/**
	 * Without the lifecycle the handler cannot tell that a shutdown has begun, and would go on starting
	 * queued jobs into a closing context. The injection is optional, so nothing else would fail.
	 */
	@Test
	public void shouldKnowTheServerLifecycleOfItsOwnApplicationContext() {
		assertNotNull(adapter.getJobRunrServerLifecycle());
	}
}
