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

import java.util.Date;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Concept;
import org.openmrs.ConceptReferenceRangeContext;
import org.openmrs.Encounter;
import org.openmrs.Patient;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveNonTransactionalTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ConceptReferenceRangeLookupTest extends BaseContextSensitiveNonTransactionalTest {

	@AfterEach
	public void restoreData() throws Exception {
		Context.clearSession();
		deleteAllData();
	}

	@Test
	public void getConceptReferenceRange_shouldNotWriteChangesTheCallerHasNotSaved() {
		assertWritesNothing((patient, concept) -> Context.getConceptService()
		        .getConceptReferenceRange(new ConceptReferenceRangeContext(patient, concept, null)));
	}

	@Test
	public void getConceptReferenceRange_shouldNotWriteChangesTheCallerHasNotSavedGivenAPerson() {
		assertWritesNothing(Context.getConceptService()::getConceptReferenceRange);
	}

	private void assertWritesNothing(BiConsumer<Patient, Concept> lookup) {
		Encounter encounter = Context.getEncounterService().getEncounter(3);
		Date stored = encounter.getEncounterDatetime();
		encounter.setEncounterDatetime(new Date());

		lookup.accept(encounter.getPatient(), Context.getConceptService().getConcept(5497));

		Context.clearSession();
		assertEquals(stored, Context.getEncounterService().getEncounter(3).getEncounterDatetime());
	}
}
