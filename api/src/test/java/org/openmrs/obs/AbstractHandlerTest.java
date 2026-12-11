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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.SystemUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openmrs.GlobalProperty;
import org.openmrs.Obs;
import org.openmrs.api.APIException;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.StorageService;
import org.openmrs.obs.handler.AbstractHandler;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.OpenmrsUtil;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class AbstractHandlerTest extends BaseContextSensitiveTest {

	private final String FILENAME = "mytxtfile.txt";

	private AbstractHandler handler;

	@Autowired
	private AdministrationService adminService;

	@Autowired
	private StorageService storageService;

	@BeforeEach
	public void initializeContext() throws APIException {
		handler = new AbstractHandler(adminService, storageService);

		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, "obs"));
	}

	@Test
	public void saveObs_shouldNeverOverwritePreviousFiles() {
		String content1 = "A";
		String content2 = "B";

		for (int i = 0; i <= 101; i++) {
			String currentData = (i % 2 == 0) ? content1 : content2;

			ComplexData complexData = new ComplexData(FILENAME, currentData.getBytes(StandardCharsets.UTF_8));

			Obs obs = new Obs();
			obs.setComplexData(complexData);

			handler.saveObs(obs);

			Obs fetchedObs = handler.getObs(obs, null);

			assertEquals(currentData, new String((byte[]) fetchedObs.getComplexData().getData()));
		}
	}

	@Test
	public void saveObs_shouldPreserveTitleWithoutExtension() {
		ComplexData complexDataWithTitle = new ComplexData(FILENAME, "A".getBytes(StandardCharsets.UTF_8));

		Obs obsWithTitle = new Obs();
		obsWithTitle.setComplexData(complexDataWithTitle);

		handler.saveObs(obsWithTitle);

		String[] nameWithTitle = obsWithTitle.getValueComplex().split("_|\\.");

		String titlePart = nameWithTitle[0];

		assertEquals(titlePart, FilenameUtils.removeExtension(FILENAME));
	}

	@Test
	public void saveObs_shouldCorrectlySaveFileWithoutTitle() {
		ComplexData complexDataWithNullTitle = new ComplexData(null, "test".getBytes(StandardCharsets.UTF_8));

		Obs obsWithNullTitle = new Obs();
		obsWithNullTitle.setComplexData(complexDataWithNullTitle);

		handler.saveObs(obsWithNullTitle);

		String[] nameWithNullTitle = obsWithNullTitle.getValueComplex().split("\\|");

		String filename = nameWithNullTitle[0];
		String key = nameWithNullTitle[1];

		assertEquals(filename, key);
	}

	@Test
	public void parseDataKey_shouldNamespaceLegacyKeyGivenRelativeObsDir() {
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|file.txt");

		assertEquals("obs/file.txt", handler.parseDataKey(obs));
	}

	@Test
	public void parseDataKey_shouldKeepSavedKeyGivenAbsoluteObsDir() {
		String obsDir = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "absolute_obs").toString();
		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, obsDir));
		String key = obsDir + "/2026/12-08/2026-12-08-10-00-00-000-abcdefgh-file.txt";

		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		assertEquals(key, handler.parseDataKey(obs));
	}

	@ParameterizedTest
	@ValueSource(strings = { "../file.txt", "sub/../../file.txt", "..\\file.txt", "sub\\..\\..\\file.txt", "..",
	        "obs/../file.txt", "obs/sub/../../file.txt", "obs/..\\file.txt" })
	public void parseDataKey_shouldRejectKeyGivenParentSegment(String key) {
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		APIException e = assertThrows(APIException.class, () -> handler.parseDataKey(obs));
		assertTrue(e.getMessage().contains(key), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = { "/file.txt", "/etc/file.txt", "\\file.txt", "\\\\server\\share\\file.txt", "C:/file.txt",
	        "C:\\file.txt", "obs/\\file.txt", "obs/C:/file.txt" })
	public void parseDataKey_shouldRejectKeyGivenAbsolutePath(String key) {
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		APIException e = assertThrows(APIException.class, () -> handler.parseDataKey(obs));
		assertTrue(e.getMessage().contains(key), e.getMessage());
	}

	@ParameterizedTest
	@ValueSource(strings = { "c:file.txt", "C:" })
	public void parseDataKey_shouldRejectDriveRelativeKeyOnWindows(String key) {
		assumeTrue(SystemUtils.IS_OS_WINDOWS);
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		assertThrows(APIException.class, () -> handler.parseDataKey(obs));
	}

	@ParameterizedTest
	@ValueSource(strings = { "Q:notes_abc.txt", "c:file.txt" })
	public void parseDataKey_shouldNamespaceLegacyKeyGivenColonInFilenameOffWindows(String key) {
		assumeFalse(SystemUtils.IS_OS_WINDOWS);
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		assertEquals("obs/" + key, handler.parseDataKey(obs));
	}

	@ParameterizedTest
	@CsvSource({ "file.txt, obs/file.txt", "sub/file.txt, obs/sub/file.txt", "file..txt, obs/file..txt",
	        "./file.txt, obs/./file.txt", "obs/file.txt, obs/file.txt", "obs//file.txt, obs//file.txt",
	        "obs/2026/12-08/2026-12-08-10-00-00-000-abcdefgh-file.txt, obs/2026/12-08/2026-12-08-10-00-00-000-abcdefgh-file.txt" })
	public void parseDataKey_shouldReturnKeyUnderObsDirGivenValidKey(String key, String expected) {
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		assertEquals(expected, handler.parseDataKey(obs));
	}

	@ParameterizedTest
	@CsvSource({ "obs/, obs/2026/12-08/x.txt", "obs, obs//2026/12-08/x.txt", "obs/, obs//2026/12-08/x.txt" })
	public void parseDataKey_shouldKeepSavedKeyGivenTrailingSlashInObsDir(String obsDir, String key) {
		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, obsDir));
		Obs obs = new Obs();
		obs.setValueComplex("x.txt|" + key);

		assertEquals(key, handler.parseDataKey(obs));
	}

	@Test
	public void parseDataKey_shouldNamespaceLegacyKeyGivenTrailingSlashInObsDir() {
		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, "obs/"));
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|file.txt");

		assertEquals("obs/file.txt", handler.parseDataKey(obs));
	}

	@ParameterizedTest
	@ValueSource(strings = { "obs//../file.txt", "obs///C:/file.txt" })
	public void parseDataKey_shouldRejectKeyGivenTrailingSlashInObsDir(String key) {
		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, "obs/"));
		Obs obs = new Obs();
		obs.setValueComplex("file.txt|" + key);

		APIException e = assertThrows(APIException.class, () -> handler.parseDataKey(obs));
		assertTrue(e.getMessage().contains(key), e.getMessage());
	}

	@Test
	public void getObs_shouldReadLegacyFileGivenAbsoluteObsDir() throws IOException {
		Path obsDir = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "absolute_obs");
		Path legacyFile = obsDir.resolve("legacy.txt");
		Files.createDirectories(obsDir);
		Files.write(legacyFile, "legacy".getBytes(StandardCharsets.UTF_8));
		adminService
		        .saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, obsDir.toString()));

		try {
			Obs obs = new Obs();
			obs.setValueComplex("legacy.txt|legacy.txt");

			Obs fetchedObs = handler.getObs(obs, null);

			assertEquals("legacy", new String((byte[]) fetchedObs.getComplexData().getData(), StandardCharsets.UTF_8));
		} finally {
			Files.deleteIfExists(legacyFile);
		}
	}

	@ParameterizedTest
	@NullAndEmptySource
	public void getObsDir_shouldDefaultToComplexObsGivenBlankSetting(String setting) {
		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, setting));

		assertEquals("complex_obs", handler.getObsDir());
	}

	@ParameterizedTest
	@NullAndEmptySource
	public void saveObs_shouldSaveAndReadDataBackGivenBlankObsDir(String setting) {
		adminService.saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR, setting));
		Obs obs = new Obs();
		obs.setComplexData(new ComplexData(FILENAME, "blank".getBytes(StandardCharsets.UTF_8)));

		handler.saveObs(obs);

		assertTrue(handler.parseDataKey(obs).startsWith("complex_obs/"), handler.parseDataKey(obs));
		Obs fetchedObs = handler.getObs(obs, null);
		assertEquals("blank", new String((byte[]) fetchedObs.getComplexData().getData(), StandardCharsets.UTF_8));

		String key = handler.parseDataKey(obs);
		assertTrue(handler.purgeComplexData(obs));
		assertFalse(storageService.exists(key));
	}

}
