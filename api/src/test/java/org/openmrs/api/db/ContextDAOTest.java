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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.User;
import org.openmrs.UserSessionListener;
import org.openmrs.api.UserService;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ContextAuthenticationException;
import org.openmrs.api.db.hibernate.HibernateContextDAO;
import org.openmrs.logging.MemoryAppender;
import org.openmrs.spring.OpenmrsDelegatingPasswordEncoder;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.openmrs.util.Security;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * This class tests the {@link ContextDAO} linked to from the Context. Currently that file is the
 * {@link HibernateContextDAO}.<br>
 * <br>
 * So far we have thoroughly analyzed:
 * <ul>
 * <li>public User authenticate(String, String) on 21/Aug/2008</li>
 * </ul>
 */
public class ContextDAOTest extends BaseContextSensitiveTest {
	
	private ContextDAO dao = null;

	@Autowired
	private SessionFactory sessionFactory;

	private final AtomicInteger standInEncodes = new AtomicInteger();
	
	@Resource(name = "testUserSessionListener")
	TestUserSessionListener testUserSessionListener;
  
	/**
	 * Run this before each unit test in this class. The "@Before" method in
	 * {@link BaseContextSensitiveTest} is run right before this method.
	 * 
	 * @throws Exception
	 */
	@BeforeEach
	public void runExtraSetup() {
		executeDataSet("org/openmrs/api/db/include/contextDAOTest.xml");
		Context.addProxyPrivilege(PrivilegeConstants.MANAGE_USER_SECURITY_STATE);

		if (dao == null) {
			// fetch the dao from the spring application context
			// this bean name matches the name in /metadata/spring/applicationContext-service.xml
			dao = (ContextDAO) applicationContext.getBean("contextDAO");
		}
	}
	
	/**
	 * Methods in this class might authenticate with a different user, so log that user out after
	 * this whole junit class is done.
	 */
	@AfterEach
	public void removeProxyPrivilege() {
		Context.removeProxyPrivilege(PrivilegeConstants.MANAGE_USER_SECURITY_STATE);
	}

