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

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.db.UserSecurityStateDAO;
import org.openmrs.test.SkipBaseSetup;
import org.openmrs.test.jupiter.BaseContextSensitiveNonTransactionalTest;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.AbstractTestExecutionListener;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.context.TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS;

/**
 * Runs the atomic security state operations of {@link UserService} against a real database
 * (Testcontainers, never the in-memory H2) from genuinely concurrent sessions. The schema is
 * created by Liquibase, so this also covers the fresh-install path of the user_security_state
 * changeset.
 */
@SkipBaseSetup
@Testcontainers(disabledWithoutDocker = true)
@TestExecutionListeners(listeners = UserServiceSecurityStateConcurrencyIT.DiscardApplicationContextAroundClass.class, mergeMode = MERGE_WITH_DEFAULTS)
public class UserServiceSecurityStateConcurrencyIT extends BaseContextSensitiveNonTransactionalTest {

	/**
	 * The session factory reads its connection settings when the application context is built, so a
	 * context cached by an in-memory test class must be discarded before this class and the one built
	 * against the container discarded after it.
	 */
	public static class DiscardApplicationContextAroundClass extends AbstractTestExecutionListener {

		@Override
		public void beforeTestClass(TestContext testContext) {
			testContext.markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
		}

		@Override
		public void afterTestClass(TestContext testContext) {
			testContext.markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
		}
	}

	private static final String USERNAME = "correct";

	private static final String PROPERTY = "test.token";

	private static final String TOKEN = "single use token";

	private static final int CONCURRENT_CALLS = 20;

	private static final int TIMEOUT_SECONDS = 60;

	private Integer userId;

	@Override
	public Boolean useInMemoryDatabase() {
		return false;
	}

	/**
	 * The MySQL image pinned in {@link org.openmrs.test.Containers#newMySQLContainer()} is too old for
	 * JobRunr's schema migrations (they use common table expressions), so start MariaDB instead when no
	 * database was chosen.
	 */
	@Override
	protected void ensureDatabaseRunning() {
		if (System.getProperty("database") == null) {
			System.setProperty("database", "mariadb");
		}
		super.ensureDatabaseRunning();
	}

	@BeforeEach
	void loadDataIntoRealDatabase() throws Exception {
		deleteAllData();
		executeDataSet(INITIAL_XML_DATASET_PACKAGE_PATH);
		executeDataSet("org/openmrs/api/db/include/contextDAOTest.xml");
		getConnection().commit();
		authenticate();
		Context.addProxyPrivilege(PrivilegeConstants.MANAGE_USER_SECURITY_STATE);
		userId = Context.getUserService().getUserByUsername(USERNAME).getUserId();
		Context.clearSession();
	}

	/**
	 * @see UserService#deleteSecurityStateIfValueMatches(User, String, String)
	 */
	@Test
	void deleteSecurityStateIfValueMatches_shouldSucceedForExactlyOneOfConcurrentCalls() throws Exception {
		Context.getUserService().saveSecurityState(user(), PROPERTY, TOKEN);

		List<Boolean> outcomes = runConcurrently(
		    () -> Context.getUserService().deleteSecurityStateIfValueMatches(user(), PROPERTY, TOKEN));

		assertEquals(1, outcomes.stream().filter(Boolean::booleanValue).count(), outcomes.toString());
	}

	/**
	 * @see UserService#saveSecurityStateIfValueMatches(User, String, String, String)
	 */
	@Test
	void compareAndSetSecurityState_shouldSucceedForExactlyOneOfConcurrentCallsCreatingTheEntry() throws Exception {
		List<Boolean> outcomes = runConcurrently(
		    () -> Context.getUserService().saveSecurityStateIfValueMatches(user(), PROPERTY, null, TOKEN));

		assertEquals(1, outcomes.stream().filter(Boolean::booleanValue).count(), outcomes.toString());
	}

	/**
	 * @see UserService#incrementSecurityState(User, String)
	 */
	@Test
	void incrementSecurityState_shouldNotLoseConcurrentIncrements() throws Exception {
		List<Long> outcomes = runConcurrently(() -> Context.getUserService().incrementSecurityState(user(), PROPERTY));

		assertEquals(String.valueOf(CONCURRENT_CALLS), Context.getUserService().getSecurityState(user(), PROPERTY),
		    outcomes.toString());
	}

