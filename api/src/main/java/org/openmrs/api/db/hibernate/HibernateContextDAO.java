/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db.hibernate;

import java.io.File;
import java.net.URL;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.persistence.LockTimeoutException;
import javax.persistence.PessimisticLockException;

import org.apache.commons.lang3.StringUtils;
import org.hibernate.CacheMode;
import org.hibernate.FlushMode;
import org.hibernate.HibernateException;
import org.hibernate.ScrollableResults;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.search.mapper.orm.Search;
import org.hibernate.search.mapper.orm.session.SearchSession;
import org.hibernate.search.mapper.orm.work.SearchIndexingPlan;
import org.hibernate.stat.QueryStatistics;
import org.hibernate.stat.Statistics;
import org.hibernate.type.StandardBasicTypes;
import org.openmrs.GlobalProperty;
import org.openmrs.OpenmrsObject;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ContextAuthenticationException;
import org.openmrs.api.context.Daemon;
import org.openmrs.api.db.ContextDAO;
import org.openmrs.api.db.DAOException;
import org.openmrs.api.db.StoredRole;
import org.openmrs.api.db.UserDAO;
import org.openmrs.api.db.UserSecurityStateDAO;
import org.openmrs.api.db.hibernate.search.session.SearchSessionFactory;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.OpenmrsUtil;
import org.openmrs.util.PrivilegeConstants;
import org.openmrs.util.Security;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.hibernate5.SessionFactoryUtils;
import org.springframework.orm.hibernate5.SessionHolder;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Hibernate specific implementation of the {@link ContextDAO}. These methods should not be used
 * directly, instead, the methods on the static {@link Context} file should be used.
 * 
 * @see ContextDAO
 * @see Context
 */
public class HibernateContextDAO implements ContextDAO {
	
	private static final Logger log = LoggerFactory.getLogger(HibernateContextDAO.class);
	
	/**
	 * Longest time, in seconds, that login attempts are refused after consecutive failures when the
	 * {@link OpenmrsConstants#GP_MAX_FAILED_LOGIN_BACKOFF_TIME} global property is not configured.
	 */
	private static final long DEFAULT_MAX_FAILED_LOGIN_BACKOFF_SECONDS = 8L;
	
	/**
	 * Highest exponent used when calculating the back-off, keeping the shift well below the point
	 * where it would overflow so that the configured maximum can cap the delay.
	 */
	private static final int MAX_FAILED_LOGIN_BACKOFF_EXPONENT = 30;
	
	/**
	 * The capability that proves to {@link Daemon} this class is allowed to act with daemon
     * permissions.
	 */
	private static volatile Daemon.CallerKey daemonCallerKey;

	/**
	 * Hibernate session factory
	 */
	private SessionFactory sessionFactory;
	
	@Autowired
	private SearchSessionFactory searchSessionFactory;
	
	private UserDAO userDao;
	
	@Autowired
	private UserSecurityStateDAO userSecurityStateDao;
	
	/**
	 * Session factory to use for this DAO. This is usually injected by spring and its application
	 * context.
	 * 
	 * @param sessionFactory
	 */
	public void setSessionFactory(SessionFactory sessionFactory) {
		this.sessionFactory = sessionFactory;
	}
	
