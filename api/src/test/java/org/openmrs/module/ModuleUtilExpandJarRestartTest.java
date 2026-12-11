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
 * Tests {@link ModuleUtil#expandJar(File, File, String, boolean)} when the files it expands already exist, as
 * they do when a module is restarted: the lib cache folder of the module is reused, and on Windows the jars of the
 * previous module instance cannot be deleted because its class loader is never closed.
 */
public class ModuleUtilExpandJarRestartTest {

	private static final String LIB_JAR_ENTRY = "lib/dependency.jar";

	@TempDir
	File tempDir;

	/**
	 * @see ModuleUtil#expandJar(File, File, String, boolean)
	 */
	@Test
	public void expandJar_shouldReplaceAFileThatIsStillOpenInAClassLoader() throws Exception {
		byte[] oldLib = jarBytes("old.txt", "old");
		byte[] newLib = jarBytes("new.txt", "new");
		File omod = createOmod(newLib);
		File folder = new File(tempDir, "cache");
		File expandedLib = new File(folder, LIB_JAR_ENTRY);
		Files.createDirectories(expandedLib.getParentFile().toPath());
		Files.write(expandedLib.toPath(), oldLib);

		// like the class loader of a stopped module: it has the jar open and is never closed
		URLClassLoader previousModuleClassLoader = new URLClassLoader(new URL[] { expandedLib.toURI().toURL() }, null);
		try {
			assertNotNull(previousModuleClassLoader.getResource("old.txt"));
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

	/**
	 * @see ModuleUtil#expandJar(File, File, String, boolean)
	 */
	@Test
	public void expandJar_shouldReplaceAFileWithDifferentContent() throws Exception {
		byte[] newLib = jarBytes("new.txt", "new");
		File omod = createOmod(newLib);
		File folder = new File(tempDir, "cache");
		File expandedLib = new File(folder, LIB_JAR_ENTRY);
		Files.createDirectories(expandedLib.getParentFile().toPath());
		Files.write(expandedLib.toPath(), jarBytes("old.txt", "old"));

		ModuleUtil.expandJar(omod, folder, "lib", true);

		assertArrayEquals(newLib, Files.readAllBytes(expandedLib.toPath()));
		assertEquals(1, expandedLib.getParentFile().list().length, "no temporary files should be left behind");
	}

	/**
	 * @see ModuleUtil#expandJar(File, File, String, boolean)
	 */
	@Test
	public void expandJar_shouldNotRewriteAFileThatAlreadyHasTheSameContent() throws Exception {
		byte[] lib = jarBytes("lib.txt", "lib");
		File omod = createOmod(lib);
		File folder = new File(tempDir, "cache");
		File expandedLib = new File(folder, LIB_JAR_ENTRY);

		ModuleUtil.expandJar(omod, folder, "lib", true);
		long inThePast = 1_000_000_000_000L;
		assertEquals(true, expandedLib.setLastModified(inThePast));

		ModuleUtil.expandJar(omod, folder, "lib", true);

		assertEquals(inThePast / 1000, expandedLib.lastModified() / 1000, "the existing file should not be replaced");
		assertArrayEquals(lib, Files.readAllBytes(expandedLib.toPath()));
		assertEquals(1, expandedLib.getParentFile().list().length, "no temporary files should be left behind");
	}

	/**
	 * @see ModuleUtil#expandJar(File, File, String, boolean)
	 */
	@Test
	public void expandJar_shouldExpandFilesWithNamesCloseToTheFileSystemLimit() throws Exception {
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

		ModuleUtil.expandJar(omod, folder, name.toString(), true);

		assertEquals("var a = 1;", new String(Files.readAllBytes(new File(folder, name.toString()).toPath()), "UTF-8"));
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