	/**
	 * @see UserService#incrementSecurityState(User, String)
	 */
	@Test
	void incrementSecurityState_shouldReturnEveryValueOnceUnderConcurrentIncrements() throws Exception {
		List<Long> outcomes = runConcurrently(() -> Context.getUserService().incrementSecurityState(user(), PROPERTY));

		assertEquals(CONCURRENT_CALLS, outcomes.stream().distinct().count(), outcomes.toString());
	}

	/**
	 * Concurrent forgot-password requests for different users each write a user's answer count. The
	 * first round inserts the counts, which can deadlock under REPEATABLE READ; later rounds create
	 * them again after they were cleared.
	 *
	 * @see UserService#isSecretAnswer(User, String)
	 */
	@Test
	void isSecretAnswer_shouldNotDeadlockForConcurrentAnswersForDifferentUsers() throws Exception {
		int[] userIds = { 1, 503, 504, 505, 506, 507 };
		ExecutorService pool = Executors.newFixedThreadPool(userIds.length);
		try {
			for (int round = 0; round < 50; round++) {
				for (int id : userIds) {
					Context.getUserService().deleteSecurityState(new User(id),
					    OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS);
				}
				CountDownLatch start = new CountDownLatch(1);
				List<Future<Boolean>> futures = new ArrayList<>();
				for (int id : userIds) {
					futures.add(pool.submit(() -> {
						Context.openSession();
						try {
							await(start);
							return Context.getUserService().isSecretAnswer(new User(id), "wrong answer");
						} finally {
							Context.closeSession();
						}
					}));
				}
				start.countDown();
				for (Future<Boolean> future : futures) {
					assertFalse(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "round " + round);
				}
			}
		} finally {
			pool.shutdownNow();
		}
	}

	/**
	 * InnoDB keeps a deleted row, marked as deleted, until no older snapshot can see it. Inserting the
	 * same key again before then locks the gap up to the next user's entry, so two users whose counts
	 * were just cleared could deadlock. The open snapshot here makes that state last.
	 *
	 * @see UserService#isSecretAnswer(User, String)
	 */
	@Test
	void isSecretAnswer_shouldNotWaitForAnotherUserWhenBothCountsWereJustCleared() throws Exception {
		int lowerUserId = 503;
		int higherUserId = 504;
		String property = OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS;
		for (int id : new int[] { lowerUserId, higherUserId }) {
			Context.getUserService().saveSecurityState(new User(id), property, "1");
		}
		CountDownLatch snapshotTaken = new CountDownLatch(1);
		CountDownLatch higherUserCounted = new CountDownLatch(1);
		CountDownLatch finish = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(3);
		try {
			Future<?> snapshot = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_REPEATABLE_READ, () -> {
				applicationContext.getBean("sessionFactory", SessionFactory.class).getCurrentSession()
				        .createNativeQuery("select count(*) from user_security_state").getSingleResult();
				snapshotTaken.countDown();
				await(finish);
			}));
			await(snapshotTaken);
			for (int id : new int[] { lowerUserId, higherUserId }) {
				assertTrue(Context.getUserService().deleteSecurityState(new User(id), property));
			}

