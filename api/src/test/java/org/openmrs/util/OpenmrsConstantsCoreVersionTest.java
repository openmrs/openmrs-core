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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the core version that startup compares with the stored core.version global property, with
 * {@link OpenmrsConstants} loaded from a jar whose manifest is shaped like the one api/pom.xml
 * writes into openmrs-api.jar. Tests otherwise load it from target/classes, which has no manifest,
 * so they cannot see the version a packaged war reports.
 */
public class OpenmrsConstantsCoreVersionTest {

	/**
	 * Starts logging before OpenmrsConstants is first loaded: run alone, this test would otherwise
	 * initialise OpenmrsConstants first, whose logger set-up reads one of its own constants before it
	 * is assigned.
	 */
	private static final Logger log = LoggerFactory.getLogger(OpenmrsConstantsCoreVersionTest.class);

	private static final String CONSTANTS_CLASS = "org/openmrs/util/OpenmrsConstants.class";

	@TempDir
	Path tempDir;

	@Test
	public void isCoreVersionChanged_shouldTellBuildsOfTheSameVersionApartInAPackagedWar() throws Exception {
		String numericOnlyVersion = OpenmrsConstants.getOpenmrsProperty("openmrs.version.shortnumericonly");
		String buildVersion = OpenmrsConstants.getOpenmrsProperty("openmrs.version.short");
		assertNotEquals(numericOnlyVersion, buildVersion);

		try (URLClassLoader loader = new ChildFirstLoader(packagedApiJar(numericOnlyVersion))) {
			Class<?> constants = Class.forName("org.openmrs.util.OpenmrsConstants", true, loader);
			assertEquals(loader, constants.getClassLoader());
			// the jar reproduces a packaged war: the short version is the numeric-only manifest value
			assertEquals(numericOnlyVersion, constants.getField("OPENMRS_VERSION_SHORT").get(null));

			// stored by a war of this version built before core.version carried the commit
			assertTrue(isCoreVersionChanged(constants, numericOnlyVersion));
			// stored by a war of this version built from another commit
			assertTrue(isCoreVersionChanged(constants, numericOnlyVersion + "-0ther0"));
			// stored by this build
			assertFalse(isCoreVersionChanged(constants, buildVersion));
		}
	}

	private static boolean isCoreVersionChanged(Class<?> constants, String storedCoreVersion) throws Exception {
		return (Boolean) constants.getMethod("isCoreVersionChanged", String.class).invoke(null, storedCoreVersion);
	}

	/**
	 * @return a jar holding OpenmrsConstants, with the org/openmrs/util/ manifest section api/pom.xml
	 *         writes
	 */
	private URL packagedApiJar(String specificationVersion) throws IOException {
		Manifest manifest = new Manifest();
		manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
		Attributes util = new Attributes();
		util.put(Attributes.Name.SPECIFICATION_VERSION, specificationVersion);
		util.put(Attributes.Name.SPECIFICATION_VENDOR, OpenmrsConstants.getOpenmrsProperty("openmrs.version.long"));
		manifest.getEntries().put("org/openmrs/util/", util);

		Path jar = tempDir.resolve("openmrs-api.jar");
		try (OutputStream out = Files.newOutputStream(jar); JarOutputStream jarOut = new JarOutputStream(out, manifest)) {
			jarOut.putNextEntry(new JarEntry(CONSTANTS_CLASS));
			try (InputStream in = getClass().getClassLoader().getResourceAsStream(CONSTANTS_CLASS)) {
				IOUtils.copy(in, jarOut);
			}
			jarOut.closeEntry();
		}
		return jar.toUri().toURL();
	}

	/**
	 * Loads OpenmrsConstants from the jar and everything else, openmrs.properties included, from the
	 * test class path.
	 */
	private static class ChildFirstLoader extends URLClassLoader {

		private static final String UTIL_PACKAGE = "org.openmrs.util";

		private Package utilPackage;

		ChildFirstLoader(URL jar) {
			super(new URL[] { jar }, OpenmrsConstantsCoreVersionTest.class.getClassLoader());
		}

		/**
		 * Java 8 looks a package up in the parent loaders first, which would give OpenmrsConstants the
		 * test class path's org.openmrs.util, without the jar's manifest, so keep the one defined here
		 */
		@Override
		protected Package getPackage(String name) {
			return UTIL_PACKAGE.equals(name) ? utilPackage : super.getPackage(name);
		}

		@Override
		protected Package definePackage(String name, Manifest man, URL url) {
			Package p = super.definePackage(name, man, url);
			if (UTIL_PACKAGE.equals(name)) {
				utilPackage = p;
			}
			return p;
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			synchronized (getClassLoadingLock(name)) {
				if ("org.openmrs.util.OpenmrsConstants".equals(name)) {
					Class<?> c = findLoadedClass(name);
					if (c == null) {
						c = findClass(name);
					}
					return c;
				}
				return super.loadClass(name, resolve);
			}
		}
	}
}
