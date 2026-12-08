/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.obs;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Concept;
import org.openmrs.Location;
import org.openmrs.Obs;
import org.openmrs.Person;
import org.openmrs.api.ObsService;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.OpenmrsUtil;

/**
 * Tests that storage keys parsed from Obs.valueComplex are confined to the complex obs directory.
 */
public class ComplexObsValueComplexKeyTest extends BaseContextSensitiveTest {

	private static final String COMPLEX_OBS_XML = "org/openmrs/api/include/ObsServiceTest-complex.xml";

	/** concept mapped to TextHandler in COMPLEX_OBS_XML */
	private static final int TEXT_HANDLER_CONCEPT = 8474;

	/** concept mapped to ImageHandler in COMPLEX_OBS_XML */
	private static final int IMAGE_HANDLER_CONCEPT = 8473;

	private static final String CONTENT = "test-content";

	private ObsService os;

	private Path outsideFile;

	@BeforeEach
	public void setUp() throws Exception {
		executeDataSet(COMPLEX_OBS_XML);
		os = Context.getObsService();
		// a file outside the complex obs directory
		outsideFile = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "outside-complex-obs.txt");
		Files.write(outsideFile, CONTENT.getBytes(StandardCharsets.UTF_8));
	}

	@AfterEach
	public void tearDown() throws Exception {
		Files.deleteIfExists(outsideFile);
	}

	private Obs newComplexObs(int conceptId, String valueComplex) {
		Concept concept = Context.getConceptService().getConcept(conceptId);
		Obs obs = new Obs(new Person(1), concept, new Date(), new Location(1));
		obs.setValueComplex(valueComplex); // no ComplexData: the key is supplied by the client, as over REST
		return obs;
	}

	@Test
	public void getObs_shouldNotReadFileGivenKeyOutsideObsDir() {
		Obs obs = newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|" + outsideFile.getFileName());

		Obs loaded;
		try {
			os.saveObs(obs, null);
			Context.flushSession();
			Context.clearSession();
			loaded = os.getObs(obs.getObsId());
		}
		catch (RuntimeException e) {
			return; // rejected (at save or read): acceptable
		}

		Object data = loaded.getComplexData() == null ? null : loaded.getComplexData().getData();
		if (data instanceof byte[] && new String((byte[]) data, StandardCharsets.UTF_8).contains(CONTENT)) {
			fail("Read " + outsideFile + " through complex obs " + obs.getUuid());
		}
	}

	@Test
	public void saveObs_shouldNotDeleteFileGivenKeyOutsideObsDir() {
		Obs obs = newComplexObs(IMAGE_HANDLER_CONCEPT, "x|" + outsideFile.getFileName());

		try {
			os.saveObs(obs, null);
			Context.flushSession();
			Context.clearSession();

			// edit the obs: voidExistingObs() purges the previous version's complex data
			Obs toEdit = os.getObs(obs.getObsId());
			toEdit.setVoidReason("edit"); // same field updateObs_shouldUpdateAComplexObs uses to make the obs dirty
			os.saveObs(toEdit, "edit");
		}
		catch (RuntimeException e) {
			// rejected: acceptable, as long as the file survived
		}

		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by editing a complex obs");
	}
}