	public void setUserDAO(UserDAO userDao) {
		this.userDao = userDao;
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#authenticate(java.lang.String, java.lang.String)
	 */
	@Override
	@Transactional(noRollbackFor = ContextAuthenticationException.class, isolation = Isolation.READ_COMMITTED)
	public User authenticate(String login, String password) throws ContextAuthenticationException {
		String errorMsg = "Invalid username and/or password: " + login;

		Session session = sessionFactory.getCurrentSession();

		User candidateUser = null;

		if (StringUtils.isNotBlank(login)) {
			// loginWithoutDash is used to compare to the system id
			String loginWithDash = login;
			if (login.matches("\\d{2,}")) {
				loginWithDash = login.substring(0, login.length() - 1) + "-" + login.charAt(login.length() - 1);
			}

			try {
				candidateUser = session.createQuery(
					"from User u where (u.username = ?1 or u.systemId = ?2 or u.systemId = ?3) and u.retired = false",
					User.class)
					.setParameter(1, login).setParameter(2, login).setParameter(3, loginWithDash).uniqueResult();
			}
			catch (HibernateException he) {
				log.error("Got hibernate exception while logging in: '{}'", login, he);
			}
			catch (Exception e) {
				log.error("Got regular exception while logging in: '{}'", login, e);
			}
		}

		// only continue if this is a valid username and a nonempty password
		if (candidateUser != null && password != null) {
			log.debug("Candidate user id: {}", candidateUser.getUserId());

			session.flush();
			Integer lockedUserId;
			try {
				lockedUserId = (Integer) session
				        .createNativeQuery("select user_id from users where user_id = ?1 for update")
				        .addScalar("user_id", StandardBasicTypes.INTEGER)
				        .setParameter(1, candidateUser.getUserId()).uniqueResult();
			} catch (LockTimeoutException | PessimisticLockException | org.hibernate.PessimisticLockException e) {
				log.warn("Could not lock the user row for login (login={}, userId={})", login, candidateUser.getUserId(), e);
				throw new ContextAuthenticationException(errorMsg);
			} catch (RuntimeException e) {
				log.error("Could not lock the user row for login (login={}, userId={})", login, candidateUser.getUserId(),
				    e);
				throw new ContextAuthenticationException(errorMsg);
			}
			if (lockedUserId == null) {
				log.info("Failed login attempt (login={}) - {}", login, errorMsg);
				throw new ContextAuthenticationException(errorMsg);
			}
			session.refresh(candidateUser);
			Integer userId = candidateUser.getUserId();

			String lockoutTimeString = userSecurityStateDao.getValue(userId,
			    OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP);
			long lockoutTime = -1;
			if (StringUtils.isNotBlank(lockoutTimeString) && !"0".equals(lockoutTimeString)) {
				try {
					lockoutTime = Long.parseLong(lockoutTimeString);
				} catch (NumberFormatException e) {
					log.warn("Removing the {} user security state of user {} because it does not hold a number: {}",
					    OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP, userId, lockoutTimeString);
					userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP);
				}
			}

			// if they've been locked out, don't continue with the authentication
			if (lockoutTime > 0) {
				// unlock them after x mins, otherwise reset the timestamp
				// to now and make them wait another x mins
				if (!userDao.isLockedOut(candidateUser)) {
					userDao.unlockUser(candidateUser);
				} else {
					userSecurityStateDao.setValue(userId, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP,
					    String.valueOf(System.currentTimeMillis()));
					throw new ContextAuthenticationException(
						"Invalid number of connection attempts. Please try again later.");
				}
			}
			
			long backoffTime = getLoginBackoffTimestamp(userId);
			if (backoffTime > 0 && userSecurityStateDao.getValue(userId,
			    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS) == null) {
				// an unlock resets the counter, so it ends a back-off left over from before the unlock
				userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
				backoffTime = -1L;
			}
			// reject attempts made before the back-off from previous failures has elapsed. The password
			// is not checked, so the attempt is not counted towards the lockout either. Counting it
			// would lock out a user who retries faster than the back-off, and a refusal can never be an
			// extra password guess.
			long backoffRemainingMillis = backoffTime - System.currentTimeMillis();
			if (backoffRemainingMillis > 0) {
				long maxBackoffMillis = TimeUnit.SECONDS.toMillis(getMaxFailedLoginBackoffSeconds());
				if (maxBackoffMillis > 0) {
					// a deadline further away than the current maximum, left over from a larger maximum or
					// stored by a server whose clock is ahead of this one, is cut back to the current maximum
					if (backoffRemainingMillis > maxBackoffMillis) {
						userSecurityStateDao.setValue(userId,
						    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
						    String.valueOf(System.currentTimeMillis() + maxBackoffMillis));
					}
					log.info("Rejected login attempt for {} because the failed-login back-off has not elapsed yet", login);
					throw new ContextAuthenticationException(errorMsg);
				}
			}
			Object[] passwordAndSalt = (Object[]) session
				.createNativeQuery("select password, salt from users where user_id = ?1")
				.addScalar("password", StandardBasicTypes.STRING).addScalar("salt", StandardBasicTypes.STRING)
				.setParameter(1, candidateUser.getUserId()).uniqueResult();

			String passwordOnRecord = (String) passwordAndSalt[0];
			String saltOnRecord = (String) passwordAndSalt[1];

			// if the username and password match, hydrate the user and return it
			if (passwordOnRecord != null && Security.checkPassword(passwordOnRecord, password + saltOnRecord)) {
				// hydrate the user object
				candidateUser.getAllRoles().size();
				candidateUser.getUserProperties().size();
				candidateUser.getPrivileges().size();

				// only clean up if there were some login failures, otherwise all should be clean
				if (userSecurityStateDao.getValue(userId, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS) != null
				        || userSecurityStateDao.getValue(userId,
				            OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP) != null) {
					userDao.unlockUser(candidateUser);
				}
				setLastLoginTime(candidateUser);
				saveUserProperties(candidateUser);

				// Lazy rehash: if the stored hash needs upgrading, re-encode transparently on login
				if (Security.needsUpgrade(passwordOnRecord)) {
					upgradePasswordHash(candidateUser, passwordOnRecord, password + saltOnRecord);
				}

				// skip out of the method early (instead of throwing the exception)
				// to indicate that this is the valid user
				return candidateUser;
			} else {
				// the user failed the username/password, increment their
				// attempts here and set the "lockout" timestamp if necessary
				long attempts;
				try {
					attempts = userSecurityStateDao.increment(userId, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS);
				} catch (DAOException e) {
					log.warn("Resetting the {} user security state of user {} because it does not hold a number",
					    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, userId, e);
					userSecurityStateDao.setValue(userId, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS, "1");
					attempts = 1;
				}

				int allowedFailedLoginCount = 7;
				try {
					Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
					allowedFailedLoginCount = Integer.parseInt(Context.getAdministrationService().getGlobalProperty(
						OpenmrsConstants.GP_ALLOWED_FAILED_LOGINS_BEFORE_LOCKOUT).trim());
				}
				catch (Exception ex) {
					log.error("Unable to convert the global property {} to a valid integer. Using default value of 7.",
						OpenmrsConstants.GP_ALLOWED_FAILED_LOGINS_BEFORE_LOCKOUT);
				}
				finally {
					Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
				}

				if (attempts > allowedFailedLoginCount) {
					// set the user as locked out at this exact time
					userSecurityStateDao.setValue(userId, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP,
					    String.valueOf(System.currentTimeMillis()));
				}
				
				long backoffMillis = calculateFailedLoginBackoffMillis(attempts, getMaxFailedLoginBackoffSeconds());
				if (backoffMillis > 0) {
					userSecurityStateDao.setValue(userId,
					    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP,
					    String.valueOf(System.currentTimeMillis() + backoffMillis));
				}
			}
		}

		// throw this exception only once in the same place with the same
		// message regardless of username/pw combo entered
		log.info("Failed login attempt (login={}) - {}", login, errorMsg);
		throw new ContextAuthenticationException(errorMsg);
	}
	