			Future<?> higherUser = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_READ_COMMITTED, () -> {
				assertFalse(Context.getUserService().isSecretAnswer(new User(higherUserId), "wrong answer"));
				higherUserCounted.countDown();
				await(finish);
			}));
			await(higherUserCounted);
			Future<?> lowerUser = pool.submit(() -> inTransaction(TransactionDefinition.ISOLATION_READ_COMMITTED,
			    () -> assertFalse(Context.getUserService().isSecretAnswer(new User(lowerUserId), "wrong answer"))));

			lowerUser.get(10, TimeUnit.SECONDS);
			finish.countDown();
			higherUser.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			snapshot.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} finally {
			finish.countDown();
			pool.shutdown();
			pool.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		}

		assertEquals("1", Context.getUserService().getSecurityState(new User(lowerUserId), property));
		assertEquals("1", Context.getUserService().getSecurityState(new User(higherUserId), property));
	}

	/**
	 * A purge or a password change deletes the user's entries and then writes the user's row, while a
	 * failed login locks the user's row and then the entries. Deleting must take the user's lock first,
	 * or the two deadlock and the database rolls one of them back.
	 *
	 * @see UserService#deleteSecurityState(User, String)
	 */
	@Test
	void deleteSecurityState_shouldNotDeadlockWithAConcurrentIncrementForTheSameUser() throws Exception {
		assertDoesNotDeadlockWithAConcurrentIncrement(() -> Context.getUserService().deleteSecurityState(user(), PROPERTY));
	}

	/**
	 * @see UserSecurityStateDAO#deleteAll(Integer)
	 */
	@Test
	void deleteAll_shouldNotDeadlockWithAConcurrentIncrementForTheSameUser() throws Exception {
		assertDoesNotDeadlockWithAConcurrentIncrement(
		    () -> applicationContext.getBean("userSecurityStateDAO", UserSecurityStateDAO.class).deleteAll(userId));
	}

	private void assertDoesNotDeadlockWithAConcurrentIncrement(Runnable delete) throws Exception {
		Context.getUserService().saveSecurityState(user(), PROPERTY, TOKEN);
		CountDownLatch deleted = new CountDownLatch(1);
		CountDownLatch incrementing = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> purge = pool.submit(() -> inSession(() -> transactionTemplate().execute(status -> {
				delete.run();
				deleted.countDown();
				await(incrementing);
				sleepWhileTheIncrementTakesItsLocks();
				return applicationContext.getBean("sessionFactory", SessionFactory.class).getCurrentSession()
				        .createNativeQuery("update users set date_changed = current_timestamp where user_id = ?1")
				        .setParameter(1, userId).executeUpdate();
			})));
			Future<?> login = pool.submit(() -> inSession(() -> {
				await(deleted);
				incrementing.countDown();
				return Context.getUserService().incrementSecurityState(user(), PROPERTY);
			}));
			purge.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			login.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}

		assertEquals("1", Context.getUserService().getSecurityState(user(), PROPERTY));
	}

	@Test
	void liquibase_shouldCreateTheUserSecurityStateTable() throws Exception {
		List<String> columns = new ArrayList<>();
		DatabaseMetaData metaData = getConnection().getMetaData();
		try (ResultSet resultSet = metaData.getColumns(getConnection().getCatalog(), null, "user_security_state", "%")) {
			while (resultSet.next()) {
				columns.add(resultSet.getString("COLUMN_NAME").toLowerCase());
			}
		}

		assertEquals(Arrays.asList("user_security_state_id", "uuid", "user_id", "property", "property_value", "creator",
		    "date_created", "changed_by", "date_changed"), columns);
	}

	private User user() {
		return Context.getUserService().getUser(userId);
	}

	/**
	 * Runs {@code call} {@value #CONCURRENT_CALLS} times, each in its own session authenticated as the
	 * admin user, released at the same instant.
	 */
	private <T> List<T> runConcurrently(Callable<T> call) throws Exception {
		CountDownLatch ready = new CountDownLatch(CONCURRENT_CALLS);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_CALLS);
		try {
			List<Future<T>> futures = new ArrayList<>();
			for (int i = 0; i < CONCURRENT_CALLS; i++) {
				futures.add(pool.submit(() -> inSession(() -> {
					ready.countDown();
					start.await();
					return call.call();
				})));
			}
			assertTrue(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "not all calls were ready to start");
			start.countDown();

			List<T> outcomes = new ArrayList<>();
			for (Future<T> future : futures) {
				outcomes.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
			}
			return outcomes;
		} finally {
			pool.shutdownNow();
		}
	}

	/**
	 * Runs {@code call} in its own session authenticated as the admin user.
	 */
	private <T> T inSession(Callable<T> call) throws Exception {
		Context.openSession();
		try {
			Context.authenticate("admin", "test");
			Context.addProxyPrivilege(PrivilegeConstants.MANAGE_USER_SECURITY_STATE);
			return call.call();
		} finally {
			Context.closeSession();
		}
	}

	/**
	 * Runs {@code work} in its own unauthenticated session, in one transaction.
	 */
	private void inTransaction(int isolationLevel, Runnable work) {
		Context.openSession();
		try {
			TransactionTemplate template = transactionTemplate();
			template.setIsolationLevel(isolationLevel);
			template.execute(status -> {
				work.run();
				return null;
			});
		} finally {
			Context.closeSession();
		}
	}

	private TransactionTemplate transactionTemplate() {
		return new TransactionTemplate(applicationContext.getBean("transactionManager", PlatformTransactionManager.class));
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the other session did not get to its lock");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Gives the increment time to lock the user's row and block on the entry, which cannot be signalled
	 * from inside the service call.
	 */
	private static void sleepWhileTheIncrementTakesItsLocks() {
		try {
			Thread.sleep(1000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}
}
