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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Date;

import org.apache.commons.lang3.SystemUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Concept;
import org.openmrs.Location;
import org.openmrs.Obs;
import org.openmrs.Person;
import org.openmrs.api.APIException;
import org.openmrs.api.ObsService;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.OpenmrsUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Tests that storage keys parsed from Obs.valueComplex are confined to the complex obs directory,
 * through {@link ObsService}. The complex obs directory is {@code complex_obs} in COMPLEX_OBS_XML.
 */
public class ComplexObsValueComplexKeyTest extends BaseContextSensitiveTest {

	private static final String COMPLEX_OBS_XML = "org/openmrs/api/include/ObsServiceTest-complex.xml";

	/** concept mapped to TextHandler in COMPLEX_OBS_XML */
	private static final int TEXT_HANDLER_CONCEPT = 8474;

	/** concept mapped to ImageHandler in COMPLEX_OBS_XML */
	private static final int IMAGE_HANDLER_CONCEPT = 8473;

	private static final String CONTENT = "test-content";

	private ObsService os;

	/** a file in the application data directory, one level above the complex obs directory */
	private Path outsideFile;

	/** a file stored the legacy way, directly under the complex obs directory */
	private Path legacyFile;

	@BeforeEach
	public void setUp() throws Exception {
		executeDataSet(COMPLEX_OBS_XML);
		os = Context.getObsService();

		outsideFile = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "outside-complex-obs.txt");
		Files.write(outsideFile, CONTENT.getBytes(StandardCharsets.UTF_8));

