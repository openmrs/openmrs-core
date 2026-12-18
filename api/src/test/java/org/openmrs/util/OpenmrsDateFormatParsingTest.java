/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.util;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OpenmrsDateFormatParsingTest {

	private final OpenmrsDateFormat format = new OpenmrsDateFormat(new SimpleDateFormat("dd/MM/yyyy", Locale.US), Locale.US);

	@Test
	void parse_shouldAcceptValidLeapDay() throws ParseException {
		assertEquals("29/02/2024", format.format(format.parse("29/02/2024")));
	}

	@Test
	void parse_shouldRejectInvalidLeapDay() {
		assertThrows(ParseException.class, () -> format.parse("29/02/2023"));
	}

	@Test
	void parse_shouldRejectTwoDigitYearEvenWhenFollowedByAnotherYear() {
		assertThrows(ParseException.class, () -> format.parse("01/02/24 extra 2024"));
	}

	@Test
	void parse_shouldReportWhereTrailingTextBegins() {
		ParseException error = assertThrows(ParseException.class, () -> format.parse("01/02/2024 extra 2025"));
		assertEquals(10, error.getErrorOffset());
	}

	@Test
	void parse_shouldRejectTrailingTextEvenWhenInputMatchesPatternLength() {
		OpenmrsDateFormat iso = new OpenmrsDateFormat(new SimpleDateFormat("yyyy-MM-dd", Locale.US), Locale.US);
		assertThrows(ParseException.class, () -> iso.parse("2024-1-2xx"));
	}
}
