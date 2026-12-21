/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.util.Security;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

public class PasswordMigrationPerformanceIT extends PasswordMigrationTestSupport {

	private static final Logger log = LoggerFactory.getLogger(PasswordMigrationPerformanceIT.class);

	private static final String PASSWORD = "Openmr5xy";

	@Autowired
	private ContextDAO contextDAO;

	@Test
	public void shouldUpgradeManyLegacyHashesWithinTheConfiguredBudget() {
		int userCount = Math.max(1, Integer.getInteger("password.migration.users", 100));
		long maxDurationMs = Long.getLong("password.migration.maxMs", 60000L);
		List<User> users = new ArrayList<>();
		useLegacyEncoder();
		for (int i = 0; i < userCount; i++) {
			users.add(createUser("perfuser" + i, PASSWORD));
			assertFalse(storedPassword(users.get(i).getUserId()).startsWith("{argon2}"),
					"performance fixture must start with a legacy hash");
		}

		useArgon2Encoder();
		for (User user : users) {
			assertTrue(Security.needsUpgrade(storedPassword(user.getUserId())),
					"performance fixture must need a hash upgrade before timing");
		}
		Context.logout();

		long started = System.nanoTime();
		for (User user : users) {
			assertNotNull(contextDAO.authenticate(user.getUsername(), PASSWORD));
			String hash = storedPassword(user.getUserId());
			assertTrue(hash.startsWith("{argon2}$argon2id$"), "expected an Argon2 hash, got: " + hash);
			Context.logout();
		}
		long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

		log.info("Upgraded {} legacy password hashes in {} ms ({} ms per user)", userCount, elapsedMs,
				elapsedMs / userCount);
		assertTrue(elapsedMs <= maxDurationMs,
				"migrating " + userCount + " users took " + elapsedMs + " ms, budget was " + maxDurationMs + " ms");
	}
}
