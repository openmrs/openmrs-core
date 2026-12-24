/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ContextAuthenticationException;
import org.openmrs.test.jupiter.BaseContextSensitiveNonTransactionalTest;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.openmrs.util.Security;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class UserServiceConcurrencyIT extends BaseContextSensitiveNonTransactionalTest {

	@Autowired
	private UserService userService;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@AfterEach
	public void deleteCommittedData() {
		deleteAllData();
	}

	@Test
	public void changePasswordUsingActivationKey_shouldRejectAKeyAnUncommittedResetHasUsed() throws Exception {
		String key = "h4ph0fpNzQCIPSw8plJI";
		try (PreparedStatement ps = getConnection()
		        .prepareStatement("update users set activation_key = ? where user_id = 502")) {
			ps.setString(1, Security.encodeString(key) + ":" + (System.currentTimeMillis() + 600000));
			ps.executeUpdate();
		}
		getConnection().commit();

		CompletableFuture<Throwable> second = new TransactionTemplate(transactionManager).execute(status -> {
			userService.changePasswordUsingActivationKey(key, "Passw0rdOne");
			CompletableFuture<Throwable> overlapping = CompletableFuture.supplyAsync(() -> {
				Context.openSession();
				Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
				try {
					userService.changePasswordUsingActivationKey(key, "Passw0rdTwo");
					return null;
				} catch (Throwable t) {
					return t;
				} finally {
					Context.closeSession();
				}
			});
			assertThrows(TimeoutException.class, () -> overlapping.get(1, TimeUnit.SECONDS));
			return overlapping;
		});
		assertInstanceOf(InvalidActivationKeyException.class, second.get(30, TimeUnit.SECONDS));
	}

	@Test
	public void changePasswordUsingSecretAnswer_shouldCountTheWrongAnswersItRejects() {
		User user = setSecretAnswerOfUser502();

		Context.logout();
		for (int i = 0; i < 5; i++) {
			assertThrows(InvalidSecretAnswerException.class,
			    () -> userService.changePasswordUsingSecretAnswer(user, "wrong answer", "Passw0rdOne"));
		}

		// each rejection committed its count, so the right answer is now refused too
		assertThrows(InvalidSecretAnswerException.class,
		    () -> userService.changePasswordUsingSecretAnswer(user, "answer", "Passw0rdOne"));
	}

	@Test
	public void isSecretAnswer_shouldLockOutAtTheLimitForConcurrentWrongAnswers() throws Exception {
		User user = setSecretAnswerOfUser502();
		int guesses = 10;
		CountDownLatch start = new CountDownLatch(1);

		List<CompletableFuture<Boolean>> results = new ArrayList<>();
		for (int i = 0; i < guesses; i++) {
			String guess = "wrong answer " + i;
			results.add(CompletableFuture.supplyAsync(() -> {
				Context.openSession();
				try {
					start.await();
					return userService.isSecretAnswer(user, guess);
				} catch (InterruptedException e) {
					throw new IllegalStateException(e);
				} finally {
					Context.closeSession();
				}
			}));
		}
		start.countDown();
		for (CompletableFuture<Boolean> result : results) {
			assertFalse(result.get(30, TimeUnit.SECONDS));
		}

		Context.addProxyPrivilege(PrivilegeConstants.MANAGE_USER_SECURITY_STATE);
		try {
			// answers are checked one at a time, so none is compared or counted once the lockout starts
			assertEquals("5",
			    userService.getSecurityState(user, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS));
			assertNotNull(
			    userService.getSecurityState(user, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP));
		} finally {
			Context.removeProxyPrivilege(PrivilegeConstants.MANAGE_USER_SECURITY_STATE);
		}
		assertFalse(userService.isSecretAnswer(user, "answer"));
	}

	@Test
	public void isSecretAnswer_shouldKeepTheLimitWhenALoginFollowsAFailedOne() {
		User user = userService.getUser(502);
		userService.changePassword(user, null, "Passw0rdOne");
		userService.changeQuestionAnswer(user, "question", "answer");
		String username = user.getSystemId();
		Context.logout();
		for (int i = 0; i < 5; i++) {
			assertFalse(userService.isSecretAnswer(user, "wrong answer"));
		}

		// a failed login leaves login attempts behind, which the next successful login clears
		assertThrows(ContextAuthenticationException.class, () -> Context.authenticate(username, "not the password"));
		Context.authenticate(username, "Passw0rdOne");
		Context.logout();

		assertFalse(userService.isSecretAnswer(user, "answer"));
	}

	private User setSecretAnswerOfUser502() {
		User user = userService.getUser(502);
		userService.changeQuestionAnswer(user, "question", "answer");
		return user;
	}
}
