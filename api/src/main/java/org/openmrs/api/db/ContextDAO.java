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

import java.sql.Connection;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Future;

import org.openmrs.OpenmrsObject;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ContextAuthenticationException;
import org.openmrs.util.OpenmrsConstants;

/**
 * Defines the functions that the Context needs to access the database
 */
public interface ContextDAO {

	/**
	 * Authenticate user with the given username and password. Concurrent attempts for the same user are
	 * serialized so that failed-attempt counting and lockout are atomic.
	 * <p>
	 * <strong>Should</strong> authenticate given username and password<br/>
	 * <strong>Should</strong> authenticate given systemId and password<br/>
	 * <strong>Should</strong> authenticate given systemId without hyphen and password<br/>
	 * <strong>Should</strong> not authenticate given username and incorrect password<br/>
	 * <strong>Should</strong> not authenticate given systemId and incorrect password<br/>
	 * <strong>Should</strong> not authenticate given incorrect username<br/>
	 * <strong>Should</strong> not authenticate given incorrect systemId<br/>
	 * <strong>Should</strong> not authenticate given null login<br/>
	 * <strong>Should</strong> not authenticate given empty login<br/>
	 * <strong>Should</strong> not authenticate given null password when password in database is
	 * null<br/>
	 * <strong>Should</strong> not authenticate given non null password when password in database is
	 * null<br/>
	 * <strong>Should</strong> not authenticate when password in database is empty<br/>
	 * <strong>Should</strong> give identical error messages between username and password mismatch<br/>
	 * <strong>Should</strong> lockout user after eight failed attempts<br/>
	 * <strong>Should</strong> authenticateWithCorrectHashedPassword<br/>
	 * <strong>Should</strong> authenticateWithIncorrectHashedPassword<br/>
	 * <strong>Should</strong> set uuid on user property when authentication fails with valid user<br/>
	 * <strong>Should</strong> pass regression test for 1580<br/>
	 * <strong>Should</strong> throw a ContextAuthenticationException if username is an empty
	 * string<br/>
	 * <strong>Should</strong> throw a ContextAuthenticationException if username is white space<br/>
	 * <strong>Should</strong> authenticate with correct password after the lockout window expires<br/>
	 * <strong>Should</strong> count failed attempts from one again after the lockout window
	 * expires<br/>
	 * <strong>Should</strong> lock out user when concurrent failed attempts exceed the limit<br/>
	 * <strong>Should</strong> not block other users while one users row is locked<br/>
	 * <strong>Should</strong> count every attempt when concurrent attempts stay within the limit
	 *
	 * @param username user's username or systemId
	 * @param password user's password
	 * @return a valid user if authentication succeeds
	 * @throws ContextAuthenticationException
	 */
	public User authenticate(String username, String password) throws ContextAuthenticationException;

	/**
	 * Gets a user given the uuid. Privilege checks are not done here because this is used by the
	 * {@link Context#getAuthenticatedUser()} method.
	 *
	 * @param uuid uuid of user to fetch
	 * @return the User from the database
	 * @throws ContextAuthenticationException
	 */
	public User getUserByUuid(String uuid) throws ContextAuthenticationException;

	/**
	 * Gets a user given the id, without flushing the session. Privilege checks are not done here
	 * because this is used to refresh the authenticated user.
	 *
	 * @param userId id of the user to fetch
	 * @return the user, or null if there is no such user
	 * @since 2.8.11
	 */
	public User getUserById(Integer userId);

	/**
	 * Reads the names of the user's roles from the database, ignoring unsaved changes to any copy of
	 * the user loaded in the session. Privilege checks are not done here because this is used when
	 * loading the authenticated user.
	 *
	 * @param userId id of the user
	 * @return the names of the roles assigned to the user
	 * @since 2.8.11
	 */
	public Set<String> getStoredRoleNames(Integer userId);

	/**
	 * Reads a role from the database, ignoring unsaved changes to any copy of it loaded in the session.
	 * Privilege checks are not done here because this is used to resolve privileges.
	 *
	 * @param roleName the role's name
	 * @return the role as stored, or null if there is no such role
	 * @since 2.8.11
	 */
	public StoredRole getStoredRole(String roleName);

	/**
	 * Gets a user given the username. Privilege checks are not done here because this is used by the
	 * {@link Context#getAuthenticatedUser()} or
	 * {@link Context#authenticate(org.openmrs.api.context.Credentials)} methods.
	 *
	 * @param username The username of the user to fetch
	 * @return The matched user, null otherwise.
	 * @since 2.3.0
	 */
	public User getUserByUsername(String username);

