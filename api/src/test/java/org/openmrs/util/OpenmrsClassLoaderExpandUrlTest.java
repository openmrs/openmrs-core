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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that {@link OpenmrsClassLoader#expandURL(URL, File)} never hands out a file that is still being
 * written. Module resources (e.g. the javascript files served by the uiframework ResourceServlet) are
 * expanded from the module jar into the lib cache on the first request. Concurrent first requests for the
 * same resource used to get the half-written file, and so a truncated response.
 */
public class OpenmrsClassLoaderExpandUrlTest {

	private static final String ENTRY_NAME = "web/module/resources/scripts/big.js";

	// large enough that writing it takes much longer than checking whether it exists
	private static final int ENTRY_SIZE = 16 * 1024 * 1024;

	@TempDir
	File tempDir;

	private URL entryUrl;

	@BeforeEach
	public void createJarWithLargeEntry() throws IOException {
		File jar = new File(tempDir, "module.jar");
		byte[] content = new byte[ENTRY_SIZE];
		// random content so that it doesn't compress to almost nothing and takes a while to inflate
		new Random(42).nextBytes(content);
		try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
			out.putNextEntry(new JarEntry(ENTRY_NAME));
			out.write(content);
			out.closeEntry();
		}
		entryUrl = new URL("jar:" + jar.toURI().toURL() + "!/" + ENTRY_NAME);
	}

	/**
	 * @see OpenmrsClassLoader#expandURL(URL, File)
	 */
	@Test
	public void expandURL_shouldNotReturnAFileThatIsStillBeingExpandedByAnotherThread() throws Exception {
		for (int attempt = 0; attempt < 3; attempt++) {
			final File cacheFolder = Files.createDirectory(new File(tempDir, "cache-" + attempt).toPath()).toFile();
			final File expandedFile = new File(cacheFolder, ENTRY_NAME);
			final AtomicReference<Throwable> writerFailure = new AtomicReference<>();

			// the first request for the resource expands it
			Thread firstRequest = new Thread(() -> {
				try {
					OpenmrsClassLoader.expandURL(entryUrl, cacheFolder);
				}
				catch (Throwable t) {
					writerFailure.set(t);
				}
			});
			firstRequest.start();

			// a second request arrives as soon as the first one has started to expand the resource
			while (!expandedFile.exists() && firstRequest.isAlive()) {
				Thread.yield();
			}
			URL secondResult = OpenmrsClassLoader.expandURL(entryUrl, cacheFolder);

			assertNotNull(secondResult);
			assertEquals(ENTRY_SIZE, new File(secondResult.toURI()).length(),
			    "the second request must not get a partly written file");

			firstRequest.join();
			assertEquals(null, writerFailure.get());
			assertEquals(ENTRY_SIZE, expandedFile.length());
		}
	}

	/**
	 * @see OpenmrsClassLoader#expandURL(URL, File)
	 */
	@Test
	public void expandURL_shouldWorkWhenSeveralThreadsExpandTheSameResourceAtTheSameTime() throws Exception {
		final int threads = 4;
		final File cacheFolder = Files.createDirectory(new File(tempDir, "cache-concurrent").toPath()).toFile();
		final File expandedFile = new File(cacheFolder, ENTRY_NAME);
		final CyclicBarrier start = new CyclicBarrier(threads + 1);
		final List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<Throwable>());
		final List<Long> observedLengths = java.util.Collections.synchronizedList(new ArrayList<Long>());
		
		List<Thread> writers = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			Thread writer = new Thread(() -> {
				try {
					start.await();
					URL result = OpenmrsClassLoader.expandURL(entryUrl, cacheFolder);
					assertNotNull(result);
					observedLengths.add(new File(result.toURI()).length());
				}
				catch (Throwable t) {
					failures.add(t);
				}
			});
			writers.add(writer);
			writer.start();
		}
		
		// a reader that keeps looking at the target while the writers are working
		final AtomicBoolean done = new AtomicBoolean(false);
		Thread reader = new Thread(() -> {
			while (!done.get()) {
				if (expandedFile.exists()) {
					observedLengths.add(expandedFile.length());
				}
				Thread.yield();
			}
		});
		reader.start();
		start.await();
		for (Thread writer : writers) {
			writer.join();
		}
		done.set(true);
		reader.join();
		
		assertEquals(new ArrayList<Throwable>(), failures);
		assertTrue(!observedLengths.isEmpty());
		for (Long length : observedLengths) {
			assertEquals(ENTRY_SIZE, length.longValue(), "the file must only be visible once it is complete");
		}
		assertEquals(ENTRY_SIZE, expandedFile.length());
		assertEquals(1, expandedFile.getParentFile().list().length, "no temporary files should be left behind");
	}
	
	/**
	 * @see OpenmrsClassLoader#expandURL(URL, File)
	 */
	@Test
	public void expandURL_shouldLeaveOnlyTheExpandedFileInTheCacheFolder() throws Exception {
		File cacheFolder = Files.createDirectory(new File(tempDir, "cache").toPath()).toFile();

		OpenmrsClassLoader.expandURL(entryUrl, cacheFolder);

		File[] files = new File(cacheFolder, "web/module/resources/scripts").listFiles();
		assertNotNull(files);
		assertEquals(1, files.length, "no temporary files should be left behind");
		assertEquals("big.js", files[0].getName());
	}
}
