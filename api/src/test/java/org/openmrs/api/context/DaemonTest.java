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

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.openmrs.Person;
import org.openmrs.PersonName;
import org.openmrs.Role;
import org.openmrs.User;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.APIException;
import org.openmrs.scheduler.Task;
import org.openmrs.scheduler.tasks.AbstractTask;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.hibernate5.SessionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tests the methods on the {@link Daemon} class
 */
public class DaemonTest extends BaseContextSensitiveTest {
	
	@Autowired
	private SessionFactory sessionFactory;
	
	/**
	 * A task that opens its own session and fails before its closeSession() must not leave that session
	 * (and its connection and open transaction) bound to the pooled worker thread.
	 *
	 * @see Daemon#executeScheduledTaskAsUser(String, Daemon.DaemonTask, Daemon.CallerKey)
	 */
	@Test
	public void executeScheduledTaskAsUser_shouldReleaseASessionTheTaskLeftOpen() throws Exception {
		ExecutorService worker = Executors.newSingleThreadExecutor();
		try {
			Future<Boolean> sessionStillBound = worker.submit(() -> {
				try {
					Daemon.executeScheduledTaskAsUser("admin", () -> {
						Context.openSession();
						throw new IllegalStateException("fails before its own closeSession()");
					}, Daemon.callerKey());
				}
				catch (IllegalStateException expected) {
					// the task's own failure
				}
				return TransactionSynchronizationManager.hasResource(sessionFactory);
			});
			assertFalse(sessionStillBound.get());
		}
		finally {
			worker.shutdownNow();
		}
	}
	
	/**
	 * A session leaked onto the worker thread before the task starts must not be joined by the task: it gets
	 * a session of its own, and the leaked one is closed.
	 *
	 * @see Daemon#executeScheduledTaskAsUser(String, Daemon.DaemonTask, Daemon.CallerKey)
	 */
	@Test
	public void executeScheduledTaskAsUser_shouldNotRunATaskInASessionLeakedByAPreviousTask() throws Exception {
		ExecutorService worker = Executors.newSingleThreadExecutor();
		try {
			AtomicReference<Session> leaked = new AtomicReference<>();
			AtomicReference<Session> used = new AtomicReference<>();
			Future<Boolean> sessionStillBound = worker.submit(() -> {
				// what an earlier job on this pooled thread left behind
				Context.openSession();
				leaked.set(((SessionHolder) TransactionSynchronizationManager.getResource(sessionFactory)).getSession());

				Daemon.executeScheduledTaskAsUser("admin", () -> used.set(
				    ((SessionHolder) TransactionSynchronizationManager.getResource(sessionFactory)).getSession()),
				    Daemon.callerKey());
				return TransactionSynchronizationManager.hasResource(sessionFactory);
			});

			assertFalse(sessionStillBound.get());
			assertNotNull(used.get());
			assertNotSame(leaked.get(), used.get());
			assertFalse(leaked.get().isOpen());
		}
		finally {
			worker.shutdownNow();
		}
	}

	/**
	 * This entry point hands its body to the same pooled executor as the scheduler: execute() invokes
	 * DaemonThread.run() on a reused worker rather than starting a thread, so a session the body leaves
	 * open would stay bound to that worker and be joined by the next unit of work on it.
	 *
	 * @see Daemon#runInNewDaemonThread(Runnable)
	 */
	@Test
	public void runInNewDaemonThread_shouldReleaseASessionTheRunnableLeftOpen() throws Exception {
		AtomicReference<Session> leaked = new AtomicReference<>();
		AtomicBoolean ran = new AtomicBoolean();

		Daemon.runNewDaemonTask(() -> Daemon.runInNewDaemonThread(() -> {
			// what a task that forgets its own closeSession() leaves behind
			Context.openSession();
			leaked.set(((SessionHolder) TransactionSynchronizationManager.getResource(sessionFactory)).getSession());
			ran.set(true);
		}), Daemon.callerKey()).get();

		await().atMost(10, TimeUnit.SECONDS).untilTrue(ran);
		await().atMost(10, TimeUnit.SECONDS).until(() -> !leaked.get().isOpen());
	}


	/**
	 * @see Daemon#executeScheduledTaskAsUser(String, Daemon.DaemonTask)
	 */
	@Test
	public void executeScheduledTask_shouldNotBeCalledFromOtherMethodsOtherThanTimerSchedulerTask() throws Throwable {
		try {
			Daemon.executeScheduledTaskAsUser("", () -> {}, null);
			fail("Should not be here, an exception should have been thrown in the line above");
		}
		catch (APIException e) {
			assertThat(e.getMessage(), startsWith("executeScheduledTaskAsUser can only be called from " +
					"JobRequestHandlerAdapter"));
		}
	}
	