	private void setLastLoginTime(User candidateUser) {
		candidateUser.setUserProperty(
			OpenmrsConstants.USER_PROPERTY_LAST_LOGIN_TIMESTAMP,
			String.valueOf(System.currentTimeMillis())
		);
	}
	
	/**
	 * Gets the time before which login attempts for the given user must be rejected.
	 *
	 * @param userId the id of the user
	 * @return the back-off timestamp in milliseconds, or a negative value if none is usable
	 */
	private long getLoginBackoffTimestamp(Integer userId) {
		String backoffTimeString = userSecurityStateDao.getValue(userId,
		    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
		if (StringUtils.isNotBlank(backoffTimeString) && !"0".equals(backoffTimeString)) {
			try {
				return Long.parseLong(backoffTimeString);
			} catch (NumberFormatException e) {
				log.warn("Removing the {} user security state of user {} because it does not hold a number: {}",
				    OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP, userId, backoffTimeString);
				userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_BACKOFF_TIMESTAMP);
			}
		}
		return -1L;
	}
	
	/**
	 * Calculates the back-off to apply after the given number of consecutive failed attempts. The
	 * first failure is not backed off, the second waits one second, the third two seconds and so on.
	 *
	 * @param attempts the number of consecutive failed attempts
	 * @param maxBackoffSeconds the maximum delay in seconds
	 * @return the delay in milliseconds
	 */
	static long calculateFailedLoginBackoffMillis(long attempts, long maxBackoffSeconds) {
		if (attempts < 2 || maxBackoffSeconds <= 0) {
			return 0L;
		}
		
		long exponent = Math.min(attempts - 2, MAX_FAILED_LOGIN_BACKOFF_EXPONENT);
		long delaySeconds = 1L << exponent;
		return TimeUnit.SECONDS.toMillis(Math.min(delaySeconds, maxBackoffSeconds));
	}
	
