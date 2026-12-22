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

import javax.persistence.LockModeType;
import javax.persistence.Query;
import javax.persistence.criteria.CriteriaBuilder;
import javax.persistence.criteria.CriteriaQuery;
import javax.persistence.criteria.Join;
import javax.persistence.criteria.Predicate;
import javax.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.apache.commons.collections.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.StandardBasicTypes;
import org.openmrs.Person;
import org.openmrs.PersonName;
import org.openmrs.Privilege;
import org.openmrs.Role;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.Daemon;
import org.openmrs.api.db.DAOException;
import org.openmrs.api.db.LoginCredential;
import org.openmrs.api.db.StoredRole;
import org.openmrs.api.db.UserDAO;
import org.openmrs.api.db.UserSecurityStateDAO;
import org.openmrs.api.impl.UserServiceImpl;
import org.openmrs.patient.impl.LuhnIdentifierValidator;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.openmrs.util.Security;
import org.openmrs.util.UserByNameComparator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Hibernate specific database methods for the UserService
 * 
 * @see org.openmrs.api.context.Context
 * @see org.openmrs.api.db.UserDAO
 * @see org.openmrs.api.UserService
 */
public class HibernateUserDAO implements UserDAO {
	
	private static final Logger log = LoggerFactory.getLogger(HibernateUserDAO.class);
	
	private static final long DEFAULT_UNLOCK_ACCOUNT_WAITING_TIME = TimeUnit.MINUTES.toMillis(5);

	private static final long DEFAULT_ALLOWED_SECRET_ANSWER_ATTEMPTS = 5;

	/**
	 * Hibernate session factory
	 */
	private SessionFactory sessionFactory;
	
	@Autowired
	private UserSecurityStateDAO userSecurityStateDao;
	
	/**
	 * Set session factory
	 * 
	 * @param sessionFactory
	 */
	public void setSessionFactory(SessionFactory sessionFactory) {
		this.sessionFactory = sessionFactory;
	}
	
	/**
	 * Rejects any call that did not arrive via {@link org.openmrs.api.UserService}, which is the only
	 * supported way to change a user's password or login credential. The permit the service raises
	 * covers the whole of the single DAO call it brackets, so a guarded method reached from within
	 * another one is allowed.
	 *
	 * @param message the message for the {@link DAOException} thrown when the permit is absent
	 * @see UserServiceImpl.UserPasswordGuard
	 */
	private static void requireUserService(String message) {
		if (!UserServiceImpl.UserPasswordGuard.isPermitted()) {
			throw new DAOException(message);
		}
	}

	/**
	 * @see org.openmrs.api.UserService#saveUser(org.openmrs.User, java.lang.String)
	 */
	@Override
	public User saveUser(User user, String password) {
		requireUserService("Illegal attempt to save user from unknown caller");

		// only change the user's password when creating a new user
		boolean isNewUser = user.getUserId() == null;

		Session currentSession = sessionFactory.getCurrentSession();
		// Attach only stored Roles. User->Role has no cascade, so saving a user never creates or
		// rewrites a role; a role name that isn't stored is dropped. The set is left alone when every
		// role is already managed, so Hibernate doesn't rewrite an unchanged user_role collection.
		if (user.getRoles() != null && !user.getRoles().stream().allMatch(currentSession::contains)) {
			Set<Role> managedRoles = new LinkedHashSet<>();
			for (Role role : user.getRoles()) {
				if (!currentSession.contains(role)) {
					Role managedRole = currentSession.get(Role.class, role.getRole());
					if (managedRole != null) {
						managedRoles.add(managedRole);
					}
				} else {
					managedRoles.add(role);
				}
			}
			user.getRoles().clear();
			user.getRoles().addAll(managedRoles);
		}

		currentSession.saveOrUpdate(user);

		if (isNewUser && password != null) {
			/* In OpenMRS, we are using generation strategy as native which will convert to IDENTITY 
			 for MySQL and SEQUENCE for PostgreSQL. When using IDENTITY strategy, hibernate directly 
			 issues insert statements where as with  SEQUENCE strategy hibernate only increments 
			 sequences and issues insert on session flush ( batching is possible) . 
			 PostgreSQL behaves differently than MySQL because it makes use of SEQUENCE strategy. 
			*/
			sessionFactory.getCurrentSession().flush();
			
			//update the new user with the password
			String salt = Security.getRandomToken();
			String hashedPassword = Security.encodePassword(password + salt);

			updateUserPassword(hashedPassword, salt, Context.getAuthenticatedUserId(), new Date(), user.getUserId());
		}
		
		return user;
	}
	