	@Test 
	public void createUser_shouldThrowWhenCalledOutsideContextDAO() throws Throwable {
		// setup
		
		// verify
		
		// replay
		APIException exception = assertThrows(APIException.class, () -> Daemon.createUser(new User(), "password", null, null));
		assertThat(exception.getMessage(), is(
			Context.getMessageSourceService().getMessage("Context.DAO.only", new Object[] { "an unauthorized caller" }, Locale.ENGLISH)));
	}
	
	@Test
	public void createUser_shouldCreateUserWithRolesInContextDAO() throws Throwable {
		// setup
		User u = new User();
		u.setPerson(new Person());
		u.addName(new PersonName("Jane", "X", "Doe"));
		u.setUsername("jdoe");
		u.getPerson().setGender("F");
		
		// replay
		User createdUser = Context.getContextDAO().createUser(u, "P@ssw0rd", Arrays.asList("Provider", "Foobar Role"));
		
		try {
			// verify
			assertThat(createdUser.getId(), notNullValue());
			Set<String> roleNames = createdUser.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
			assertThat(roleNames, hasItem("Provider"));
			assertThat(roleNames, not(hasItem("Foobar Role"))); // a bogus role name has just no impact on the created user
		}
		finally {
			// the user was committed in a daemon thread, which the test's rollback does not undo,
			// so purge it the same way for the tests that run after this one (e.g. UserServiceTest)
			Integer userId = createdUser.getUserId();
			Daemon.runNewDaemonTask(() -> {
				User user = Context.getUserService().getUser(userId);
				Person person = user.getPerson();
				Context.getUserService().purgeUser(user);
				Context.getPersonService().purgePerson(person);
			}, Daemon.callerKey()).get();
		}
	}
	
	@Test 
	public void createUser_shouldThrowWhenUserExists() throws Throwable {
		// setup
		User u = Context.getUserService().getUser(501);
		
		// verify
		
		// replay
		APIException exception = assertThrows(APIException.class, () -> Context.getContextDAO().createUser(u, "P@ssw0rd", null));
		assertThat(exception.getMessage(), is(
			Context.getMessageSourceService().getMessage("User.creating.already.exists", new Object[] { u.getDisplayString() }, Locale.ENGLISH)));
	}
	
	/**
	 * @see Daemon#runInNewDaemonThread(Runnable)
	 */
	@Test
	public void runInNewDaemonThread_shouldThrowErrorIfCalledFromANonDaemonThread() {
		try {
			Daemon.runInNewDaemonThread(() -> {
				// do nothing
			});
			fail("Should not hit this line, since the previous needed to throw an exception");
		}
		catch (APIAuthenticationException ex) {
			assertThat(ex.getMessage(), is("Only daemon threads can spawn new daemon threads"));
		}
	}

	@Test
	public void runInNewDaemonThreadCallable_shouldThrowErrorIfCalledFromANonDaemonThread() {
		try {
			Daemon.runInNewDaemonThread(() -> null);
			fail("Should not hit this line, since the previous needed to throw an exception");
		}
		catch (APIAuthenticationException ex) {
			assertThat(ex.getMessage(), is("Only daemon threads can spawn new daemon threads"));
		}
	}

	@Test
	public void runNewDaemonTask_shouldThrowErrorIfCalledFromANonDaemonThread() {
		try {
			Daemon.runNewDaemonTask(() -> {});
			fail("Should not hit this line, since the previous needed to throw an exception");
		}
		catch (APIAuthenticationException ex) {
			assertThat(ex.getMessage(), is("Only daemon threads can spawn new daemon threads"));
		}
	}

	@Test
	public void runNewDaemonTask_shouldThrowWhenCalledWithoutCallerKey() {
		assertThrows(APIException.class, () -> Daemon.runNewDaemonTask(() -> {}, null));
	}

	@Test
	public void runNewDaemonTask_shouldThrowWhenCalledWithAForgedCallerKey() throws Exception {
		// A CallerKey minted outside Daemon (here via reflection) must be rejected: the guard compares
		// against the genuine singleton by identity, so a non-null but foreign key does not pass.
		Constructor<Daemon.CallerKey> constructor = Daemon.CallerKey.class.getDeclaredConstructor();
		constructor.setAccessible(true);
		Daemon.CallerKey forgedKey = constructor.newInstance();

		assertThrows(APIException.class, () -> Daemon.runNewDaemonTask(() -> {}, forgedKey));
	}

	@Test
	public void runNewDaemonTask_shouldRunTheTaskWhenGivenTheGenuineCallerKey() throws Exception {
		AtomicBoolean wasRun = new AtomicBoolean(false);
		Daemon.runNewDaemonTask(() -> wasRun.set(true), Daemon.callerKey()).get();
		assertThat(wasRun.get(), is(true));
	}

	@Test
	public void getAuthenticatedUserId_shouldReturnTheDaemonUsersIdOnADaemonThread() throws Exception {
		AtomicReference<Integer> userContextId = new AtomicReference<>();
		AtomicReference<Integer> daemonUserId = new AtomicReference<>();
		Daemon.runNewDaemonTask(() -> {
			userContextId.set(Context.getUserContext().getAuthenticatedUserId());
			daemonUserId.set(Daemon.getDaemonThreadUser().getUserId());
		}, Daemon.callerKey()).get();

		assertThat(userContextId.get(), notNullValue());
		assertThat(userContextId.get(), is(daemonUserId.get()));
	}

