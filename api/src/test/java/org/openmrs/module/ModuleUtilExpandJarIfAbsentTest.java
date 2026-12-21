/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests {@link ModuleUtil#expandJarIfAbsent(File, File, String, boolean)}, and that
 * {@link ModuleUtil#expandJar(File, File, String, boolean)}, which is used to expand the lib folder when a module
 * is started or restarted, still overwrites the files that exist already.
 */
public class ModuleUtilExpandJarIfAbsentTest {

	private static final String LIB_JAR_ENTRY = "lib/dependency.jar";

	@TempDir
	File tempDir;

	/**
	 * @see ModuleUtil#expandJarIfAbsent(File, File, String, boolean)
	 */
	@Test
	public void expandJarIfAbsent_shouldExpandAFileThatDoesNotExist() throws Exception {
		byte[] lib = jarBytes("lib.txt", "lib");
		File omod = createOmod(lib);
		File folder = new File(tempDir, "cache");

		ModuleUtil.expandJarIfAbsent(omod, folder, "lib", true);

		File expandedLib = new File(folder, LIB_JAR_ENTRY);
		assertArrayEquals(lib, Files.readAllBytes(expandedLib.toPath()));
		assertEquals(1, expandedLib.getParentFile().list().length, "no temporary files should be left behind");
	}

	/**
	 * @see ModuleUtil#expandJarIfAbsent(File, File, String, boolean)
	 */
	@Test
	public void expandJarIfAbsent_shouldNotReplaceAFileThatExistsAlready() throws Exception {
		File omod = createOmod(jarBytes("new.txt", "new"));
		File folder = new File(tempDir, "cache");
		File expandedLib = new File(folder, LIB_JAR_ENTRY);
		byte[] existing = jarBytes("old.txt", "old");
		Files.createDirectories(expandedLib.getParentFile().toPath());
		Files.write(expandedLib.toPath(), existing);

		ModuleUtil.expandJarIfAbsent(omod, folder, "lib", true);

		assertArrayEquals(existing, Files.readAllBytes(expandedLib.toPath()));
		assertEquals(1, expandedLib.getParentFile().list().length, "no temporary files should be left behind");
	}

	/**
	 * @see ModuleUtil#expandJarIfAbsent(File, File, String, boolean)
	 */
	@Test
	public void expandJarIfAbsent_shouldNotFailIfTheFileIsStillOpenInAClassLoader() throws Exception {
		byte[] lib = jarBytes("lib.txt", "lib");
		File omod = createOmod(lib);
		File folder = new File(tempDir, "cache");
		File expandedLib = new File(folder, LIB_JAR_ENTRY);
		Files.createDirectories(expandedLib.getParentFile().toPath());
		Files.write(expandedLib.toPath(), lib);

		// like the class loader of a stopped module: it has the jar open and is never closed
		URLClassLoader openLoader = new URLClassLoader(new URL[] { expandedLib.toURI().toURL() }, null);
		try {
			try (InputStream in = openLoader.getResourceAsStream("lib.txt")) {
				assertNotNull(in);
				in.read();
			}

			ModuleUtil.expandJarIfAbsent(omod, folder, "lib", true);

			assertArrayEquals(lib, Files.readAllBytes(expandedLib.toPath()));
			assertEquals(1, expandedLib.getParentFile().list().length, "no temporary files should be left behind");
		}
		finally {
			openLoader.close();
		}
	}

	/**
	 * @see ModuleUtil#expandJarIfAbsent(File, File, String, boolean)
	 */
	@Test
	public void expandJarIfAbsent_shouldExpandFilesWithNamesCloseToTheFileSystemLimit() throws Exception {
		// the path would be too long for the default limit of Windows (260 characters)
		assumeFalse(System.getProperty("os.name").toLowerCase().contains("windows"));
		StringBuilder name = new StringBuilder("web/module/resources/");
		for (int i = 0; i < 235; i++) {
			name.append('a');
		}
		name.append(".js");
		File omod = new File(tempDir, "module.omod");
		try (JarOutputStream out = new JarOutputStream(new FileOutputStream(omod))) {
			out.putNextEntry(new JarEntry(name.toString()));
			out.write("var a = 1;".getBytes("UTF-8"));
			out.closeEntry();
		}
		File folder = new File(tempDir, "cache");

		ModuleUtil.expandJarIfAbsent(omod, folder, name.toString(), true);

		assertEquals("var a = 1;", new String(Files.readAllBytes(new File(folder, name.toString()).toPath()), "UTF-8"));
	}

	/**
	 * @see ModuleUtil#expandJarIfAbsent(File, File, String, boolean)
	 */
	@Test
	public void expandJarIfAbsent_shouldThrowExceptionForZipSlipAttack() throws Exception {
		File omod = new File(tempDir, "evil.omod");
		try (JarOutputStream out = new JarOutputStream(new FileOutputStream(omod))) {
			out.putNextEntry(new JarEntry("../evil.txt"));
			out.write("evil".getBytes("UTF-8"));
			out.closeEntry();
		}
		File folder = Files.createDirectory(new File(tempDir, "cache").toPath()).toFile();

		assertThrows(UnsupportedOperationException.class, () -> ModuleUtil.expandJarIfAbsent(omod, folder, null, true));
		assertEquals(false, new File(tempDir, "evil.txt").exists());
	}

	/**
	 * The lib folder is expanded with expandJar when a module is started or restarted, and has to replace the
	 * jars of the previous instance of the module, which may still be open on Windows.
	 *
	 * @see ModuleUtil#expandJar(File, File, String, boolean)
	 */
	@Test
	public void expandJar_shouldStillReplaceAFileThatIsStillOpenInAClassLoader() throws Exception {
		byte[] newLib = jarBytes("new.txt", "new");
		File omod = createOmod(newLib);
		File folder = new File(tempDir, "cache");
		File expandedLib = new File(folder, LIB_JAR_ENTRY);
		Files.createDirectories(expandedLib.getParentFile().toPath());
		Files.write(expandedLib.toPath(), jarBytes("old.txt", "old"));

		URLClassLoader previousModuleClassLoader = new URLClassLoader(new URL[] { expandedLib.toURI().toURL() }, null);
		try {
			try (InputStream in = previousModuleClassLoader.getResourceAsStream("old.txt")) {
				assertNotNull(in);
				in.read();
			}

			ModuleUtil.expandJar(omod, folder, "lib", true);

			assertArrayEquals(newLib, Files.readAllBytes(expandedLib.toPath()));
		}
		finally {
			previousModuleClassLoader.close();
		}
	}

	private File createOmod(byte[] libJar) throws IOException {
		File omod = new File(tempDir, "module.omod");
		try (JarOutputStream out = new JarOutputStream(new FileOutputStream(omod))) {
			out.putNextEntry(new JarEntry(LIB_JAR_ENTRY));
			out.write(libJar);
			out.closeEntry();
		}
		return omod;
	}

	private byte[] jarBytes(String entryName, String content) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (JarOutputStream out = new JarOutputStream(bytes)) {
			out.putNextEntry(new JarEntry(entryName));
			out.write(content.getBytes("UTF-8"));
			out.closeEntry();
		}
		return bytes.toByteArray();
	}
}