		legacyFile = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "complex_obs", "legacy-complex-obs.txt");
		Files.createDirectories(legacyFile.getParent());
		Files.write(legacyFile, CONTENT.getBytes(StandardCharsets.UTF_8));
	}

	@AfterEach
	public void tearDown() throws Exception {
		Files.deleteIfExists(outsideFile);
		Files.deleteIfExists(legacyFile);
	}

	private Obs newComplexObs(int conceptId, String valueComplex) {
		Concept concept = Context.getConceptService().getConcept(conceptId);
		Obs obs = new Obs(new Person(1), concept, new Date(), new Location(1));
		obs.setValueComplex(valueComplex); // no ComplexData: the key is supplied by the client, as over REST
		return obs;
	}

	private Integer saveAndClear(Obs obs) {
		os.saveObs(obs, null);
		Context.flushSession();
		Context.clearSession();
		return obs.getObsId();
	}

	private static String dataAsString(Obs obs) {
		return new String((byte[]) obs.getComplexData().getData(), StandardCharsets.UTF_8);
	}

	@Test
	public void getObs_shouldRejectKeyGivenParentSegment() {
		Integer obsId = saveAndClear(newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|../" + outsideFile.getFileName()));

		assertThrows(APIException.class, () -> os.getObs(obsId));
	}

	@Test
	public void getObs_shouldRejectKeyGivenAbsolutePath() {
		Integer obsId = saveAndClear(newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|" + outsideFile.toAbsolutePath()));

		assertThrows(APIException.class, () -> os.getObs(obsId));
	}

	@Test
	public void saveObs_shouldRejectEditAndKeepFileGivenParentSegment() {
		Obs toEdit = newComplexObs(IMAGE_HANDLER_CONCEPT, "x|../" + outsideFile.getFileName());
		os.saveObs(toEdit, null);
		Context.flushSession();

		// edit the saved instance (getObs would already reject the key): saving a dirty obs creates a new
		// version, which loads and purges the previous version's complex data
		toEdit.setComment("edit");

		assertThrows(APIException.class, () -> os.saveObs(toEdit, "edit"));
		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by editing a complex obs");
	}

	@Test
	public void saveObs_shouldKeepFileGivenParentSegmentInEditedKey() {
		Obs obs = newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|" + legacyFile.getFileName());
		os.saveObs(obs, null);
		Context.flushSession();

		// the stored key is valid, so the reload passes and only the purge sees the new key
		obs.setValueComplex("doc.txt|../" + outsideFile.getFileName());
		try {
			os.saveObs(obs, "edit");
		} catch (APIException e) {
			// a rejected edit is fine, a deleted file is not
		}

		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by editing a complex obs");
	}

	@Test
	public void purgeObs_shouldDeleteRowAndKeepFileGivenParentSegment() {
		Obs obs = newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|../" + outsideFile.getFileName());
		os.saveObs(obs, null);
		Context.flushSession();
		Integer obsId = obs.getObsId();

		os.purgeObs(obs);
		Context.flushSession();
		Context.clearSession();

		assertNull(os.getObs(obsId));
		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by purging a complex obs");
	}

	@Test
	public void purgeObs_shouldKeepFileGivenKeyNamingFileOutsideObsDir() {
		// a bare key is a legacy key and must be namespaced under the complex obs directory, never resolved
		// against the application data directory where outsideFile lives
		Obs obs = newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|" + outsideFile.getFileName());
		os.saveObs(obs, null);
		Context.flushSession();

		os.purgeObs(obs);
		Context.flushSession();
		Context.clearSession();

		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by purging a complex obs");
	}

	@Test
	public void getObs_shouldRejectKeyGivenParentSegmentAfterObsDir() {
		// starts with the complex obs directory, so it takes the prefixed branch of the confinement check
		Integer obsId = saveAndClear(
		    newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|complex_obs/../" + outsideFile.getFileName()));

		assertThrows(APIException.class, () -> os.getObs(obsId));
	}

	@Test
	public void purgeObs_shouldKeepFileGivenParentSegmentAfterObsDir() {
		Obs obs = newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|complex_obs/../" + outsideFile.getFileName());
		os.saveObs(obs, null);
		Context.flushSession();

		os.purgeObs(obs);
		Context.flushSession();
		Context.clearSession();

		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by purging a complex obs");
	}

	@Test
	public void getObs_shouldNotReadFileGivenKeyNamingFileOutsideObsDir() {
		Integer obsId = saveAndClear(newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|" + outsideFile.getFileName()));

		Obs loaded;
		try {
			loaded = os.getObs(obsId);
		} catch (RuntimeException e) {
			return; // the namespaced key does not exist, so failing to load is the expected outcome
		}
		assertNotEquals(CONTENT, dataAsString(loaded), "a bare key read a file outside the complex obs directory");
	}

	@Test
	public void saveObs_shouldKeepFileGivenEditOfKeyNamingFileOutsideObsDir() {
		Obs obs = newComplexObs(IMAGE_HANDLER_CONCEPT, "x|" + outsideFile.getFileName());
		os.saveObs(obs, null);
		Context.flushSession();

		// saving a dirty obs creates a new version, which loads and purges the previous version's data
		obs.setComment("edit");
		try {
			os.saveObs(obs, "edit");
		} catch (RuntimeException e) {
			// a rejected or failed edit is fine, a deleted file is not
		}

		assertTrue(Files.exists(outsideFile), outsideFile + " was deleted by editing a complex obs");
	}

	@Test
	public void getObs_shouldReadFileGivenValidLegacyKey() {
		Integer obsId = saveAndClear(newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|" + legacyFile.getFileName()));

		assertEquals(CONTENT, dataAsString(os.getObs(obsId)));
	}

	@Test
	public void getObs_shouldReadFileGivenLegacyFilenameWithColon() throws Exception {
		// a colon is a legal filename character off Windows
		assumeFalse(SystemUtils.IS_OS_WINDOWS);
		Path colonFile = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "complex_obs", "Q:notes_abc.txt");
		Files.write(colonFile, CONTENT.getBytes(StandardCharsets.UTF_8));
		try {
			Integer obsId = saveAndClear(newComplexObs(TEXT_HANDLER_CONCEPT, "Q:notes.txt|Q:notes_abc.txt"));

			assertEquals(CONTENT, dataAsString(os.getObs(obsId)));
		} finally {
			Files.deleteIfExists(colonFile);
		}
	}

	@Test
	public void getObs_shouldReadFileGivenValidPrefixedKey() {
		Integer obsId = saveAndClear(newComplexObs(TEXT_HANDLER_CONCEPT, "doc.txt|complex_obs/" + legacyFile.getFileName()));

		assertEquals(CONTENT, dataAsString(os.getObs(obsId)));
	}
}