	@Test
	public void saveUserProperty_shouldSaveTheDaemonUsersPropertyOnADaemonThread() throws Exception {
		AtomicReference<String> saved = new AtomicReference<>();
		Daemon.runNewDaemonTask(() -> {
			Context.getUserService().saveUserProperty("daemonTest.key", "value");
			try {
				saved.set(Context.getUserService().getUser(Context.getAuthenticatedUserId()).getUserProperty("daemonTest.key"));
			}
			finally {
				// the daemon task commits its own transaction, which the test's rollback does not undo
				Context.getUserService().removeUserProperty(
				    Context.getUserService().getUser(Context.getAuthenticatedUserId()), "daemonTest.key");
			}
		}, Daemon.callerKey()).get();

		assertThat(saved.get(), is("value"));
	}

	@Test
	public void saveUserProperties_shouldSaveTheDaemonUsersPropertiesOnADaemonThread() throws Exception {
		AtomicReference<String> saved = new AtomicReference<>();
		Daemon.runNewDaemonTask(() -> {
			Context.getUserService().saveUserProperties(Collections.singletonMap("daemonTest.key", "value"));
			try {
				saved.set(Context.getUserService().getUser(Context.getAuthenticatedUserId()).getUserProperty("daemonTest.key"));
			}
			finally {
				// the daemon task commits its own transaction, which the test's rollback does not undo
				Context.getUserService().removeUserProperty(
				    Context.getUserService().getUser(Context.getAuthenticatedUserId()), "daemonTest.key");
			}
		}, Daemon.callerKey()).get();

		assertThat(saved.get(), is("value"));
	}

	/**
	 * @see org.openmrs.api.UserService#saveSecurityState(User, String, String)
	 */
	@Test
	public void setSecurityState_shouldAllowADaemonThread() throws Exception {
		AtomicReference<String> saved = new AtomicReference<>();
		Daemon.runNewDaemonTask(() -> {
			User user = Context.getUserService().getUser(Context.getAuthenticatedUserId());
			Context.getUserService().saveSecurityState(user, "daemonTest.key", "value");
			try {
				saved.set(Context.getUserService().getSecurityState(user, "daemonTest.key"));
			}
			finally {
				// the daemon task commits its own transaction, which the test's rollback does not undo
				Context.getUserService().deleteSecurityState(user, "daemonTest.key");
			}
		}, Daemon.callerKey()).get();

		assertThat(saved.get(), is("value"));
	}

	/**
	 * Small task that just marks itself when it gets run
	 */
	private static class PrivateTask extends AbstractTask {
		
		public volatile boolean wasRun = false;
		
		@Override
		public void execute() throws InterruptedException, ExecutionException {
			this.wasRun = true;
		}
	}
	
	/**
	 * A task that starts another Daemon thread that marks *this* thread when it gets run. 
	 */
	private static class TaskThatStartsAnotherThread extends PrivateTask {
		
		@Override
		public void execute() throws InterruptedException {
			Thread another = Daemon.runInNewDaemonThread(() -> {
				this.wasRun = true;
			});

			// another.join(10000); doesn't actually work as runInNewDaemonThread doesn't use the Thread object rather it
			// only executes the run method. The only way to determine it completed is to wait for wasRun to return true.
			await().atMost(10, TimeUnit.SECONDS).untilTrue(new AtomicBoolean(wasRun));
		}
	}

	/**
	 * A task that starts another Daemon thread that marks *this* thread when it gets run. 
	 */
	private static class TaskThatStartsAnotherFuture extends PrivateTask {

		@Override
		public void execute() throws ExecutionException, InterruptedException {
			Future<Boolean> another = Daemon.runInNewDaemonThread(() ->{
				this.wasRun = true; 
				return true;
			});
			
			assertThat(another.get(), is(true));
		}
	}
	
	/**
	 * A task for testing to ensure that a daemon user always has an associated person.
	 */
	private static class TestTask extends AbstractTask {
		
		@Override
		public void execute() {
			Context.getAuthenticatedUser().getPersonName().getFullName();
		}
	}
	
	/**
	 * @see Daemon#isDaemonUser(User user)
	 * 
	 */
	@Test
	public void isDaemonUser_shouldReturnTrueForADaemonUser() {
		User user = new User();
		user.setUuid(Daemon.DAEMON_USER_UUID);
		assertThat(Daemon.isDaemonUser(user), is(true));
	}
	
	/**
	 * @see Daemon#isDaemonUser(User user)
	 * 
	 */
	@Test
	public void isDaemonUser_shouldReturnFalseIFTheUserIsNotADaemon() {
		User user = new User();
		user.setUuid("any other value");
		assertThat(Daemon.isDaemonUser(user), is(false));
	}
}
