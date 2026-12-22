/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.storage;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.Test;
import org.openmrs.api.StorageService;
import org.openmrs.util.OpenmrsUtil;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class LocalStorageServiceTest extends BaseStorageServiceTest {

	@Override
	public StorageService newStorageService() {
		return new LocalStorageService(tempDir.toAbsolutePath().toString(), streamService);
	}

	@Test
	public void getData_shouldReturnDataWhenLegacyFileExists() throws IOException {
		Path legacyPath = null;
		try {
			Path dir = Files.createDirectories(Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "storage"));
			legacyPath = Files.createFile(dir.resolve(RandomStringUtils.insecure().nextAlphanumeric(8)));

			try (OutputStream out = Files.newOutputStream(legacyPath)) {
				IOUtils.write("test", out, Charset.defaultCharset());
			}

			try (InputStream data = storageService.getData(legacyPath.toAbsolutePath().toString())) {
				assertEquals("test", IOUtils.toString(data, Charset.defaultCharset()));
			}
		} finally {
			if (legacyPath != null) {
				Files.deleteIfExists(legacyPath);
			}
		}
	}

	@Test
	public void getDataWithMetadata_shouldReturnDataAndMetadataWhenLegacyFileExists() throws IOException {
		String key = "obs/" + UUID.randomUUID() + ".txt";
		Path legacyPath = Paths.get(OpenmrsUtil.getApplicationDataDirectory()).resolve(key);
		try {
			Files.createDirectories(legacyPath.getParent());
			Files.writeString(legacyPath, "legacy content");

			try (DataWithMetadata dwm = storageService.getDataWithMetadata(key)) {
				assertEquals("legacy content", IOUtils.toString(dwm.data(), Charset.defaultCharset()));
				assertEquals(Long.valueOf(14), dwm.metadata().getLength());
			}
		} finally {
			Files.deleteIfExists(legacyPath);
		}
	}

	@Test
	public void getData_shouldFallBackToLegacyForUnicodeFilenameThatEncodesPastNameLimit() throws IOException {
		String filename = "я".repeat(60) + "_" + UUID.randomUUID() + ".txt";
		String key = "obs/" + filename;
		Path legacyPath = Paths.get(OpenmrsUtil.getApplicationDataDirectory()).resolve(key);
		try {
			Files.createDirectories(legacyPath.getParent());
			Files.writeString(legacyPath, "legacy content");
			// Without this directory the read fails before it reaches the long name
			Files.createDirectories(tempDir.resolve("obs"));

			try (InputStream data = storageService.getData(key)) {
				assertEquals("legacy content", IOUtils.toString(data, Charset.defaultCharset()));
			}
		} finally {
			Files.deleteIfExists(legacyPath);
		}
	}

	@Test
	public void getData_shouldNotFallBackToLegacyForUnrelatedFileSystemFailure() throws IOException {
		String key = "obs/blocked-" + UUID.randomUUID();
		Path currentPath = tempDir.resolve(key);
		Path legacyPath = Paths.get(OpenmrsUtil.getApplicationDataDirectory()).resolve(key);
		try {
			Files.createDirectories(currentPath.getParent());
			Files.createSymbolicLink(currentPath, currentPath);
			Files.createDirectories(legacyPath.getParent());
			Files.writeString(legacyPath, "legacy content");

			assertThrows(FileSystemException.class, () -> storageService.getData(key));
		} finally {
			Files.deleteIfExists(currentPath);
			Files.deleteIfExists(legacyPath);
		}
	}

	@Test
	public void exists_shouldRejectKeyOutsideStorageDir() {
		String outsideKey = "/outside-storage-key";
		assertThrows(IllegalArgumentException.class, () -> storageService.exists(outsideKey));
	}

	@Test
	public void purgeData_shouldScheduleDeletionIfFileOpen() throws IOException {
		saveTestData(null, null, (key) -> {
			try (InputStream ignored = storageService.getData(key)) {
				boolean deleted = storageService.purgeData(key);
				assertThat(deleted, is(true));
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
	}

	@Test
	public void saveData_shouldNotAllowToWriteFilesOutsideOfStorageDir() throws IOException {
		assertThrows(IllegalArgumentException.class, () -> {
			storageService.saveData((out) -> {}, null, null, "/test");
		});

		String key = null;
		try {
			key = storageService.saveData((out) -> {}, null, null, "../test");
			assertThat(key, is("../test"));
			Path testFile = tempDir.resolve("test");
			assertThat(Files.exists(testFile), is(false));
			assertThat(storageService.exists(key), is(true));
		} finally {
			if (key != null) {
				storageService.purgeData(key);
			}
		}
	}

	@Test
	public void getData_shouldFailIfKeyTriesToAccessFilesOutsideOfStorageDir() throws IOException {
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> {
			storageService.getData("/test");
		});
		assertThat(e.getMessage(), is("Key must not point outside storage dir. Wrong key: /test"));

		Path testFile = Paths.get(OpenmrsUtil.getApplicationDataDirectory(), "../test");
		try {
			testFile.toFile().createNewFile();
			IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class, () -> {
				storageService.getData("../test");
			});
			assertThat(e2.getMessage(), is("Key must not point outside legacy storage dir. Wrong key: ../test"));

			IllegalArgumentException e3 = assertThrows(IllegalArgumentException.class, () -> {
				storageService.exists("../test");
			});
			assertThat(e3.getMessage(), is("Key must not point outside legacy storage dir. Wrong key: ../test"));
		} finally {
			if (testFile.toFile().exists()) {
				testFile.toFile().delete();
			}
		}
	}

	@Test
	public void isFileNameTooLong_shouldRecogniseWindowsOverLimitNameWithoutTooLongReason() {
		String filename = "я".repeat(60) + "_" + UUID.randomUUID() + ".txt";
		LocalStorageService localStorageService = new LocalStorageService(tempDir.toAbsolutePath().toString(),
		        streamService);
		Path path = tempDir.resolve(localStorageService.encodeKey("obs/" + filename));
		FileSystemException e = new FileSystemException(path.toString(), null,
		        "The filename, directory name, or volume label syntax is incorrect");

		assertThat(LocalStorageService.isFileNameTooLong(e, path), is(true));
	}
}
