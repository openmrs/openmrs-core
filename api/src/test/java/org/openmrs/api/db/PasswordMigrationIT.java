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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.util.Security;
import org.springframework.beans.factory.annotation.Autowired;

public class PasswordMigrationIT extends PasswordMigrationTestSupport {

	private static final String LEGACY_SHA512 = "f1feccee0f5b7fa1ff89628d020618677606906ee67c398d285b7b4fcf913989d71ccdeb4e542c70d1474bfb45a2440f2dba543a70dcade5123098b3b94142c5";

	private static final String DATASET = "org/openmrs/api/db/include/legacyPasswordMigrationDataSet.xml";

	@Autowired
	private ContextDAO contextDAO;

	@Test
	public void shouldUpgradeLegacySha512HashOnSuccessfulLogin() {
		executeDataSet(DATASET);
		useArgon2Encoder();

		String before = storedPassword(1);
		assertEquals(LEGACY_SHA512, before);
		assertTrue(Security.needsUpgrade(before));

		Context.logout();
		assertNotNull(contextDAO.authenticate("admin", "test"));
		String after = storedPassword(1);
		assertTrue(after.startsWith("{argon2}$argon2id$"), "expected an Argon2 hash, got: " + after);
		assertTrue(passwordEncoder.matches("test" + LEGACY_SALT, after));
		assertFalse(Security.needsUpgrade(after));

		Context.logout();
		assertNotNull(contextDAO.authenticate("admin", "test"));
		assertEquals(after, storedPassword(1));
	}

	@Test
	public void shouldVerifyLegacySha1HashWhenArgon2IsConfigured() {
		executeDataSet(DATASET);
		useArgon2Encoder();

		assertTrue(Security.checkPassword(storedPassword(509), "test" + LEGACY_SALT));
	}

	@Test
	public void shouldWriteArgon2HashForNewUser() {
		useArgon2Encoder();

		User user = createUser("argon2new", "Openmr5xy");
		String hash = storedPassword(user.getUserId());
		assertTrue(hash.startsWith("{argon2}$argon2id$"), "expected an Argon2 hash, got: " + hash);
		assertTrue(Security.checkPassword(hash, "Openmr5xy" + storedSalt(user.getUserId())));
	}

	@Test
	public void shouldWriteArgon2HashWhenPasswordChanges() {
		User user = createUser("argon2change", "Openmr5xy");
		String before = storedPassword(user.getUserId());
		useArgon2Encoder();

		Context.getUserService().changePassword(user, null, "Changed5xy");
		String after = storedPassword(user.getUserId());
		assertNotEquals(before, after);
		assertTrue(after.startsWith("{argon2}$argon2id$"), "expected an Argon2 hash, got: " + after);
		assertTrue(Security.checkPassword(after, "Changed5xy" + storedSalt(user.getUserId())));
	}

	@Test
	public void shouldIssueAndExpireBootstrapPassword() {
		Properties originalProperties = Context.getRuntimeProperties();
		Properties bootstrapProperties = new Properties();
		bootstrapProperties.putAll(originalProperties);
		bootstrapProperties.setProperty("openmrs.bootstrap.pepper", "integration-test-pepper");
		bootstrapProperties.setProperty("openmrs.bootstrap.iterations", "1000");
		Context.setRuntimeProperties(bootstrapProperties);
		try {
			User user = createUser("argon2bootstrap", "Openmr5xy");
			String bootstrapPassword = Context.getUserService().generateBootstrapPassword(user);
			assertNotNull(bootstrapPassword);
			assertTrue(Context.getUserService().validateBootstrapPassword(user, bootstrapPassword));

			Context.getUserService().forcePasswordChange(user);
			assertFalse(Context.getUserService().validateBootstrapPassword(user, bootstrapPassword));
		}
		finally {
			Context.setRuntimeProperties(originalProperties);
		}
	}
}