	/**
	 * Reads the maximum failed login back-off from the global property.
	 *
	 * @return the maximum delay in seconds, or zero if the back-off is disabled
	 */
	private long getMaxFailedLoginBackoffSeconds() {
		try {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			String maxBackoffProperty = Context.getAdministrationService().getGlobalProperty(
			    OpenmrsConstants.GP_MAX_FAILED_LOGIN_BACKOFF_TIME);
			if (StringUtils.isNotBlank(maxBackoffProperty)) {
				return Math.max(Long.parseLong(maxBackoffProperty.trim()), 0L);
			}
		} catch (Exception ex) {
			log.error("Unable to read the {} global property. Using the default of {} seconds.",
			    OpenmrsConstants.GP_MAX_FAILED_LOGIN_BACKOFF_TIME, DEFAULT_MAX_FAILED_LOGIN_BACKOFF_SECONDS);
		} finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
		return DEFAULT_MAX_FAILED_LOGIN_BACKOFF_SECONDS;
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#getUserByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserByUuid(String uuid) {
		
		// don't flush here in case we're in the AuditableInterceptor.  Will cause a StackOverflowEx otherwise
		FlushMode flushMode = sessionFactory.getCurrentSession().getHibernateFlushMode();
		sessionFactory.getCurrentSession().setHibernateFlushMode(FlushMode.MANUAL);
		
		User u = HibernateUtil.getUniqueEntityByUUID(sessionFactory, User.class, uuid);
		
		// reset the flush mode to whatever it was before
		sessionFactory.getCurrentSession().setHibernateFlushMode(flushMode);
		
		return u;
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#getUserById(Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserById(Integer userId) {
		Session session = sessionFactory.getCurrentSession();
		FlushMode flushMode = session.getHibernateFlushMode();
		session.setHibernateFlushMode(FlushMode.MANUAL);
		try {
			return session.get(User.class, userId);
		} finally {
			session.setHibernateFlushMode(flushMode);
		}
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#getStoredRoleNames(Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public Set<String> getStoredRoleNames(Integer userId) {
		return StoredRoleReader.readUserRoleNames(sessionFactory.getCurrentSession(), userId);
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#getStoredRole(String)
	 */
	@Override
	@Transactional(readOnly = true)
	public StoredRole getStoredRole(String roleName) {
		return StoredRoleReader.read(sessionFactory.getCurrentSession(), roleName);
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#getUserByUsername(String)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserByUsername(String username) {
		return userDao.getUserByUsername(username);
	}
	
	/**
	 * @throws Exception 
	 * @see org.openmrs.api.db.ContextDAO#createUser(User, String)
	 */
	@Override
	@Transactional
	public User createUser(User user, String password, List<String> roleNames) throws Exception {
		return Daemon.createUser(user, password, roleNames, daemonCallerKey());
	}
	
	/**
	 * Call the UserService to save the given user while proxying the privileges needed to do so.
	 * 
	 * @param user the User to save
	 */
	private void saveUserProperties(User user) {
		sessionFactory.getCurrentSession().update(user);
	}
	
	/**
	 * Re-encodes a user's password with the configured encoder, in the login's own transaction. authenticate()
	 * has locked the user's row before it reads the password, so nothing else can change the hash in between,
	 * and the conditional UPDATE only guards a change made through this same session. A failure is logged and
	 * does not make authenticate() throw, but if the UPDATE itself fails Hibernate marks the login's transaction
	 * rollback-only, so the login's own writes (last login time, failed-attempt reset) are discarded. Private on
	 * purpose: it changes a user's credential, so it must only be reachable from authenticate().
	 *
	 * @param user the authenticated user
	 * @param oldHash the hash currently stored for the user, used to skip the write if it has changed
	 * @param rawPasswordWithSalt the plaintext password followed by the legacy salt, as checked at login
	 */
	private void upgradePasswordHash(User user, String oldHash, String rawPasswordWithSalt) {
		try {
			String newHash = Security.encodePassword(rawPasswordWithSalt);
			boolean upgraded = conditionallyUpdateUserPassword(user.getUserId(), oldHash, newHash, user.getUserId(),
				new Date());
			if (upgraded) {
				log.info("Successfully upgraded password hash for user: {}", user);
			} else {
				log.debug("Password upgrade skipped for user {} - already changed", user);
			}
		}
		catch (Exception e) {
			log.error("Failed to upgrade password hash for user {}", user, e);
		}
	}

	private boolean conditionallyUpdateUserPassword(Integer userId, String oldHashedPassword,
			String newHashedPassword, Integer changedBy, Date dateChanged) {
		String sql = "UPDATE users SET password = :newHash, date_changed = :dateChanged, changed_by = :changedBy "
				+ "WHERE user_id = :userId AND password = :oldHash";
		int rows = sessionFactory.getCurrentSession().createNativeQuery(sql).addSynchronizedQuerySpace("users")
				.setParameter("newHash", newHashedPassword)
				.setParameter("dateChanged", dateChanged)
				.setParameter("changedBy", changedBy)
				.setParameter("userId", userId)
				.setParameter("oldHash", oldHashedPassword)
				.executeUpdate();
		return rows > 0;
	}
	
	/**
	 * @see org.openmrs.api.context.Context#openSession()
	 */
	@Override
	public void openSession() {
		log.debug("HibernateContext: Opening Hibernate Session");
		Object value = TransactionSynchronizationManager.getResource(sessionFactory);
		if (value instanceof ContextSessionHolder) {
			log.debug("Participating in existing session ({})", sessionFactory.hashCode());
			((ContextSessionHolder) value).openCount++;
		} else if (value != null) {
			log.debug("Participating in session bound by another owner ({})", sessionFactory.hashCode());
		} else {
			log.debug("Registering session with synchronization manager ({})", sessionFactory.hashCode());
			Session session = sessionFactory.openSession();
			session.setHibernateFlushMode(FlushMode.MANUAL);
			TransactionSynchronizationManager.bindResource(sessionFactory, new ContextSessionHolder(session));
		}
	}
	
	/**
	 * @see org.openmrs.api.context.Context#closeSession()
	 */
	@Override
	public void closeSession() {
		log.debug("HibernateContext: closing Hibernate Session");
		Object value = TransactionSynchronizationManager.getResource(sessionFactory);
		if (value instanceof ContextSessionHolder) {
			ContextSessionHolder holder = (ContextSessionHolder) value;
			if (holder.openCount == 1 && holder.isInSpringTransaction()) {
				log.warn("Ignoring closeSession() without a matching openSession() inside a transaction",
				    new IllegalStateException("Unmatched closeSession() call"));
				return;
			}

			if (--holder.openCount > 0) {
				log.debug("Participating in existing session, so not releasing session through synchronization manager");
				return;
			}

			log.debug("Unbinding session from synchronization manager ({})", sessionFactory.hashCode());
			TransactionSynchronizationManager.unbindResource(sessionFactory);
			try {
				holder.getSession().close();
			} catch (RuntimeException e) {
				log.error("Unexpected exception on closing Hibernate Session", e);
			}
		} else if (value != null) {
			log.debug("Not closing a session this thread did not open ({})", sessionFactory.hashCode());
		}
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#releaseThreadSession()
	 */
	@Override
	public boolean releaseThreadSession() {
		Object value = TransactionSynchronizationManager.getResource(sessionFactory);
		if (!(value instanceof ContextSessionHolder)) {
			return false;
		}
		ContextSessionHolder holder = (ContextSessionHolder) value;
		if (holder.isInSpringTransaction()) {
			log.warn("Not releasing thread session: a Spring transaction is still active on it");
			return false;
		}
		
		TransactionSynchronizationManager.unbindResource(sessionFactory);
		Session session = holder.getSession();
		if (!session.isOpen()) {
			return true;
		}
		try {
			if (session.getTransaction().isActive()) {
				session.getTransaction().rollback();
			}
			// The JDBC connection is handed out with autocommit=false, so reads or flushes made outside a
			// Spring transaction leave an implicit InnoDB transaction open. Roll it back explicitly rather
			// than relying on pool check-in behaviour.
			session.doWork(connection -> {
				if (!connection.getAutoCommit()) {
					connection.rollback();
				}
			});
		}
		catch (RuntimeException e) {
			log.error("Failed to roll back leaked thread session", e);
		}
		finally {
			// Always close, so the connection goes back to the pool even if the rollback failed
			try {
				session.close();
			}
			catch (RuntimeException e) {
				log.error("Failed to close leaked thread session", e);
			}
		}
		return true;
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#clearSession()
	 */
	@Override
	@Transactional
	public void clearSession() {
		sessionFactory.getCurrentSession().clear();
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#evictFromSession(java.lang.Object)
	 */
	@Override
	public void evictFromSession(Object obj) {
		sessionFactory.getCurrentSession().evict(obj);
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#evictEntity(OpenmrsObject)
	 */
	@Override
	public void evictEntity(OpenmrsObject obj) {
		sessionFactory.getCache().evictEntity(obj.getClass(), obj.getId());
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#evictAllEntities(Class)
	 */
	@Override
	public void evictAllEntities(Class<?> entityClass) {
		sessionFactory.getCache().evictEntityRegion(entityClass);
		sessionFactory.getCache().evictCollectionRegions();
		sessionFactory.getCache().evictQueryRegions();
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#clearEntireCache()
	 */
	@Override
	public void clearEntireCache() {
		sessionFactory.getCache().evictAllRegions();
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#refreshEntity(Object)
	 */
	@Override
	public void refreshEntity(Object obj) {
		sessionFactory.getCurrentSession().refresh(obj);
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#flushSession()
	 */
	@Override
	@Transactional
	public void flushSession() {
		sessionFactory.getCurrentSession().flush();
	}
	
	/**
	 * @see org.openmrs.api.context.Context#startup(Properties)
	 */
	@Override
	@Transactional
	public void startup(Properties properties) {
	}
	
	/**
	 * @see org.openmrs.api.context.Context#shutdown()
	 */
	@Override
	public void shutdown() {
		if (log.isInfoEnabled()) {
			showUsageStatistics();
		}
		
		if (sessionFactory != null) {
			
			log.debug("Closing any open sessions");
			closeSession();
			
			log.debug("Shutting down threadLocalSession factory");
			if (!sessionFactory.isClosed()) {
				sessionFactory.close();
			}
			
			log.debug("The threadLocalSession has been closed");
			
		} else {
			log.error("SessionFactory is null");
		}
		
	}
	
	/**
	 * Convenience method to print out the hibernate cache usage stats to the log
	 */
	private void showUsageStatistics() {
		if (sessionFactory.getStatistics().isStatisticsEnabled()) {
			log.debug("Getting query statistics: ");
			Statistics stats = sessionFactory.getStatistics();
			for (String query : stats.getQueries()) {
				log.info("QUERY: " + query);
				QueryStatistics qstats = stats.getQueryStatistics(query);
				log.info("Cache Hit Count : " + qstats.getCacheHitCount());
				log.info("Cache Miss Count: " + qstats.getCacheMissCount());
				log.info("Cache Put Count : " + qstats.getCachePutCount());
				log.info("Execution Count : " + qstats.getExecutionCount());
				log.info("Average time    : " + qstats.getExecutionAvgTime());
				log.info("Row Count       : " + qstats.getExecutionRowCount());
			}
		}
	}
	
	/**
	 * Takes the default properties defined in /metadata/api/hibernate/hibernate.default.properties
	 * and merges it into the user-defined runtime properties
	 * 
	 * @see org.openmrs.api.db.ContextDAO#mergeDefaultRuntimeProperties(java.util.Properties)
	 * <strong>Should</strong> merge default runtime properties
	 */
	@Override
	public void mergeDefaultRuntimeProperties(Properties runtimeProperties) {
		
		Map<String, String> cache = new HashMap<>();
		// loop over runtime properties and precede each with "hibernate" if
		// it isn't already
		for (Map.Entry<Object, Object> entry : runtimeProperties.entrySet()) {
			Object key = entry.getKey();
			String prop = (String) key;
			String value = (String) entry.getValue();
			log.trace("Setting property: " + prop + ":" + value);
			if (!prop.startsWith("hibernate") && !runtimeProperties.containsKey("hibernate." + prop)) {
				cache.put("hibernate." + prop, value);
			}
		}
		runtimeProperties.putAll(cache);
		
		// load in the default hibernate properties from hibernate.default.properties
		Properties props = new Properties();
		URL url = getClass().getResource("/hibernate.default.properties");
		File file = new File(url.getPath());
		OpenmrsUtil.loadProperties(props, file);
		
		// add in all default properties that don't exist in the runtime
		// properties yet
		for (Map.Entry<Object, Object> entry : props.entrySet()) {
			if (!runtimeProperties.containsKey(entry.getKey())) {
				runtimeProperties.put(entry.getKey(), entry.getValue());
			}
		}
	}
	
	@Override
	@Transactional
	public void updateSearchIndexForType(Class<?> type) {
		Session session = sessionFactory.getCurrentSession();
		SearchSession searchSession = searchSessionFactory.getSearchSession();
		SearchIndexingPlan indexingPlan = searchSession.indexingPlan();
		
		//Prepare session for batch work
		session.flush();
		indexingPlan.execute();
		session.clear();

		//Purge all search indexes of the given type
		Search.mapping(sessionFactory).scope(type).workspace().purge();
		
		FlushMode flushMode = session.getHibernateFlushMode();
		CacheMode cacheMode = session.getCacheMode();
		try {
			session.setHibernateFlushMode(FlushMode.MANUAL);
			session.setCacheMode(CacheMode.IGNORE);

			//Scrollable results will avoid loading too many objects in memory
			try (ScrollableResults results = HibernateUtil.getScrollableResult(sessionFactory, type, 1000)) {
				int index = 0;
				while (results.next()) {
					index++;
					//index each element
					indexingPlan.addOrUpdate(results.get(0));
					if (index % 1000 == 0) {
						//apply changes to search indexes
						indexingPlan.execute();
						//free memory since the queue is processed
						session.clear();
						// reset index to avoid overflows
						index = 0;
					}
				}
			} finally {
				indexingPlan.execute();
				session.clear();
			}
		}
		finally {
			session.setHibernateFlushMode(flushMode);
			session.setCacheMode(cacheMode);
		}
	}

	@Override
	@Transactional
	public void updateSearchIndex(Class<?>... types) {
		try {
			searchSessionFactory.getSearchSession().massIndexer(types).startAndWait();
		} catch (InterruptedException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * @see org.openmrs.api.db.ContextDAO#updateSearchIndexForObject(java.lang.Object)
	 */
	@Override
	@Transactional
	public void updateSearchIndexForObject(Object object) {
		SearchIndexingPlan indexingPlan = searchSessionFactory.getSearchSession().indexingPlan();
		indexingPlan.addOrUpdate(object);
		indexingPlan.execute();
	}
	
	/**
	 * @see org.openmrs.api.db.ContextDAO#setupSearchIndex()
	 */
	@Override
	public void setupSearchIndex() {
		try {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			String gp = Context.getAdministrationService().getGlobalProperty(OpenmrsConstants.GP_SEARCH_INDEX_VERSION, "");

			if (!OpenmrsConstants.SEARCH_INDEX_VERSION.toString().equals(gp)) {
				updateSearchIndex();
			}
		}
		finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
	}
	
	/**
	 * @see ContextDAO#updateSearchIndex()
	 */
	@Override
	public void updateSearchIndex() {
		try {
			log.warn("Updating the search index... It may take a few minutes.");
			searchSessionFactory.getSearchSession().massIndexer().startAndWait();
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			GlobalProperty gp = Context.getAdministrationService().getGlobalPropertyObject(
			    OpenmrsConstants.GP_SEARCH_INDEX_VERSION);
			if (gp == null) {
				gp = new GlobalProperty(OpenmrsConstants.GP_SEARCH_INDEX_VERSION);
			}
			gp.setPropertyValue(OpenmrsConstants.SEARCH_INDEX_VERSION.toString());
			Context.getAdministrationService().saveGlobalProperty(gp);
			log.info("Finished updating the search index");
		}
		catch (Exception e) {
			throw new RuntimeException("Failed to update the search index", e);
		}
		finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
	}

	/**
	 * @see ContextDAO#updateSearchIndexAsync()
	 */
	@Override
	public Future<?> updateSearchIndexAsync() {
		try {
			log.info("Started asynchronously updating the search index...");
			return searchSessionFactory.getSearchSession().massIndexer().start().toCompletableFuture();
		}
		catch (Exception e) {
			throw new RuntimeException("Failed to start asynchronous search index update", e);
		}
	}

	/**
	 * @see ContextDAO#getDatabaseConnection() 
	 */
	public Connection getDatabaseConnection() {
		try {
			return SessionFactoryUtils.getDataSource(sessionFactory).getConnection();
		}
		catch (SQLException e) {
			throw new RuntimeException("Unable to retrieve a database connection", e);
		}
	}

	/**
	 * Receives the {@link Daemon} caller key. Called only by {@link Daemon} during its initialization.
	 *
	 * @param callerKey the caller key issued by {@link Daemon}
	 * @since 3.0.0, 2.9.0, 2.8.9
	 */
	public static void setDaemonCallerKey(Daemon.CallerKey callerKey) {
		if (callerKey != null && daemonCallerKey == null) {
			daemonCallerKey = callerKey;
		}
	}

	private static Daemon.CallerKey daemonCallerKey() {
		if (daemonCallerKey == null) {
			// Guarantee Daemon has initialized and therefore handed us the key, regardless of the order in
			// which the two classes were first loaded.
			Daemon.ensureInitialized();
		}
		return daemonCallerKey;
	}

	/**
	 * Marks a session bound by {@link #openSession()}, the only kind {@link #closeSession()} unbinds
	 * and closes. Any other session bound to the thread belongs to whoever bound it, such as a Spring
	 * transaction or {@code OpenSessionInViewFilter}, which releases it. Closing a transaction's
	 * session here would leave the JDBC connection bound alongside it and break the next transaction on
	 * the thread.
	 * <p>
	 * The holder counts the {@link #openSession()} calls it has not yet seen closed. The count lives on
	 * the holder, rather than in a thread-local, so an unmatched open on some other session cannot keep
	 * this one from closing. It needs no synchronization, as a bound resource is only reachable from
	 * its own thread.
	 */
	private static final class ContextSessionHolder extends SessionHolder {

		private int openCount = 1;

		private ContextSessionHolder(Session session) {
			super(session);
		}

		/**
		 * Whether a Spring transaction manager is using this session. The flag is set when the transaction
		 * begins and cleared only once its cleanup has finished, after the completion callbacks.
		 */
		private boolean isInSpringTransaction() {
			return isTransactionActive();
		}
	}
}
