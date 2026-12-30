/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.patient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PatientMergeContextTest {

	@Test
	void shouldUseEmptyOptionsForNullConfiguration() {
		assertEquals(Map.of(), new PatientMergeContext(null, null, null).getConfiguration());
	}

	@Test
	void shouldSkipNullOptionsAndKeepAnImmutableSnapshot() {
		Map<String, Object> options = new HashMap<>();
		options.put("unset", null);
		options.put("enabled", false);
		PatientMergeContext context = new PatientMergeContext(null, null, options);
		options.clear();

		assertEquals(Map.of("enabled", false), context.getConfiguration());
		assertThrows(UnsupportedOperationException.class, () -> context.getConfiguration().clear());
	}
}