	/**
	 * Creates a new user. When the users are managed by a third-party authentication provider, it will
	 * happen that a successfully authenticated user still needs to be created in OpenMRS. This method
	 * is made available to authentication schemes to create new users on the fly.
	 *
	 * @param user A new user to be created.
	 * @param password The password for the new user.
	 * @param roleNames A list of role names to add to the user.
	 * @return The newly created user
	 * @throws Exception
	 * @since 2.3.0
	 */
	public User createUser(User user, String password, List<String> roleNames) throws Exception;

	/**
	 * Open session.
	 */
	public void openSession();

	/**
	 * Close session.
	 * <p>
	 * A call that would close a session while a Spring transaction is running on it is ignored with a
	 * warning. The session was opened before that transaction began, so the close is unmatched, and
	 * closing the session would break the transaction's cleanup.
	 */
	public void closeSession();

	/**
	 * Unconditionally releases the session that {@link #openSession()} bound to the current thread,
	 * regardless of how many unmatched {@code openSession()} calls are outstanding. Any database
	 * transaction still open on that session is rolled back before the session is closed.
	 * <p>
	 * Intended for the boundary of a unit of work running on a pooled thread (scheduler workers,
	 * executor threads), where a session leaked by unbalanced open/close calls would otherwise stay
	 * bound to the thread, keep its JDBC connection checked out, hold row locks and an InnoDB read view
	 * indefinitely, and be silently reused by the next unit of work on that thread.
	 * <p>
	 * Sessions bound by another owner (e.g. OpenSessionInViewFilter) and sessions in use by an active
	 * Spring transaction are left untouched.
	 *
	 * @return true if a session was still bound to the thread and had to be released
	 * @since 2.9.0
	 */
	default boolean releaseThreadSession() {
		return false;
	}

	/**
	 * @see org.openmrs.api.context.Context#clearSession()
	 */
	public void clearSession();

	/**
	 * @see org.openmrs.api.context.Context#flushSession()
	 */
	public void flushSession();

	/**
	 * Used to clear a cached object out of a session in the middle of a unit of work. Future updates to
	 * this object will not be saved. Future gets of this object will not fetch this cached copy
	 *
	 * @param obj The object to evict/remove from the session
	 * @see org.openmrs.api.context.Context#evictFromSession(Object)
	 */
	public void evictFromSession(Object obj);

	/**
	 * Evicts the entity data for a particular entity instance.
	 *
	 * @param object entity instance to evict from the DB cache
	 * @see org.openmrs.api.context.Context#evictEntity(OpenmrsObject)
	 */
	public void evictEntity(OpenmrsObject object);

	/**
	 * Evicts all entity data of a particular class from the given region.
	 *
	 * @param entityClass entity class to evict from the DB cache
	 * @see org.openmrs.api.context.Context#evictAllEntities(Class)
	 */
	public void evictAllEntities(Class<?> entityClass);

	/**
	 * Evicts data from all cache regions.
	 *
	 * @see org.openmrs.api.context.Context#clearEntireCache()
	 */
	public void clearEntireCache();

	/**
	 * Used to re-read the state of the given instance from the underlying database.
	 *
	 * @since 2.0
	 * @param obj The object to refresh from the database in the session
	 * @see org.openmrs.api.context.Context#refreshEntity(Object)
	 */
	public void refreshEntity(Object obj);

	/**
	 * Starts the OpenMRS System
	 * <p>
	 * Should be called prior to any kind of activity
	 *
	 * @param props Properties
	 */
	public void startup(Properties props);

	/**
	 * Stops the OpenMRS System Should be called after all activity has ended and application is closing
	 */
	public void shutdown();

	/**
	 * Merge in the default properties defined for this database connection
	 *
	 * @param runtimeProperties The current user specific runtime properties
	 */
	public void mergeDefaultRuntimeProperties(Properties runtimeProperties);

	/**
	 * Updates the search index if necessary.
	 * <p>
	 * The update is triggered if {@link OpenmrsConstants#GP_SEARCH_INDEX_VERSION} is blank or the value
	 * does not match {@link OpenmrsConstants#SEARCH_INDEX_VERSION}.
	 */
	public void setupSearchIndex();

	/**
	 * @see Context#updateSearchIndex()
	 */
	public void updateSearchIndex();

	/**
	 * @see Context#updateSearchIndexAsync()
	 */
	public Future<?> updateSearchIndexAsync();

	/**
	 * @see Context#updateSearchIndexForObject(Object)
	 */
	public void updateSearchIndexForObject(Object object);

	/**
	 * @see Context#updateSearchIndexForType(Class)
	 */
	public void updateSearchIndexForType(Class<?> type);

	/**
	 * @see Context#updateSearchIndex(Class[])
	 */
	public void updateSearchIndex(Class<?>... types);

	/**
	 * @return a Connection from the OpenMRS database connection pool
	 * @since 2.5.7
	 */
	public Connection getDatabaseConnection();
}