	@AfterAll
	public static void logOutAfterThisTest() {
		Context.logout();
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldAuthenticateGivenUsernameAndPassword() {
		User u = dao.authenticate("admin", "test");
		assertEquals("admin", u.getUsername(), "Should be the admin user");
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldAuthenticateGivenSystemIdAndPassword() {
		User u = dao.authenticate("1-8", "test");
		assertEquals("1-8", u.getSystemId(), "Should be the 1-8 user");
	}
	
	/**
	 * Fixed bug #982
	 * 
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldAuthenticateGivenSystemIdWithoutHyphenAndPassword() {
		User u = dao.authenticate("18", "test");
		assertEquals("1-8", u.getSystemId(), "Should be the 1-8 user");
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenUsernameAndIncorrectPassword() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenSystemIdAndIncorrectPassword() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("1-8", "wrong"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenIncorrectUsername() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("administrator", "test"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenIncorrectSystemId() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("1-9", "test"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenNullLogin() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate(null, "test"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenEmptyLogin() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("", "test"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateWhenPasswordInDatabaseIsNull() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", null));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenNonNullPasswordWhenPasswordInDatabaseIsNull() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("nullpassword", "password"));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateGivenNullPasswordWhenPasswordInDatabaseIsNull() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("nullpassword", null));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldNotAuthenticateWhenPasswordInDatabaseIsEmpty() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("emptypassword", ""));
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test()
	public void authenticate_shouldGiveIdenticalErrorMessagesBetweenUsernameAndPasswordMismatch() {
		User user = dao.authenticate("admin", "test");
		assertNotNull(user, "This test depends on there being an admin:test user");
		
		String invalidUsernameErrorMessage = null;
		String invalidPasswordErrorMessage = null;
		
		try {
			dao.authenticate("some invalid username", "and an invalid password");
		}
		catch (ContextAuthenticationException authException) {
			invalidUsernameErrorMessage = authException.getMessage();
			invalidUsernameErrorMessage = invalidUsernameErrorMessage.replace("some invalid username", "");
		}
		
		try {
			// a valid username but an invalid password for that user
			dao.authenticate("admin", "and an invalid password");
		}
		catch (ContextAuthenticationException authException) {
			invalidPasswordErrorMessage = authException.getMessage();
			invalidPasswordErrorMessage = invalidPasswordErrorMessage.replace("admin", "");
		}
		
		assertEquals(invalidUsernameErrorMessage, invalidPasswordErrorMessage);
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldLockoutUserAfterEightFailedAttempts() {
		setMaxFailedLoginBackoffSeconds(0);
		// logout after the base setup
		Context.logout();
		
		// we rely on being able to log in as admin/test in this unittest
		// we must do the "improper" try/catch block here because the whole 
		// test is expected to throw and exception at the end
		try {
			dao.authenticate("admin", "test");
		}
		catch (ContextAuthenticationException authException) {
			fail("There must be an admin:test user for this test to run properly");
		}
		Context.logout();
		
		for (int x = 1; x <= 7; x++) {
			// try to authenticate with a proper 
			try {
				dao.authenticate("admin", "not the right password");
				fail("Not sure why this username/password combo worked");
			}
			catch (ContextAuthenticationException authException) {
				// pass
			}
		}
		
		// those were the first seven, now the eighth request
		// (with the same user and right pw) should fail
		dao.authenticate("admin", "test");
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldAuthenticateWithCorrectPasswordAfterTheLockoutWindowExpires() {
		lockOutAdminSixMinutesAgo();

		User user = dao.authenticate("admin", "test");

		assertNull(Context.getUserService().getSecurityState(user, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP));
	}

	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldCountFailedAttemptsFromOneAgainAfterTheLockoutWindowExpires() {
		lockOutAdminSixMinutesAgo();

		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));

		assertEquals("1", Context.getUserService().getSecurityState(Context.getUserService().getUser(1),
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
	}

	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldRecordNoCreatorForTheLoginAttemptsEntry() {
		Context.logout();
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));

		assertNull(
		    sessionFactory.getCurrentSession()
		            .createNativeQuery("select creator from user_security_state where user_id = 1 and property = ?1")
		            .setParameter(1, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS).getSingleResult());
	}

	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldFailNormallyWhenTheLoginAttemptsEntryDoesNotHoldANumber() {
		Context.getUserService().saveSecurityState(Context.getUserService().getUser(1),
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "junk");

		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
	}

	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldResetTheLoginAttemptsEntryWhenItDoesNotHoldANumber() {
		User admin = Context.getUserService().getUser(1);
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "junk");

		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));

		assertEquals("1",
		    Context.getUserService().getSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
	}

	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldRemoveTheLockoutTimestampEntryWhenItDoesNotHoldANumber() {
		User admin = Context.getUserService().getUser(1);
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP, "junk");

		dao.authenticate("admin", "test");

		assertNull(Context.getUserService().getSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP));
	}

	@Test
	public void authenticate_shouldStoreTheExponentialBackoffInTheSecurityStateStore() {
		setMaxFailedLoginBackoffSeconds(60);
		User admin = getAdmin();
		long[] expectedDelays = { 0L, 1000L, 2000L, 4000L };
		
		for (int i = 0; i < expectedDelays.length; i++) {
			long before = System.currentTimeMillis();
			assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
			long after = System.currentTimeMillis();
			String deadline = Context.getUserService().getSecurityState(admin,
			    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
			
			if (expectedDelays[i] == 0) {
				assertNull(deadline, "failure " + (i + 1) + " must not start a back-off");
			} else {
				long storedDeadline = Long.parseLong(deadline);
				assertTrue(storedDeadline >= before + expectedDelays[i]
				        && storedDeadline <= after + expectedDelays[i],
				    "failure " + (i + 1) + " stored a back-off of " + (storedDeadline - before) + " ms");
				Context.getUserService().deleteSecurityState(admin,
				    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
			}
		}
		
		assertEquals(String.valueOf(expectedDelays.length), Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
		assertNoLegacyBackoffProperty();
	}
	
	@Test
	public void authenticate_shouldRejectAttemptsBeforeTheBackoffExpiresWithoutChangingSecurityState() {
		setMaxFailedLoginBackoffSeconds(60);
		User admin = getAdmin();
		String deadline = String.valueOf(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1));
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "2");
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP, deadline);
		
		ContextAuthenticationException refused = assertThrows(ContextAuthenticationException.class,
		    () -> dao.authenticate("admin", "test"));
		ContextAuthenticationException unknownUser = assertThrows(ContextAuthenticationException.class,
		    () -> dao.authenticate("some invalid username", "test"));
		assertEquals(unknownUser.getMessage().replace("some invalid username", ""),
		    refused.getMessage().replace("admin", ""),
		    "A refusal must read like an unknown username, or it reveals which usernames exist");
		
		assertEquals("2", Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
		assertEquals(deadline, Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP));
		assertNoLegacyBackoffProperty();
	}
	
	@Test
	public void authenticate_shouldRejectTheCorrectPasswordWithinTheBackoffStartedByAFailedAttempt() {
		setMaxFailedLoginBackoffSeconds(8);
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "4");
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
		
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "test"));
		assertEquals("5", Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
	}
	
	@Test
	public void authenticate_shouldClearTheBackoffAndAttemptsAfterSuccessfulLogin() {
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "2");
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
		    String.valueOf(System.currentTimeMillis() - 1));
		
		assertEquals("admin", dao.authenticate("admin", "test").getUsername());
		
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
		assertNoLegacyBackoffProperty();
	}
	
	@Test
	public void authenticate_shouldClearTheAttemptsAfterSuccessfulLoginWhenNoBackoffIsStored() {
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
		assertEquals("1", Context.getUserService().getSecurityState(getAdmin(),
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
		
		assertEquals("admin", dao.authenticate("admin", "test").getUsername());
		
		assertNull(Context.getUserService().getSecurityState(getAdmin(),
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
	}
	
	@Test
	public void authenticate_shouldIgnoreBackoffWhenTheFailedAttemptsWereCleared() {
		setMaxFailedLoginBackoffSeconds(60);
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "2");
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
		    String.valueOf(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1)));
		Context.getUserService().deleteSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS);
		
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
		assertEquals("1", Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
		assertEquals("admin", dao.authenticate("admin", "test").getUsername());
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
	}
	
	@Test
	public void authenticate_shouldIgnoreStoredBackoffWhenTheMaximumIsZero() {
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "2");
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
		    String.valueOf(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1)));
		setMaxFailedLoginBackoffSeconds(0);
		
		assertEquals("admin", dao.authenticate("admin", "test").getUsername());
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
	}
	
	@Test
	public void authenticate_shouldCutTheBackoffBackToALoweredMaximum() {
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "12");
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
		    String.valueOf(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(2)));
		setMaxFailedLoginBackoffSeconds(60);
		
		long before = System.currentTimeMillis();
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "test"));
		long after = System.currentTimeMillis();
		
		long deadline = Long.parseLong(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
		assertTrue(deadline >= before + 60000L && deadline <= after + 60000L);
		assertEquals("12", Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS));
	}
	
	@Test
	public void authenticate_shouldRemoveTheBackoffEntryWhenItDoesNotHoldANumber() {
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "2");
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP, "junk");
		
		assertEquals("admin", dao.authenticate("admin", "test").getUsername());
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
	}
	
	@Test
	public void authenticate_shouldKeepLockingOutUsersWhileTheBackoffIsEnabled() {
		setMaxFailedLoginBackoffSeconds(60);
		Context.getAdministrationService().setGlobalProperty(
		    OpenmrsConstants.GP_ALLOWED_FAILED_LOGINS_BEFORE_LOCKOUT, "1");
		
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
		
		User admin = getAdmin();
		assertNotNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP));
		
		ContextAuthenticationException exception = assertThrows(ContextAuthenticationException.class,
		    () -> dao.authenticate("admin", "test"));
		assertTrue(exception.getMessage().contains("Invalid number of connection attempts"), exception.getMessage());
	}
	
	@Test
	public void authenticate_shouldLockoutUserWhoWaitsOutEachBackoff() {
		setMaxFailedLoginBackoffSeconds(3);
		Context.getAdministrationService().setGlobalProperty(
		    OpenmrsConstants.GP_ALLOWED_FAILED_LOGINS_BEFORE_LOCKOUT, "3");
		User admin = getAdmin();
		long[] expectedDelays = { 0L, 1000L, 2000L, 3000L };
		
		for (int i = 0; i < expectedDelays.length; i++) {
			long before = System.currentTimeMillis();
			assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("admin", "wrong"));
			long after = System.currentTimeMillis();
			String deadline = Context.getUserService().getSecurityState(admin,
			    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
			
			if (expectedDelays[i] == 0) {
				assertNull(deadline, "failure " + (i + 1) + " must not start a back-off");
				continue;
			}
			long storedDeadline = Long.parseLong(deadline);
			assertTrue(storedDeadline >= before + expectedDelays[i] && storedDeadline <= after + expectedDelays[i],
			    "failure " + (i + 1) + " stored a back-off of " + (storedDeadline - before) + " ms");
			Context.getUserService().deleteSecurityState(admin,
			    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
		}
		
		ContextAuthenticationException exception = assertThrows(ContextAuthenticationException.class,
		    () -> dao.authenticate("admin", "test"));
		assertTrue(exception.getMessage().contains("Invalid number of connection attempts"), exception.getMessage());
	}
	
	@Test
	public void authenticate_shouldClearTheBackoffWhenTheLockoutWindowExpires() {
		setMaxFailedLoginBackoffSeconds(60);
		lockOutAdminSixMinutesAgo();
		User admin = getAdmin();
		Context.getUserService().saveSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
		    String.valueOf(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(1)));
		
		assertEquals("admin", dao.authenticate("admin", "test").getUsername());
		assertNull(Context.getUserService().getSecurityState(admin,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP));
	}
	
	private void lockOutAdminSixMinutesAgo() {
		User admin = Context.getUserService().getUser(1);
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "7");
		Context.getUserService().saveSecurityState(admin, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP,
		    String.valueOf(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(6)));
	}
	
	private User getAdmin() {
		return Context.getUserService().getUser(1);
	}
	
	private void setMaxFailedLoginBackoffSeconds(long seconds) {
		Context.getAdministrationService().setGlobalProperty(
		    OpenmrsConstants.GP_MAX_FAILED_LOGIN_BACKOFF_TIME, String.valueOf(seconds));
	}
	
	private void assertNoLegacyBackoffProperty() {
		Number count = (Number) sessionFactory.getCurrentSession()
		        .createNativeQuery("select count(*) from user_property where property in (?1, ?2)")
		        .setParameter(1, "loginBackoffTimestamp")
		        .setParameter(2, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP).getSingleResult();
		assertEquals(0L, count.longValue());
	}
	

	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldAuthenticateWithCorrectHashedPassword() {
		dao.authenticate("correct", "test");
	}
	
	/**
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldAuthenticateWithIncorrectHashedPassword() {
		dao.authenticate("incorrect", "test");
	}
	
	/**
	 * #1580: If you type your password wrong, then log in correctly, the API will not lock you out
	 * after multiple login attempts in the future
	 * 
	 * @see ContextDAO#authenticate(String,String)
	 */
	@Test
	public void authenticate_shouldPassRegressionTestFor1580() {
		setMaxFailedLoginBackoffSeconds(0);
		// logout after the base setup
		Context.logout();
		
		// first we fail a login attempt
		Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		try {
			dao.authenticate("admin", "not the right password");
			fail("Not sure why this username/password combo worked");
		}
		catch (ContextAuthenticationException authException) {
			// pass
		}
		
		// next we log in correctly
		try {
			dao.authenticate("admin", "test");
		}
		catch (ContextAuthenticationException authException) {
			fail("There must be an admin:test user for this test to run properly");
		}
		Context.logout();
		
		for (int x = 1; x <= 8; x++) {
			// now we fail several login attempts 
			try {
				dao.authenticate("admin", "not the right password");
				fail("Not sure why this username/password combo worked");
			}
			catch (ContextAuthenticationException authException) {
				// pass
			}
		}
		
		// those were the first eight, now the ninth request 
		// (with the same user and right pw) should fail
		assertThrows(ContextAuthenticationException.class, () -> {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			dao.authenticate("admin", "test");
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		});

		Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
	}
	
	@Test
	public void authenticate_shouldThrowAContextAuthenticationExceptionIfUsernameIsAnEmptyString() {
		//update a user with a username that is an empty string for this test
		UserService us = Context.getUserService();
		
		User u = us.getUser(1);
		u.setUsername("");
		u.getPerson().setGender("M");
		
		us.saveUser(u);
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("", "password"));
		
	}
	
	@Test
	public void authenticate_shouldThrowAPIExceptionIfUsernameIsWhiteSpace() {
		// it would be illegal to save this user (with a whitespace username) but we can get it in the db via xml
		User u = Context.getUserService().getUser(507);
		assertThrows(ContextAuthenticationException.class, () -> dao.authenticate("  ", "password"));
	}
	
	/**
	 *
	 * @see org.openmrs.api.db.hibernate.HibernateContextDAO#mergeDefaultRuntimeProperties(java.util.Properties)
	 */
	@Test
	public void should_mergeDefaultRuntimeProperties() {
		Properties properties = new Properties();
		properties.setProperty("key", "value");
		dao.mergeDefaultRuntimeProperties(properties);
		assertNotNull(properties.getProperty("hibernate.key"));
	}
	
	@Component("testUserSessionListener")
	public static class TestUserSessionListener implements UserSessionListener {
		public Set<String> logins = new LinkedHashSet<>();
		public Set<String> logouts = new LinkedHashSet<>();

		@Override
		public void loggedInOrOut(User user, Event event, Status status) {
			if (event != null && user != null) {
				if (Event.LOGIN.equals(event)) {
					logins.add(user.getUsername() + ":" + event + ":" + status);
				} else if (Event.LOGOUT.equals(event)) {
					logouts.add(
							user.getUsername() + ":" + event + ":" + status);
				}
			}
		}

		public void clear() {
			logins.clear();
			logouts.clear();
		}
	}

	@Test
	public void authenticate_shouldRightlyTriggerUserSessionListener_withSuccessfulLogin() {
		testUserSessionListener.clear();
		Context.authenticate("admin", "test");
		assertThat(testUserSessionListener.logins,
				contains("admin:LOGIN:SUCCESS"));
		assertThat(testUserSessionListener.logouts, empty());
	}

	@Test
	public void authenticate_shouldRightlyTriggerUserSessionListener_withFailedLogin() {
		testUserSessionListener.clear();
		try {
			Context.authenticate("wrongUser", "test");
		} catch (ContextAuthenticationException e) {
		}
		try {
			Context.authenticate("admin", "wrongPassword");
		} catch (ContextAuthenticationException e) {
		}
		Context.authenticate("admin", "test");
		assertThat(testUserSessionListener.logins,
				contains("wrongUser:LOGIN:FAIL", "admin:LOGIN:FAIL",
						"admin:LOGIN:SUCCESS"));
		assertThat(testUserSessionListener.logouts, empty());
	}

	@Test
	public void logout_shouldRightlyTriggerUserSessionListener() {
		testUserSessionListener.clear();
		Context.logout();
		assertThat(testUserSessionListener.logouts,
				contains("admin:LOGOUT:SUCCESS"));
		assertThat(testUserSessionListener.logins, empty());
	}

	@Test
	public void closeSession_shouldNotReleaseAnExistingSessionAfterNestedParticipation() {
		Object boundSession = TransactionSynchronizationManager.getResource(sessionFactory);
		assertNotNull(boundSession);

		dao.openSession();
		dao.openSession();
		dao.closeSession();
		dao.closeSession();

		assertSame(boundSession, TransactionSynchronizationManager.getResource(sessionFactory));
	}

	@Test
	public void authenticate_shouldUpgradeALegacyPasswordHashToTheConfiguredEncoder() throws Exception {
		withStandInEncoder(rawPassword -> "stand-in:" + new StringBuilder(rawPassword).reverse(), hashBefore -> {
			assertTrue(Security.needsUpgrade(hashBefore), "precondition: the stored hash must need an upgrade");

			assertNotNull(dao.authenticate("admin", "test"));
			String hashAfter = readStoredPassword();
			assertNotEquals(hashBefore, hashAfter);
			assertFalse(Security.needsUpgrade(hashAfter));

			assertNotNull(dao.authenticate("admin", "test"));
			assertEquals(hashAfter, readStoredPassword());
			assertEquals(1, standInEncodes.get(), "the second login must not re-encode");
		});
	}

	@Test
	public void authenticate_shouldStillLogInWhenTheUpgradeFails() throws Exception {
		// a failed upgrade is logged at ERROR, so capture the DAO's log lines
		MemoryAppender memoryAppender = MemoryAppender.newBuilder().setName("ContextDAOTest-upgradeFails")
				.setLayout(PatternLayout.newBuilder().withPattern("%p %m").build()).build();
		memoryAppender.start();
		Logger logger = (Logger) LogManager.getLogger(HibernateContextDAO.class);
		Level originalLevel = logger.getLevel();
		boolean originalAdditive = logger.isAdditive();
		// NB setAdditive() needs to come before setLevel()
		logger.setAdditive(false);
		logger.setLevel(Level.WARN);
		logger.addAppender(memoryAppender);
		try {
			// longer than users.password holds, so the UPDATE fails
			withStandInEncoder(rawPassword -> StringUtils.repeat('x', 300), hashBefore -> {
				assertNotNull(dao.authenticate("admin", "test"));
				assertEquals(1, standInEncodes.get(), "the upgrade must have been attempted");
				assertEquals(hashBefore, readStoredPassword());
			});

			assertThat(memoryAppender.getLogLines(), hasItem(startsWith("ERROR Failed to upgrade password hash")));
		}
		finally {
			logger.removeAppender(memoryAppender);
			logger.setLevel(originalLevel);
			logger.setAdditive(originalAdditive);
			((Logger) LogManager.getRootLogger()).getContext().updateLoggers();
			memoryAppender.stop();
		}
	}

	@Test
	public void authenticate_shouldNotOverwriteAHashThatChangedDuringTheLogin() throws Exception {
		withStandInEncoder(rawPassword -> {
			// encode() runs between authenticate's read of the hash and its UPDATE, so a change made from here
			// stands in for one made through the same session
			sessionFactory.getCurrentSession()
					.createNativeQuery("update users set password = 'changed meanwhile' where user_id = 1")
					.executeUpdate();
			return "stand-in:" + rawPassword;
		}, hashBefore -> {
			assertNotNull(dao.authenticate("admin", "test"));
			assertEquals("changed meanwhile", readStoredPassword());
		});
	}

	private interface StandInTest {

		void run(String hashBefore) throws Exception;
	}

	/**
	 * Swaps openmrsPasswordEncoder for one that writes with the given stand-in, runs the body with the stored
	 * hash, then puts the original encoder back. The login's changes are rolled back with the test's transaction.
	 */
	private void withStandInEncoder(Function<CharSequence, String> standInEncode, StandInTest body) throws Exception {
		DefaultListableBeanFactory factory = (DefaultListableBeanFactory) ((ConfigurableApplicationContext) applicationContext)
				.getBeanFactory();
		PasswordEncoder originalEncoder = applicationContext.getBean("openmrsPasswordEncoder", PasswordEncoder.class);
		PasswordEncoder legacyEncoder = applicationContext.getBean("openmrsLegacyPasswordEncoder", PasswordEncoder.class);
		PasswordEncoder standIn = new PasswordEncoder() {

			@Override
			public String encode(CharSequence rawPassword) {
				standInEncodes.incrementAndGet();
				return standInEncode.apply(rawPassword);
			}

			@Override
			public boolean matches(CharSequence rawPassword, String encodedPassword) {
				return standInEncode.apply(rawPassword).equals(encodedPassword);
			}
		};

		standInEncodes.set(0);
		String hashBefore = readStoredPassword();
		factory.destroySingleton("openmrsPasswordEncoder");
		factory.registerSingleton("openmrsPasswordEncoder", new OpenmrsDelegatingPasswordEncoder("modern",
				Collections.singletonMap("modern", standIn), legacyEncoder));
		try {
			body.run(hashBefore);
		}
		finally {
			factory.destroySingleton("openmrsPasswordEncoder");
			factory.registerSingleton("openmrsPasswordEncoder", originalEncoder);
		}
	}

	private String readStoredPassword() {
		return (String) sessionFactory.getCurrentSession()
				.createNativeQuery("select password from users where user_id = 1").uniqueResult();
	}
}
