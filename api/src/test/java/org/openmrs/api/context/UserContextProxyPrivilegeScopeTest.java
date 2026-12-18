/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.context;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Person;
import org.openmrs.PersonName;
import org.openmrs.User;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.PrivilegeConstants;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@link UserContext} is shared by every concurrent request of an HTTP session, so these tests
 * run a second thread on the same context while the first holds a proxy privilege.
 */
public class UserContextProxyPrivilegeScopeTest extends BaseContextSensitiveTest {

	private static final String PROXIED = PrivilegeConstants.GET_USERS;

	private User unprivileged;

	@BeforeEach
	void createUnprivilegedUser() {
		Person person = new Person();
		person.addName(new PersonName("Proxy", "", "Scope"));
		person.setGender("U");
		Context.getPersonService().savePerson(person);

		unprivileged = new User(person);
		unprivileged.setUsername("proxyScopeUser");
		Context.getUserService().createUser(unprivileged, "Test1234");
	}

	@AfterEach
	void restoreAdmin() {
		Context.authenticate("admin", "test");
	}

	@Test
	void hasPrivilege_shouldNotSeeAProxyAddedByAnotherThreadOnAnAnonymousContext() throws Exception {
		Context.logout();
		assertProxyInvisibleToOtherThread();
	}

	@Test
	void hasPrivilege_shouldNotSeeAProxyAddedByAnotherThreadOnAnAuthenticatedContext() throws Exception {
		Context.authenticate("proxyScopeUser", "Test1234");
		assertProxyInvisibleToOtherThread();
	}

	@Test
	void preAuthorize_shouldNotBeSatisfiedByAProxyAddedByAnotherThread() throws Exception {
		Context.authenticate("proxyScopeUser", "Test1234");
		UserContext shared = Context.getUserContext();

		Context.addProxyPrivilege(PROXIED);
		try {
			// the proxy does satisfy the method's check on the thread that added it
			assertNotNull(Context.getUserService().getAllUsers());

			Throwable thrown = onAnotherThread(shared, () -> Context.getUserService().getAllUsers()).thrown;
			assertInstanceOf(APIAuthenticationException.class, thrown);
		} finally {
			Context.removeProxyPrivilege(PROXIED);
		}
	}

	@Test
	void addProxyPrivilege_shouldNotGrantToAnotherThreadAddingTheSameContextLater() throws Exception {
		Context.logout();
		UserContext shared = Context.getUserContext();

		onAnotherThread(shared, () -> {
			Context.addProxyPrivilege(PROXIED);
			return null;
		});

		assertFalse(Context.hasPrivilege(PROXIED));
		assertFalse(hasProxyPrivileges(Context.getUserContext()));
	}

	@Test
	void removeProxyPrivilege_shouldLeaveNoProxiesOnTheThread() {
		Context.logout();
		Context.addProxyPrivilege(PROXIED);
		Context.removeProxyPrivilege(PROXIED);

		assertFalse(Context.hasPrivilege(PROXIED));
		assertFalse(hasProxyPrivileges(Context.getUserContext()));
	}

	@Test
	void logout_shouldClearTheCallingThreadsProxies() {
		Context.addProxyPrivilege(PROXIED);
		Context.logout();

		assertFalse(hasProxyPrivileges(Context.getUserContext()));
		assertFalse(Context.hasPrivilege(PROXIED));
	}

	@Test
	void addProxyPrivilege_shouldWorkOnADeserializedContext() throws Exception {
		UserContext original = new UserContext(new SerializableAuthenticationScheme());
		original.addProxyPrivilege(PROXIED);

		UserContext copy;
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
				out.writeObject(original);
			}
			try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
				copy = (UserContext) in.readObject();
			}
		} finally {
			original.removeProxyPrivilege(PROXIED);
		}

		assertFalse(hasProxyPrivileges(copy), "proxies belong to a running thread and are not serialized");
		copy.addProxyPrivilege(PROXIED);
		try {
			assertTrue(hasProxyPrivileges(copy));
		} finally {
			copy.removeProxyPrivilege(PROXIED);
		}
	}

	private void assertProxyInvisibleToOtherThread() throws Exception {
		UserContext shared = Context.getUserContext();
		assertFalse(Context.hasPrivilege(PROXIED), "the user must not hold the privilege for this test to mean anything");

		Context.addProxyPrivilege(PROXIED);
		try {
			assertTrue(Context.hasPrivilege(PROXIED));

			Outcome<Boolean> other = onAnotherThread(shared, () -> Context.hasPrivilege(PROXIED));
			assertNull(other.thrown);
			assertFalse(other.value);
			assertFalse(onAnotherThread(shared, () -> hasProxyPrivileges(Context.getUserContext())).value);
		} finally {
			Context.removeProxyPrivilege(PROXIED);
		}
	}

	private static <T> Outcome<T> onAnotherThread(UserContext userContext, Callable<T> work) throws InterruptedException {
		AtomicReference<Outcome<T>> outcome = new AtomicReference<>();
		Thread thread = new Thread(() -> {
			Context.setUserContext(userContext);
			try {
				outcome.set(new Outcome<>(work.call(), null));
			} catch (Throwable t) {
				outcome.set(new Outcome<>(null, t));
			} finally {
				Context.clearUserContext();
			}
		});
		thread.start();
		thread.join();
		return outcome.get();
	}

	private static final class Outcome<T> {

		final T value;

		final Throwable thrown;

		Outcome(T value, Throwable thrown) {
			this.value = value;
			this.thrown = thrown;
		}
	}

	private static class SerializableAuthenticationScheme extends TestUsernameAuthenticationScheme implements Serializable {

		private static final long serialVersionUID = 1L;
	}

	/**
	 * Reads the calling thread's proxies directly, since this line has no accessor for them.
	 */
	@SuppressWarnings("unchecked")
	private static boolean hasProxyPrivileges(UserContext context) {
		try {
			Field field = UserContext.class.getDeclaredField("proxies");
			field.setAccessible(true);
			List<String> current = ((ThreadLocal<List<String>>) field.get(context)).get();
			return current != null && !current.isEmpty();
		}
		catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
}