	/**
	 * @see org.openmrs.api.UserService#getUserByUsername(java.lang.String)
	 */
	@Override
	@SuppressWarnings("unchecked")
	public User getUserByUsername(String username) {
		Query query = sessionFactory.getCurrentSession().createQuery(
		    "from User u where u.retired = '0' and (u.username = ?0 or u.systemId = ?1)");
		query.setParameter(0, username);
		query.setParameter(1, username);
		List<User> users = query.getResultList();
		
		if (users == null || users.isEmpty()) {
			log.warn("request for username '" + username + "' not found");
			return null;
		}
		
		return users.get(0);
	}
	
	/**
	 * @see org.openmrs.api.UserService#getUserByEmail(java.lang.String)
	 */
	@Override
	public User getUserByEmail(String email) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<User> cq = cb.createQuery(User.class);
		Root<User> root = cq.from(User.class);

		cq.where(cb.equal(cb.lower(root.get("email")), email.toLowerCase()));

		return session.createQuery(cq).uniqueResult();
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getLoginCredentialByActivationKey(java.lang.String)
	 */
	@Override
	public LoginCredential getLoginCredentialByActivationKey(String activationKey) {
		String key = Security.encodeString(activationKey);
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<LoginCredential> cq = cb.createQuery(LoginCredential.class);
		Root<LoginCredential> root = cq.from(LoginCredential.class);

		cq.where(cb.like(cb.lower(root.get("activationKey")), MatchMode.START.toCaseSensitivePattern(key)));

		LoginCredential loginCred = session.createQuery(cq).uniqueResult();

		if(loginCred != null) {
			String[] credTokens = loginCred.getActivationKey().split(":");
			if(credTokens[0].equals(key)){
				return loginCred;
			}
		}
		return null;
	}
	
	/**
	 * @see org.openmrs.api.UserService#hasDuplicateUsername(org.openmrs.User)
	 */
	@Override
	public boolean hasDuplicateUsername(String username, String systemId, Integer userId) {
		if (username == null || username.length() == 0) {
			username = "-";
		}
		if (systemId == null || systemId.length() == 0) {
			systemId = "-";
		}
		
		if (userId == null) {
			userId = -1;
		}
		
		String usernameWithCheckDigit = username;
		try {
			//Hardcoding in Luhn since past user IDs used this validator.
			usernameWithCheckDigit = new LuhnIdentifierValidator().getValidIdentifier(username);
		}
		catch (Exception e) {}
		
		Query query = sessionFactory
		        .getCurrentSession()
		        .createQuery(
		            "select count(*) from User u where (u.username = :uname1 or u.systemId = :uname2 or u.username = :sysid1 or u.systemId = :sysid2 or u.systemId = :uname3) and u.userId <> :uid");
		query.setParameter("uname1", username);
		query.setParameter("uname2", username);
		query.setParameter("sysid1", systemId);
		query.setParameter("sysid2", systemId);
		query.setParameter("uname3", usernameWithCheckDigit);
		query.setParameter("uid", userId);
		
		Long count = JpaUtils.getSingleResultOrNull(query);
		
		log.debug("# users found: " + count);
		return (count != null && count != 0);
	}
	
	/**
	 * @see org.openmrs.api.UserService#getUser(java.lang.Integer)
	 */
	@Override
	public User getUser(Integer userId) {

		return sessionFactory.getCurrentSession().get(User.class, userId);
	}
	
	/**
	 * @see org.openmrs.api.UserService#getAllUsers()
	 */
	@Override
	@SuppressWarnings("unchecked")
	public List<User> getAllUsers() throws DAOException {
		return sessionFactory.getCurrentSession().createQuery("from User where not uuid = :daemonUserUuid order by userId")
		        .setParameter("daemonUserUuid", Daemon.getDaemonUserUuid()).list();
	}
	
	/**
	 * @see org.openmrs.api.UserService#deleteUser(org.openmrs.User)
	 */
	@Override
	public void deleteUser(User user) {
		userSecurityStateDao.deleteAll(user.getUserId());
		sessionFactory.getCurrentSession().delete(user);
	}
	
	/**
	 * @see org.openmrs.api.UserService#getUsersByRole(org.openmrs.Role)
	 */
	public List<User> getUsersByRole(Role role) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<User> cq = cb.createQuery(User.class);
		Root<User> root = cq.from(User.class);
		Join<User, Role> roles = root.join("roles");

		Predicate roleLike = cb.like(roles.get("role"), role.getRole());
		Predicate uuidNotEqual = cb.notEqual(root.get("uuid"), Daemon.getDaemonUserUuid());

		cq.where(roleLike, uuidNotEqual).orderBy(cb.asc(root.get("username")));

		return session.createQuery(cq).getResultList();
	}
	
	/**
	 * @see org.openmrs.api.UserService#getAllPrivileges()
	 */
	@Override
	@SuppressWarnings("unchecked")
	public List<Privilege> getAllPrivileges() throws DAOException {
		return sessionFactory.getCurrentSession().createQuery("from Privilege p order by p.privilege").list();
	}
	
	/**
	 * @see org.openmrs.api.UserService#getPrivilege(String)
	 */
	@Override
	public Privilege getPrivilege(String p) throws DAOException {
		return sessionFactory.getCurrentSession().get(Privilege.class, p);
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#deletePrivilege(org.openmrs.Privilege)
	 */
	@Override
	public void deletePrivilege(Privilege privilege) throws DAOException {
		sessionFactory.getCurrentSession().delete(privilege);
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#savePrivilege(org.openmrs.Privilege)
	 */
	@Override
	public Privilege savePrivilege(Privilege privilege) throws DAOException {
		sessionFactory.getCurrentSession().saveOrUpdate(privilege);
		return privilege;
	}
	
	/**
	 * @see org.openmrs.api.UserService#purgeRole(org.openmrs.Role)
	 */
	@Override
	public void deleteRole(Role role) throws DAOException {
		sessionFactory.getCurrentSession().delete(role);
	}
	
	/**
	 * @see org.openmrs.api.UserService#saveRole(org.openmrs.Role)
	 */
	@Override
	public Role saveRole(Role role) throws DAOException {
		Session session = sessionFactory.getCurrentSession();
		// UserService#saveRole loads the role's parents, whose eager childRoles can put another instance
		// of a detached role in the session; saveOrUpdate refuses that, so the role is merged into it
		if (role.getRole() != null && !session.contains(role)) {
			SharedSessionContractImplementor sessionImplementor = (SharedSessionContractImplementor) session;
			EntityPersister persister = sessionImplementor.getFactory().getMetamodel().entityPersister(Role.class);
			Object managed = sessionImplementor.getPersistenceContextInternal()
			        .getEntity(sessionImplementor.generateEntityKey(role.getRole(), persister));
			if (managed != null) {
				return (Role) session.merge(role);
			}
		}
		session.saveOrUpdate(role);
		return role;
	}
	
	/**
	 * @see org.openmrs.api.UserService#getAllRoles()
	 */
	@Override
	@SuppressWarnings("unchecked")
	public List<Role> getAllRoles() throws DAOException {
		return sessionFactory.getCurrentSession().createQuery("from Role r order by r.role").list();
	}
	
	/**
	 * @see org.openmrs.api.UserService#getRole(String)
	 */
	@Override
	public Role getRole(String r) throws DAOException {
		return sessionFactory.getCurrentSession().get(Role.class, r);
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getStoredRole(String)
	 */
	@Override
	public StoredRole getStoredRole(String roleName) throws DAOException {
		return StoredRoleReader.read(sessionFactory.getCurrentSession(), roleName);
	}

	/**
	 * @see org.openmrs.api.db.UserDAO#getStoredRoleNames(Integer)
	 */
	@Override
	public Set<String> getStoredRoleNames(Integer userId) throws DAOException {
		return StoredRoleReader.readUserRoleNames(sessionFactory.getCurrentSession(), userId);
	}

	/**
	 * @see org.openmrs.api.db.UserDAO#getStoredUserId(User)
	 */
	@Override
	public Integer getStoredUserId(User user) throws DAOException {
		Session session = sessionFactory.getCurrentSession();
		if (!session.contains(user)) {
			return user.getUserId();
		}
		// a proxy's own id follows setUserId, so read the id recorded for the entity behind it
		return (Integer) session.getIdentifier(Hibernate.unproxy(user));
	}

	/**
	 * @see org.openmrs.api.db.UserDAO#changePassword(org.openmrs.User, java.lang.String)
	 */
	public void changePassword(User u, String pw) throws DAOException {
		requireUserService("Illegal attempt to change user password from unknown caller");

		// an anonymous caller is the forgot-password flow, in which the user changes their own password
		Integer changedBy = Context.getAuthenticatedUserId();
		if (changedBy == null) {
			changedBy = u.getUserId();
		}
		
		String salt = getLoginCredential(u).getSalt();
		if (StringUtils.isBlank(salt)) {
			salt = Security.getRandomToken();
		}
		String newHashedPassword = Security.encodePassword(pw + salt);

		updateUserPassword(newHashedPassword, salt, changedBy, new Date(), u.getUserId());
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#changeHashedPassword(User, String, String)
	 */
	@Override
	public void changeHashedPassword(User user, String hashedPassword, String salt) throws DAOException {
		requireUserService("Illegal attempt to change user password from unknown caller");

		updateUserPassword(hashedPassword, salt, Context.getAuthenticatedUserId(), new Date(), user.getUserId());
	}
	
	/**
	 * @param newHashedPassword
	 * @param salt
	 * @param userId
	 * @param date
	 * @param userId2
	 */
	private void updateUserPassword(String newHashedPassword, String salt, Integer changedBy, Date dateChanged,
	        Integer userIdToChange) {
		User changeForUser = getUser(userIdToChange);
		if (changeForUser == null) {
			throw new DAOException("Couldn't find user to set password for userId=" + userIdToChange);
		}
		User changedByUser = getUser(changedBy);
		LoginCredential credentials = getLoginCredential(changeForUser);
		credentials.setUserId(userIdToChange);
		credentials.setHashedPassword(newHashedPassword);
		credentials.setSalt(salt);
		credentials.setChangedBy(changedByUser);
		credentials.setDateChanged(dateChanged);
		credentials.setUuid(changeForUser.getUuid());
		credentials.setActivationKey(null);

		saveLoginCredential(credentials);

		unlock(userIdToChange);
	}

	/**
	 * @see UserDAO#unlockUser(User)
	 */
	@Override
	public void unlockUser(User user) {
		unlock(user.getUserId());
	}

	/**
	 * @see UserDAO#isLockedOut(User)
	 */
	@Override
	public boolean isLockedOut(User user) {
		Long lockoutStart = AccountLockoutUtil.getLockoutStartMs(userSecurityStateDao.getValue(user.getUserId(),
		    OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP));
		if (lockoutStart == null) {
			return false;
		}
		long lockoutEnd = AccountLockoutUtil.getLockoutEndTimeMs(lockoutStart, getLockoutCount(user.getUserId()));
		return System.currentTimeMillis() < lockoutEnd;
	}

	private void unlock(Integer userId) {
		userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_LOGIN_ATTEMPTS);
		userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_TIMESTAMP);
		userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_COUNT);
	}

	private long getLockoutCount(Integer userId) {
		return AccountLockoutUtil
		        .getLockoutCount(userSecurityStateDao.getValue(userId, OpenmrsConstants.USER_SECURITY_STATE_LOCKOUT_COUNT));
	}
	
	private long getUnlockTimeMs() {
		try {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			String unlockTimeGPValue = Context.getAdministrationService()
			        .getGlobalProperty(OpenmrsConstants.GP_UNLOCK_ACCOUNT_WAITING_TIME);
			if (StringUtils.isNotBlank(unlockTimeGPValue)) {
				return convertUnlockAccountWaitingTimeGP(unlockTimeGPValue);
			} else {
				return DEFAULT_UNLOCK_ACCOUNT_WAITING_TIME;
			}
		} finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
	}

	private long convertUnlockAccountWaitingTimeGP(String waitingTime) {
		try {
			return TimeUnit.MINUTES.toMillis(Long.parseLong(waitingTime));
		} catch (Exception ex) {
			log.error("Unable to convert the global property " + OpenmrsConstants.GP_UNLOCK_ACCOUNT_WAITING_TIME
			        + "to a valid Long. Using default value of 5");
			return DEFAULT_UNLOCK_ACCOUNT_WAITING_TIME;
		}
	}

	/**
	 * @see org.openmrs.api.UserService#changePassword(java.lang.String, java.lang.String)
	 */
	@Override
	public void changePassword(String oldPassword, String newPassword) throws DAOException {
		requireUserService("Illegal attempt to change user password from unknown caller");

		User u = Context.getAuthenticatedUser();
		LoginCredential credentials = getLoginCredential(u);
		if (!credentials.checkPassword(oldPassword)) {
			log.error("Passwords don't match");
			throw new DAOException("Passwords don't match");
		}
		
		log.info("updating password for {}", u.getUsername());
		
		// update the user with the new password
		String salt = credentials.getSalt();
		String newHashedPassword = Security.encodePassword(newPassword + salt);
		updateUserPassword(newHashedPassword, salt, u.getUserId(), new Date(), u.getUserId());
	}
	
	/**
	 * @see org.openmrs.api.UserService#changeQuestionAnswer(java.lang.String, java.lang.String,
	 *      java.lang.String)
	 */
	@Override
	public void changeQuestionAnswer(String pw, String question, String answer) throws DAOException {
		User u = Context.getAuthenticatedUser();
		
		LoginCredential credentials = getLoginCredential(u);
		if (!credentials.checkPassword(pw)) {
			log.error("Passwords don't match");
			throw new DAOException("Passwords don't match");
		}
		
		changeQuestionAnswer(u, question, answer);
	}
	
	/**
	 * @see org.openmrs.api.UserService#changeQuestionAnswer(User, String, String)
	 */
	@Override
	public void changeQuestionAnswer(User u, String question, String answer) throws DAOException {
		log.info("Updating secret question and answer for " + u.getUsername());
		
		LoginCredential credentials = getLoginCredential(u);
		credentials.setSecretQuestion(question);
		String hashedAnswer = Security.encodeString(answer.toLowerCase() + credentials.getSalt());
		credentials.setSecretAnswer(hashedAnswer);
		credentials.setDateChanged(new Date());
		credentials.setChangedBy(u);

		saveLoginCredential(credentials);
		clearSecretAnswerAttempts(u.getUserId());
	}
	
	/**
	 * @see org.openmrs.api.UserService#isSecretAnswer(User, java.lang.String)
	 */
	@Override
	public boolean isSecretAnswer(User u, String answer) throws DAOException {

		if (StringUtils.isEmpty(answer) || u == null || u.getUserId() == null) {
			return false;
		}

		// as for logins, the user's row is locked so that concurrent answers are checked one at a time
		Integer userId = u.getUserId();
		Session session = sessionFactory.getCurrentSession();
		session.flush();
		Integer lockedUserId = (Integer) session
		        .createNativeQuery("select user_id from users where user_id = ?1 for update")
		        .addScalar("user_id", StandardBasicTypes.INTEGER).setParameter(1, userId).uniqueResult();
		if (lockedUserId == null) {
			return false;
		}

		String lockoutTimeString = userSecurityStateDao.getValue(userId,
		    OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP);
		long lockoutTime = -1;
		if (StringUtils.isNotBlank(lockoutTimeString)) {
			try {
				lockoutTime = Long.parseLong(lockoutTimeString);
			} catch (NumberFormatException e) {
				log.warn("Removing the {} user security state of user {} because it does not hold a number: {}",
				    OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP, userId, lockoutTimeString);
				userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP);
			}
		}
		if (lockoutTime > 0) {
			if (System.currentTimeMillis() - lockoutTime <= getUnlockTimeMs()) {
				// every answer while locked out restarts the wait
				userSecurityStateDao.setValue(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP,
				    String.valueOf(System.currentTimeMillis()));
				log.info("Refusing a secret answer for user {}: too many wrong answers", userId);
				return false;
			}
			clearSecretAnswerAttempts(userId);
		}

		LoginCredential credentials = getLoginCredential(u);
		String answerOnRecord = credentials.getSecretAnswer();
		String hashedAnswer = Security.encodeString(answer.toLowerCase() + credentials.getSalt());
		if (hashedAnswer.equals(answerOnRecord)) {
			clearSecretAnswerAttempts(userId);
			return true;
		}

		long attempts;
		try {
			attempts = userSecurityStateDao.increment(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS);
		} catch (DAOException e) {
			log.warn("Resetting the {} user security state of user {} because it does not hold a number",
			    OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS, userId, e);
			userSecurityStateDao.setValue(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS, "1");
			attempts = 1;
		}
		if (attempts >= getAllowedSecretAnswerAttempts()) {
			userSecurityStateDao.setValue(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP,
			    String.valueOf(System.currentTimeMillis()));
		}
		return false;
	}

	private void clearSecretAnswerAttempts(Integer userId) {
		userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS);
		userSecurityStateDao.delete(userId, OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP);
	}

	private long getAllowedSecretAnswerAttempts() {
		String value;
		try {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			value = Context.getAdministrationService().getGlobalProperty(OpenmrsConstants.GP_ALLOWED_SECRET_ANSWER_ATTEMPTS);
		} finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
		if (StringUtils.isBlank(value)) {
			return DEFAULT_ALLOWED_SECRET_ANSWER_ATTEMPTS;
		}
		try {
			return Long.parseLong(value.trim());
		} catch (NumberFormatException e) {
			log.error("Unable to convert the global property {} to a valid number. Using default value of {}.",
			    OpenmrsConstants.GP_ALLOWED_SECRET_ANSWER_ATTEMPTS, DEFAULT_ALLOWED_SECRET_ANSWER_ATTEMPTS);
			return DEFAULT_ALLOWED_SECRET_ANSWER_ATTEMPTS;
		}
	}
	
	/**
	 * @see UserDAO#getUsers(String, List, boolean, Integer, Integer)
	 */
	@Override
	@SuppressWarnings("unchecked")
	public List<User> getUsers(String name, List<Role> roles, boolean includeRetired, Integer start, Integer length) {
		
		String hqlSelectStart = "select distinct user from User as user inner join user.person.names as name ";
		Query query = createUserSearchQuery(name, roles, includeRetired, hqlSelectStart);
		
		if (start != null) {
			query.setFirstResult(start);
		}
		if (length != null && length > 0) {
			query.setMaxResults(length);
		}
		
		List<User> returnList = query.getResultList();
		
		if (!CollectionUtils.isEmpty(returnList)) {
			returnList.sort(new UserByNameComparator());
		}
		
		return returnList;
	}
	
	/**
	 * @see org.openmrs.api.UserService#generateSystemId()
	 */
	@Override
	public Integer generateSystemId() {
		
		String hql = "select max(userId) from User";
		
		Query query = sessionFactory.getCurrentSession().createQuery(hql);
		
		Object object = JpaUtils.getSingleResultOrNull(query);
		
		Integer id;
		if (object instanceof Number) {
			id = ((Number) JpaUtils.getSingleResultOrNull(query)).intValue() + 1;
		} else {
			log.warn("What is being returned here? Definitely nothing expected object value: '" + object + "' of class: "
			        + object.getClass());
			id = 1;
		}
		
		return id;
	}
	
	/**
	 * @see org.openmrs.api.UserService#getUsersByName(java.lang.String, java.lang.String, boolean)
	 */
	@Override
	public List<User> getUsersByName(String givenName, String familyName, boolean includeRetired) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<User> cq = cb.createQuery(User.class);
		Root<User> root = cq.from(User.class);

		Join<User, Person> personJoin = root.join("person");
		Join<Person, PersonName> nameJoin = personJoin.join("names");

		List<Predicate> predicates = new ArrayList<>();
		predicates.add(cb.equal(nameJoin.get("givenName"), givenName));
		predicates.add(cb.equal(nameJoin.get("familyName"), familyName));
		predicates.add(cb.notEqual(root.get("uuid"), Daemon.getDaemonUserUuid()));


		if (!includeRetired) {
			predicates.add(cb.isFalse(root.get("retired")));
		}

		cq.where(predicates.toArray(predicates.toArray(new Predicate[]{}))).distinct(true);

		return new ArrayList<>(session.createQuery(cq).getResultList());
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getPrivilegeByUuid(java.lang.String)
	 */
	@Override
	public Privilege getPrivilegeByUuid(String uuid) {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, Privilege.class, uuid);
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getRoleByUuid(java.lang.String)
	 */
	@Override
	public Role getRoleByUuid(String uuid) {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, Role.class, uuid);
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getUserByUuid(java.lang.String)
	 */
	@Override
	public User getUserByUuid(String uuid) {
		User ret = null;
		
		if (uuid != null) {
			uuid = uuid.trim();
			ret = HibernateUtil.getUniqueEntityByUUID(sessionFactory, User.class, uuid);
		}
		
		return ret;
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getLoginCredential(org.openmrs.User)
	 */
	@Override
	public LoginCredential getLoginCredential(User user) {
		return sessionFactory.getCurrentSession().get(LoginCredential.class, user.getUserId());
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getLoginCredential(org.openmrs.User)
	 */
	@Override
	public LoginCredential getLoginCredentialByUuid(String uuid) {
		if (uuid == null) {
			return null;
		} else {
			return HibernateUtil.getUniqueEntityByUUID(sessionFactory, LoginCredential.class, uuid.trim());
		}
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#updateLoginCredential(LoginCredential)
	 */
	@Override
	public void updateLoginCredential(LoginCredential credential) {
		requireUserService("Illegal attempt to change user password from unknown caller");

		saveLoginCredential(credential);
	}

	/**
	 * Persists a credential without the service-layer check
	 * {@link #updateLoginCredential(LoginCredential)} applies, for the DAO methods that write a
	 * credential as part of an operation of their own.
	 */
	private void saveLoginCredential(LoginCredential credential) {
		sessionFactory.getCurrentSession().merge(credential);
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getUsersByPerson(org.openmrs.Person, boolean)
	 */
	@Override
	public List<User> getUsersByPerson(Person person, boolean includeRetired) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<User> cq = cb.createQuery(User.class);
		Root<User> root = cq.from(User.class);

		List<Predicate> predicates = new ArrayList<>();
		predicates.add(cb.notEqual(root.get("uuid"), Daemon.getDaemonUserUuid()));

		if (person != null) {
			predicates.add(cb.equal(root.get("person"), person));
		}
		if (!includeRetired) {
			predicates.add(cb.isFalse(root.get("retired")));
		}

		cq.where(predicates.toArray(new Predicate[]{}));
		return session.createQuery(cq).getResultList();
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#getCountOfUsers(String, List, boolean)
	 */
	@Override
	public Integer getCountOfUsers(String name, List<Role> roles, boolean includeRetired) {
		String hqlSelectStart = "select count(distinct user) from User as user inner join user.person.names as name ";
		Query query = createUserSearchQuery(name, roles, includeRetired, hqlSelectStart);
		
		return ((Long) JpaUtils.getSingleResultOrNull(query)).intValue();
	}
	
	/**
	 * Utility methods that creates a hibernate query object from the specified arguments
	 * 
	 * @param name The name of the user to search against
	 * @param roles the roles to match against
	 * @param includeRetired Specifies if retired users should be included or not
	 * @param hqlSelectStart The starting phrase of the select statement that includes the joined
	 *            tables
	 * @return the created hibernate query object
	 */
	private Query createUserSearchQuery(String name, List<Role> roles, boolean includeRetired, String hqlSelectStart) {
		
		log.debug("name: " + name);
		
		name = HibernateUtil.escapeSqlWildcards(name, sessionFactory);
		
		// Create an HQL query like this:
		// select distinct user
		// from User as user inner join user.person.names as name inner join user.roles as role
		// where (user.username like :name1 or ...and for systemId givenName familyName familyName2...)
		//   and (user.username like :name2 or ...and for systemId givenName familyName familyName2...)
		//   ...repeat for all name fragments...
		//	 and role in :roleList 
		//   and user.retired = false
		// order by username asc
		List<String> criteria = new ArrayList<>();
		int counter = 0;
		Map<String, String> namesMap = new HashMap<>();
		if (name != null) {
			name = name.replace(", ", " ");
			String[] names = name.split(" ");
			for (String n : names) {
				if (n != null && n.length() > 0) {
					// compare each fragment of the query against username, systemId, given, middle, family, and family2
					String key = "name" + ++counter;
					String value = n + "%";
					namesMap.put(key, value);
					criteria.add("(user.username like :" + key + " or user.systemId like :" + key
					        + " or name.givenName like :" + key + " or name.middleName like :" + key
					        + " or name.familyName like :" + key + " or name.familyName2 like :" + key + ")");
				}
			}
		}
		
		if (!includeRetired) {
			criteria.add("user.retired = false");
		}
		
		// build the hql query
		StringBuilder hql = new StringBuilder(hqlSelectStart);
		boolean searchOnRoles = false;
		
		if (CollectionUtils.isNotEmpty(roles)) {
			hql.append("inner join user.roles as role ");
			searchOnRoles = true;
		}
		hql.append("where user.uuid != :DAEMON_USER_UUID ");
		
		if (!criteria.isEmpty() || searchOnRoles) {
			hql.append("and ");
		}
		for (Iterator<String> i = criteria.iterator(); i.hasNext();) {
			hql.append(i.next()).append(" ");
			if (i.hasNext()) {
				hql.append("and ");
			}
		}
		
		//Match against the specified roles
		if (searchOnRoles) {
			if (!criteria.isEmpty()) {
				hql.append(" and ");
			}
			hql.append(" role in (:roleList)");
		}
		
		Query query = sessionFactory.getCurrentSession().createQuery(hql.toString());
		query.setParameter("DAEMON_USER_UUID", Daemon.getDaemonUserUuid());
		for (Map.Entry<String, String> e : namesMap.entrySet()) {
			query.setParameter(e.getKey(), e.getValue());
		}
		
		if (searchOnRoles) {
			query.setParameter("roleList", roles);
		}
		
		return query;
	}
	
	/**
	 * @see org.openmrs.api.db.UserDAO#createActivationKey(org.openmrs.User)
	 */
	@Override
	public void setUserActivationKey(LoginCredential credentials) {
		saveLoginCredential(credentials);
	}

	/**
	 * @see org.openmrs.api.db.UserDAO#getLoginCredentialForUpdate(org.openmrs.User)
	 */
	@Override
	public LoginCredential getLoginCredentialForUpdate(User user) {
		LoginCredential credentials = getLoginCredential(user);
		sessionFactory.getCurrentSession().refresh(credentials, LockModeType.PESSIMISTIC_WRITE);
		return credentials;
	}

	/**
	 * @see org.openmrs.api.db.UserDAO#getLastLoginTime(org.openmrs.User)
	 */
	@Override
	public String getLastLoginTime(User user) {
		return user.getUserProperty(OpenmrsConstants.USER_PROPERTY_LAST_LOGIN_TIMESTAMP);
	}
}
