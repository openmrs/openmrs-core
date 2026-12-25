/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.impl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import org.apache.commons.lang3.RandomStringUtils;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.collection.spi.PersistentCollection;
import org.openmrs.Person;
import org.openmrs.Privilege;
import org.openmrs.Role;
import org.openmrs.User;
import org.openmrs.UserSecurityState;
import org.openmrs.annotation.Logging;
import org.openmrs.api.APIException;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.CannotDeleteRoleWithChildrenException;
import org.openmrs.api.InvalidActivationKeyException;
import org.openmrs.api.InvalidSecretAnswerException;
import org.openmrs.api.RefByUuid;
import org.openmrs.api.UserService;
import org.openmrs.api.cache.RolePrivilegeCache;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.Daemon;
import org.openmrs.api.db.DAOException;
import org.openmrs.api.db.LoginCredential;
import org.openmrs.api.db.StoredRole;
import org.openmrs.api.db.UserDAO;
import org.openmrs.api.db.UserSecurityStateDAO;
import org.openmrs.messagesource.MessageSourceService;
import org.openmrs.notification.MessageException;
import org.openmrs.patient.impl.LuhnIdentifierValidator;
import org.openmrs.util.LocaleUtility;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.OpenmrsUtil;
import org.openmrs.util.PrivilegeConstants;
import org.openmrs.util.RoleConstants;
import org.openmrs.util.Security;
import org.openmrs.validator.ValidateUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Default implementation of the user service. This class should not be used on its own. The current
 * OpenMRS implementation should be fetched from the Context
 *
 * @see org.openmrs.api.UserService
 * @see org.openmrs.api.context.Context
 */
@Service("userService")
@Transactional
public class UserServiceImpl extends BaseOpenmrsService implements UserService, RefByUuid {

	private static final Logger log = LoggerFactory.getLogger(UserServiceImpl.class);

	@Autowired
	protected UserDAO dao;

	@Autowired
	private UserSecurityStateDAO userSecurityStateDao;

	@Autowired
	private RolePrivilegeCache rolePrivilegeCache;

	private static final int MAX_VALID_TIME = 12 * 60 * 60 * 1000; //Period of 12 hours

	private static final int MIN_VALID_TIME = 60 * 1000; //Period of 1 minute

	private static final int DEFAULT_VALID_TIME = 10 * 60 * 1000; //Default time of 10 minute

	public UserServiceImpl() {
	}

	public void setUserDAO(UserDAO dao) {
		this.dao = dao;
	}

	/**
	 * Thread-scoped permit that marks the current thread as executing inside the user service. The
	 * {@link UserDAO} implementation consults {@link #isPermitted()} before mutating a user's password
	 * or login credential, so that those mutations can only happen on a code path that went through
	 * {@link UserService} rather than straight to the DAO.
	 * <p>
	 * The permit is raised and lowered by {@code UserServiceImpl} alone: {@code enter()} and
	 * {@code exit()} are private, and only a nestmate of {@code UserServiceImpl} can reach them. It is
	 * re-entrant, so a service call nested inside another one leaves the permit raised until the
	 * outermost call returns.
	 * <p>
	 * Reflection can still forge a permit. That is acceptable: this guards against accidentally routing
	 * credential changes around the service layer, not against hostile code sharing the JVM, which
	 * could already reach the DAO by other means.
	 *
	 * @since 2.8.10
	 */
	public static final class UserPasswordGuard {

		private static final ThreadLocal<Integer> DEPTH = new ThreadLocal<>();

		private UserPasswordGuard() {
		}

		private static void enter() {
			Integer depth = DEPTH.get();
			DEPTH.set(depth == null ? 1 : depth + 1);
		}

		private static void exit() {
			Integer depth = DEPTH.get();
			if (depth == null || depth <= 1) {
				DEPTH.remove();
			} else {
				DEPTH.set(depth - 1);
			}
		}

		/**
		 * @return true if the calling thread is currently executing inside the user service
		 */
		public static boolean isPermitted() {
			return DEPTH.get() != null;
		}
	}

	/**
	 * The service's single entry point to {@link UserDAO#saveUser(User, String)}, raising the permit
	 * that the DAO requires of anything that can change a password.
	 *
	 * @see UserPasswordGuard
	 */
	private User daoSaveUser(User user, String password) {
		UserPasswordGuard.enter();
		try {
			return dao.saveUser(user, password);
		} finally {
			UserPasswordGuard.exit();
		}
	}

	/**
	 * The service's single entry point to {@link UserDAO#changePassword(User, String)}.
	 *
	 * @see UserPasswordGuard
	 */
	private void daoChangePassword(User user, String newPassword) {
		UserPasswordGuard.enter();
		try {
			dao.changePassword(user, newPassword);
		} finally {
			UserPasswordGuard.exit();
		}
	}

	/**
	 * The service's single entry point to {@link UserDAO#changeHashedPassword(User, String, String)}.
	 *
	 * @see UserPasswordGuard
	 */
	private void daoChangeHashedPassword(User user, String hashedPassword, String salt) {
		UserPasswordGuard.enter();
		try {
			dao.changeHashedPassword(user, hashedPassword, salt);
		} finally {
			UserPasswordGuard.exit();
		}
	}

	/**
	 * @return the validTime for which the password reset activation key will be valid
	 */
	private int getValidTime() {
		String validTimeGp = Context.getAdministrationService()
		        .getGlobalProperty(OpenmrsConstants.GP_PASSWORD_RESET_VALIDTIME);
		final int validTime = StringUtils.isBlank(validTimeGp) ? DEFAULT_VALID_TIME : Integer.parseInt(validTimeGp);
		//if valid time is less that a minute or greater than 12hrs reset valid time to 1 minutes else set it to the required time.
		return (validTime < MIN_VALID_TIME) || (validTime > MAX_VALID_TIME) ? DEFAULT_VALID_TIME : validTime;
	}

	/**
	 * @see org.openmrs.api.UserService#createUser(org.openmrs.User, java.lang.String)
	 */
	@Override
	public User createUser(User user, String password) throws APIException {
		if (user.getUserId() != null) {
			throw new APIException("This method can be used for only creating new users");
		}

		Context.requirePrivilege(PrivilegeConstants.ADD_USERS);

		useStoredRoles(user);
		checkPrivileges(user);

		// if a password wasn't supplied, throw an error
		if (password == null || password.isEmpty()) {
			throw new APIException("User.creating.password.required", (Object[]) null);
		}

		if (hasDuplicateUsername(user)) {
			throw new DAOException(
			        "Username " + user.getUsername() + " or system id " + user.getSystemId() + " is already in use.");
		}

		// TODO Check required fields for user!!
		if (user.getPerson() == null) {
			throw new APIException("User.creating.person.required", (Object[]) null);
		}

		if (StringUtils.isBlank(user.getUsername()) && StringUtils.isBlank(user.getSystemId())) {
			throw new APIException("User.creating.username.required", (Object[]) null);
		}

		OpenmrsUtil.validatePassword(user.getUsername(), password, user.getSystemId());

		return daoSaveUser(user, password);
	}

	/**
	 * @see org.openmrs.api.UserService#getUser(java.lang.Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUser(Integer userId) throws APIException {
		return dao.getUser(userId);
	}

	/**
	 * @see org.openmrs.api.UserService#getUserByUsername(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserByUsername(String username) throws APIException {
		return dao.getUserByUsername(username);
	}

	/**
	 * @see org.openmrs.api.UserService#hasDuplicateUsername(org.openmrs.User)
	 */
	@Override
	@Transactional(readOnly = true)
	public boolean hasDuplicateUsername(User user) throws APIException {
		return dao.hasDuplicateUsername(user.getUsername(), user.getSystemId(), user.getUserId());
	}

	/**
	 * @see org.openmrs.api.UserService#getUsersByRole(org.openmrs.Role)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<User> getUsersByRole(Role role) throws APIException {
		List<Role> roles = new ArrayList<>();
		roles.add(role);

		return Context.getUserService().getUsers(null, roles, false);
	}

	/**
	 * @see org.openmrs.api.UserService#saveUser(org.openmrs.User)
	 */
	@Override
	@CacheEvict(value = "userSearchLocales", allEntries = true)
	public User saveUser(User user) throws APIException {
		if (user.getUserId() == null) {
			throw new APIException("This method can be called only to update existing users");
		}

		Context.requirePrivilege(PrivilegeConstants.EDIT_USERS);
		// checked against the roles as stored, since the save may be what removes superuser status
		requireCanChangeSuperUser(user.getUserId());

		useStoredRoles(user);
		checkPrivileges(user);

		if (hasDuplicateUsername(user)) {
			throw new DAOException(
			        "Username " + user.getUsername() + " or system id " + user.getSystemId() + " is already in use.");
		}

		User saved = daoSaveUser(user, null);
		if (user.getUserId().equals(Context.getUserContext().getAuthenticatedUserId())) {
			refreshAuthenticatedUserOnCommit();
		}
		return saved;
	}

	/**
	 * Privilege checks use the roles the authenticated user held when loaded, so once a change to their
	 * own roles is stored, they are loaded again. Other sessions of the same user keep the roles they
	 * loaded until they're refreshed.
	 */
	private void refreshAuthenticatedUserOnCommit() {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			Context.refreshAuthenticatedUser();
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

			@Override
			public void afterCommit() {
				Context.refreshAuthenticatedUser();
			}
		});
	}

	public User voidUser(User user, String reason) throws APIException {
		return Context.getUserService().retireUser(user, reason);
	}

	/**
	 * @see org.openmrs.api.UserService#retireUser(org.openmrs.User, java.lang.String)
	 */
	@Override
	public User retireUser(User user, String reason) throws APIException {
		user.setRetired(true);
		user.setRetireReason(reason);
		user.setRetiredBy(Context.getAuthenticatedUser());
		user.setDateRetired(new Date());

		return saveUser(user);
	}

	public User unvoidUser(User user) throws APIException {
		return Context.getUserService().unretireUser(user);
	}

	/**
	 * @see org.openmrs.api.UserService#unretireUser(org.openmrs.User)
	 */
	@Override
	public User unretireUser(User user) throws APIException {
		user.setRetired(false);
		user.setRetireReason(null);
		user.setRetiredBy(null);
		user.setDateRetired(null);

		return saveUser(user);
	}

	/**
	 * @see org.openmrs.api.UserService#getAllUsers()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<User> getAllUsers() throws APIException {
		return dao.getAllUsers();
	}

	/**
	 * @see org.openmrs.api.UserService#getAllPrivileges()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<Privilege> getAllPrivileges() throws APIException {
		return dao.getAllPrivileges();
	}

	/**
	 * @see org.openmrs.api.UserService#getPrivilege(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public Privilege getPrivilege(String p) throws APIException {
		return dao.getPrivilege(p);
	}

	/**
	 * @see org.openmrs.api.UserService#purgePrivilege(org.openmrs.Privilege)
	 */
	@Override
	public void purgePrivilege(Privilege privilege) throws APIException {
		if (OpenmrsUtil.getCorePrivileges().keySet().contains(privilege.getPrivilege())) {
			throw new APIException("Privilege.cannot.delete.core", (Object[]) null);
		}

		dao.deletePrivilege(privilege);
		rolePrivilegeCache.clear();
	}

	/**
	 * @see org.openmrs.api.UserService#savePrivilege(org.openmrs.Privilege)
	 */
	@Override
	public Privilege savePrivilege(Privilege privilege) throws APIException {
		Privilege saved = dao.savePrivilege(privilege);
		rolePrivilegeCache.clear();
		return saved;
	}

	/**
	 * @see org.openmrs.api.UserService#getAllRoles()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<Role> getAllRoles() throws APIException {
		return dao.getAllRoles();
	}

	/**
	 * @see org.openmrs.api.UserService#getRole(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public Role getRole(String r) throws APIException {
		return dao.getRole(r);
	}

	/**
	 * @see org.openmrs.api.UserService#purgeRole(org.openmrs.Role)
	 */
	@Override
	public void purgeRole(Role role) throws APIException {
		if (role == null || role.getRole() == null) {
			return;
		}

		if (OpenmrsUtil.getCoreRoles().keySet().contains(role.getRole())) {
			throw new APIException("Role.cannot.delete.core", (Object[]) null);
		}

		if (role.hasChildRoles()) {
			throw new CannotDeleteRoleWithChildrenException();
		}

		dao.deleteRole(role);
		rolePrivilegeCache.clear();
	}

	/**
	 * @see org.openmrs.api.UserService#saveRole(org.openmrs.Role)
	 */
	@Override
	public Role saveRole(Role role) throws APIException {
		// Validated before the role is changed, so a rejected change is never left on a loaded role.
		// The database may match a name loosely (on MySQL, ignoring accents or trailing spaces), and
		// saving under such a name would overwrite the role stored under the other spelling.
		StoredRole sameName = role.getRole() == null ? null : dao.getStoredRole(role.getRole());
		if (sameName != null && !sameName.getName().equals(role.getRole())) {
			throw new APIException("Role.duplicateName", (Object[]) null);
		}
		RoleAssignments.requireCanChangeSuperuser("Role.superuser.privilegeRequired", Collections.singleton(role.getRole()),
		    dao::getStoredRole);
		Set<String> unflushed = new HashSet<>();
		Set<Role> parents = loadStoredRoles(role.getInheritedRoles(), unflushed);
		if (!unflushed.isEmpty()) {
			// the checks read roles as stored, so a parent saved earlier in this transaction is flushed
			// first, once the role holds nothing but managed instances; the flush is checked by
			// RoleWriteGuardListener, so a rejected change can be left on the role only in this case
			useStoredContents(role, parents);
			Context.flushSession();
		}
		RoleAssignments.requireNoInheritanceCycle(role.getRole(), roleNames(parents), dao::getStoredRole);
		checkPrivileges(role, parents);
		if (unflushed.isEmpty()) {
			useStoredContents(role, parents);
		}

		Role saved = dao.saveRole(role);
		rolePrivilegeCache.clear();
		return saved;
	}

	/**
	 * @see org.openmrs.api.UserService#changePassword(java.lang.String, java.lang.String)
	 */
	@Override
	public void changePassword(String oldPassword, String newPassword) throws APIException {
		User user = Context.getAuthenticatedUser();
		changePassword(user, oldPassword, newPassword);
	}

	/**
	 * @see org.openmrs.api.UserService#changeHashedPassword(User, String, String)
	 */
	@Override
	public void changeHashedPassword(User user, String hashedPassword, String salt) throws APIException {
		requireCanChangeSuperUser(user.getUserId());
		daoChangeHashedPassword(user, hashedPassword, salt);
	}

	/**
	 * @see org.openmrs.api.UserService#changeQuestionAnswer(User, String, String)
	 */
	@Override
	public void changeQuestionAnswer(User u, String question, String answer) throws APIException {
		requireCanChangeSuperUser(u.getUserId());
		dao.changeQuestionAnswer(u, question, answer);
	}

	/**
	 * @see org.openmrs.api.UserService#changeQuestionAnswer(java.lang.String, java.lang.String,
	 *      java.lang.String)
	 */
	@Override
	public void changeQuestionAnswer(String pw, String q, String a) {
		dao.changeQuestionAnswer(pw, q, a);
	}

	/**
	 * @see org.openmrs.api.UserService#isSecretAnswer(org.openmrs.User, java.lang.String)
	 */
	@Override
	// writes the answer count; see the class Javadoc of UserService on isolation for security state
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public boolean isSecretAnswer(User u, String answer) {
		return dao.isSecretAnswer(u, answer);
	}

	/**
	 * @see org.openmrs.api.UserService#getUsersByName(java.lang.String, java.lang.String, boolean)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<User> getUsersByName(String givenName, String familyName, boolean includeVoided) throws APIException {
		return dao.getUsersByName(givenName, familyName, includeVoided);
	}

	/**
	 * @see org.openmrs.api.UserService#getUsersByPerson(org.openmrs.Person, boolean)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<User> getUsersByPerson(Person person, boolean includeRetired) throws APIException {
		return dao.getUsersByPerson(person, includeRetired);
	}

	/**
	 * @see org.openmrs.api.UserService#getUsers(java.lang.String, java.util.List, boolean)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<User> getUsers(String nameSearch, List<Role> roles, boolean includeVoided) throws APIException {
		return Context.getUserService().getUsers(nameSearch, roles, includeVoided, null, null);
	}

	/**
	 * Checks that the authenticated user may hand out the user's roles (see {@link RoleAssignments}).
	 *
	 * @param user user that has privileges
	 */
	private void checkPrivileges(User user) {
		checkPrivileges(roleNames(user.getRoles()));
	}

	/**
	 * Checks that the authenticated user may hand out the named roles (see {@link RoleAssignments}).
	 *
	 * @param roleNames names of roles
	 */
	private void checkPrivileges(Collection<String> roleNames) {
		List<String> requiredPrivs = new ArrayList<>(RoleAssignments.missingPrivileges(roleNames, dao::getStoredRole));
		if (requiredPrivs.size() == 1) {
			throw new APIException("User.you.must.have.privilege", new Object[] { requiredPrivs.get(0) });
		} else if (requiredPrivs.size() > 1) {
			throw new APIException("User.you.must.have.privileges", new Object[] { String.join(", ", requiredPrivs) });
		}
	}

	/**
	 * Returns the managed role stored under each role's name or, for a role saved earlier in this
	 * transaction but not yet flushed, the session's instance of it. A caller-supplied role must never
	 * be checked or persisted in place of the managed one, since its privileges and parents need not
	 * match.
	 *
	 * @param unflushed receives the names of the roles that are not yet flushed
	 * @throws APIException if there is no such role
	 */
	private Set<Role> loadStoredRoles(Collection<Role> roles, Set<String> unflushed) {
		Set<Role> loaded = new HashSet<>();
		for (String name : roleNames(roles)) {
			StoredRole stored = dao.getStoredRole(name);
			Role role = dao.getRole(stored == null ? name : stored.getName());
			if (role == null) {
				throw new APIException("Role.unknown", new Object[] { name });
			}
			if (stored == null) {
				unflushed.add(name);
			}
			loaded.add(role);
		}
		return loaded;
	}

	/**
	 * Puts the managed instance of each of the user's roles in place of the caller's. The checks read
	 * roles as stored, so a role saved earlier in this transaction is then flushed, which runs
	 * {@link org.openmrs.api.db.hibernate.RoleWriteGuardListener}'s checks on the flush. That flush
	 * only happens once the user holds nothing but managed roles, which the guard requires.
	 */
	private void useStoredRoles(User user) {
		Set<String> unflushed = new HashSet<>();
		user.setRoles(replaceContents(user.getRoles(), loadStoredRoles(user.getRoles(), unflushed)));
		if (!unflushed.isEmpty()) {
			Context.flushSession();
		}
	}

	/**
	 * Puts the managed instance of each of the role's privileges and inherited roles in place of the
	 * caller's
	 */
	private void useStoredContents(Role role, Set<Role> parents) {
		if (role.getPrivileges() != null) {
			role.setPrivileges(replaceContents(role.getPrivileges(), loadStoredPrivileges(role.getPrivileges())));
		}
		role.setInheritedRoles(replaceContents(role.getInheritedRoles(), parents));
	}

	/**
	 * Returns the managed privilege stored under each privilege's name, as {@link #loadStoredRoles}
	 * does for roles, since a role may only hold privileges the session manages.
	 *
	 * @throws APIException if there is no such privilege
	 */
	private Set<Privilege> loadStoredPrivileges(Collection<Privilege> privileges) {
		Set<Privilege> loaded = new HashSet<>();
		privileges.stream().filter(Objects::nonNull).map(Privilege::getPrivilege).filter(Objects::nonNull).distinct()
		        .forEach(name -> {
			        Privilege stored = dao.getPrivilege(name);
			        if (stored == null) {
				        throw new APIException("Privilege.unknown", new Object[] { name });
			        }
			        loaded.add(stored);
		        });
		return loaded;
	}

	/**
	 * Makes {@code current} hold exactly {@code stored}. A collection Hibernate tracks is changed in
	 * place, and only if it doesn't already hold the same instances, since replacing or rewriting it
	 * would make Hibernate rewrite its rows. Any other set, which may be immutable, is simply replaced.
	 *
	 * @return {@code current}, or {@code stored} if {@code current} isn't a collection Hibernate tracks
	 */
	private static <T> Set<T> replaceContents(Set<T> current, Set<T> stored) {
		if (!(current instanceof PersistentCollection)) {
			return stored;
		}
		boolean same = current.size() == stored.size()
		        && current.stream().allMatch(r -> stored.stream().anyMatch(s -> s == r));
		if (!same) {
			current.clear();
			current.addAll(stored);
		}
		return current;
	}

	private static Set<String> roleNames(Collection<Role> roles) {
		Set<String> names = new HashSet<>();
		if (roles != null) {
			roles.stream().filter(Objects::nonNull).map(Role::getRole).filter(Objects::nonNull).forEach(names::add);
		}
		return names;
	}

	/**
	 * @see org.openmrs.api.UserService#setUserProperty(User, String, String)
	 */
	@Override
	@CacheEvict(value = "userSearchLocales", allEntries = true)
	public User setUserProperty(User user, String key, String value) {
		if (user != null) {
			requireCanEditProperties(user);
			saveStoredUserProperties(user.getUserId(), properties -> properties.put(key, value));
			user.setUserProperty(key, value);
		}

		return user;
	}

	/**
	 * @see org.openmrs.api.UserService#removeUserProperty(org.openmrs.User, java.lang.String)
	 */
	@Override
	@CacheEvict(value = "userSearchLocales", allEntries = true)
	public User removeUserProperty(User user, String key) {
		if (user != null) {
			requireCanEditProperties(user);
			saveStoredUserProperties(user.getUserId(), properties -> properties.remove(key));
			user.removeUserProperty(key);
		}

		return user;
	}

	private void requireCanEditProperties(User user) {
		if (isAuthenticatedUser(user.getUserId())) {
			return;
		}
		if (!Context.hasPrivilege(PrivilegeConstants.EDIT_USERS)) {
			throw new APIException("you.are.not.authorized.change.properties", new Object[] { user.getUserId() });
		}
		requireCanChangeSuperUser(user.getUserId());
	}

	/**
	 * @return true if the id is the authenticated user's, as loaded rather than as set on the
	 *         authenticated user object
	 */
	private static boolean isAuthenticatedUser(Integer userId) {
		return userId != null && userId.equals(Context.getUserContext().getAuthenticatedUserId());
	}

	/**
	 * Requires {@link PrivilegeConstants#ASSIGN_SYSTEM_DEVELOPER_ROLE}, held through roles, to change
	 * another user who is a superuser as stored. Narrower privileges, like a help desk's, suffice for
	 * other users' passwords, properties or roles.
	 *
	 * @param userId the id of the user being changed
	 * @throws APIException if the user is a superuser and the authenticated user may not change them
	 */
	private void requireCanChangeSuperUser(Integer userId) {
		if (userId == null || isAuthenticatedUser(userId)
		        || RoleAssignments.holds(PrivilegeConstants.ASSIGN_SYSTEM_DEVELOPER_ROLE)) {
			return;
		}
		RoleAssignments.requireCanChangeSuperuser("User.superuser.privilegeRequired", dao.getStoredRoleNames(userId),
		    dao::getStoredRole);
	}

	/**
	 * Applies {@code change} to the properties of the user loaded by id, which Hibernate writes on
	 * flush. Loading by id, rather than using the caller's copy, means nothing else on that copy, such
	 * as roles or the retired flag of a user captured at login, is written back. For the authenticated
	 * user, the change is mirrored onto the session's copy so it sees its own writes.
	 */
	private User saveStoredUserProperties(Integer userId, Consumer<Map<String, String>> change) {
		if (userId == null) {
			throw new APIException("This method can be called only to update existing users");
		}
		User stored = dao.getUser(userId);
		if (stored == null) {
			throw new APIException("no.authenticated.user.found", (Object[]) null);
		}
		change.accept(stored.getUserProperties());

		User authenticated = Context.getAuthenticatedUser();
		if (authenticated != null && authenticated != stored && isAuthenticatedUser(userId)) {
			change.accept(authenticated.getUserProperties());
		}
		return stored;
	}

	/**
	 * Generates system ids based on the following algorithm scheme: user_id-check digit
	 *
	 * @see org.openmrs.api.UserService#generateSystemId()
	 */
	@Override
	@Transactional(readOnly = true)
	public String generateSystemId() {
		// Hardcoding Luhn algorithm since all existing openmrs user ids have
		// had check digits generated this way.
		LuhnIdentifierValidator liv = new LuhnIdentifierValidator();

		String systemId;
		Integer offset = 0;
		do {
			// generate and increment the system id if necessary
			Integer generatedId = dao.generateSystemId() + offset++;

			systemId = generatedId.toString();

			try {
				systemId = liv.getValidIdentifier(systemId);
			} catch (Exception e) {
				log.error("error getting check digit", e);
				return systemId;
			}

			// loop until we find a system id that no one has
		} while (dao.hasDuplicateUsername(null, systemId, null));

		return systemId;
	}

	/**
	 * @see org.openmrs.api.UserService#purgeUser(org.openmrs.User)
	 */
	@Override
	public void purgeUser(User user) throws APIException {
		// by the id the row is deleted under, which the user object's own id need not match
		requireCanChangeSuperUser(dao.getStoredUserId(user));
		dao.deleteUser(user);
	}

	/**
	 * @see org.openmrs.api.UserService#purgeUser(org.openmrs.User, boolean)
	 */
	@Override
	public void purgeUser(User user, boolean cascade) throws APIException {
		if (cascade) {
			throw new APIException("cascade.do.not.think", (Object[]) null);
		}

		requireCanChangeSuperUser(dao.getStoredUserId(user));
		dao.deleteUser(user);
	}

	/**
	 * @return the id of the authenticated user, as loaded
	 * @throws APIException if no stored user is authenticated
	 */
	private static Integer requireAuthenticatedUserId() {
		Integer userId = Context.getAuthenticatedUserId();
		if (userId == null) {
			throw new APIException("no.authenticated.user.found", (Object[]) null);
		}
		return userId;
	}

	/**
	 * Checks that the authenticated user holds every privilege the role grants directly, and may hand
	 * out the roles it inherits from (see {@link RoleAssignments}).
	 *
	 * @param role the role being saved
	 * @param parents the stored roles it is to inherit from
	 */
	private void checkPrivileges(Role role, Set<Role> parents) {
		Set<String> missing = new TreeSet<>(RoleAssignments.missingPrivileges(roleNames(parents), dao::getStoredRole));
		Optional.ofNullable(role.getPrivileges())
		        .ifPresent(p -> missing.addAll(RoleAssignments.notHeld(p.stream().map(Privilege::getPrivilege).toList())));
		if (!missing.isEmpty()) {
			throw new APIException("Role.you.must.have.privileges", new Object[] { String.join(", ", missing) });
		}
	}

	/**
	 * @see org.openmrs.api.UserService#getPrivilegeByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public Privilege getPrivilegeByUuid(String uuid) throws APIException {
		return dao.getPrivilegeByUuid(uuid);
	}

	/**
	 * @see org.openmrs.api.UserService#getRoleByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public Role getRoleByUuid(String uuid) throws APIException {
		return dao.getRoleByUuid(uuid);
	}

	/**
	 * @see org.openmrs.api.UserService#getUserByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserByUuid(String uuid) throws APIException {
		return dao.getUserByUuid(uuid);
	}

	/**
	 * @see UserService#getCountOfUsers(String, List, boolean)
	 */
	@Override
	@Transactional(readOnly = true)
	public Integer getCountOfUsers(String name, List<Role> roles, boolean includeRetired) {
		if (name != null) {
			name = StringUtils.replace(name, ", ", " ");
		}

		// if the authenticated role is in the list of searched roles, then all
		// persons should be searched
		Role authRole = getRole(RoleConstants.AUTHENTICATED);
		if (roles.contains(authRole)) {
			return dao.getCountOfUsers(name, new ArrayList<>(), includeRetired);
		}

		return dao.getCountOfUsers(name, roles, includeRetired);
	}

	/**
	 * @see UserService#getUsers(String, List, boolean, Integer, Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<User> getUsers(String name, List<Role> roles, boolean includeRetired, Integer start, Integer length)
	        throws APIException {
		if (name != null) {
			name = StringUtils.replace(name, ", ", " ");
		}

		if (roles == null) {
			roles = new ArrayList<>();
		}

		// if the authenticated role is in the list of searched roles, then all
		// persons should be searched
		Role authRole = getRole(RoleConstants.AUTHENTICATED);
		if (roles.contains(authRole)) {
			return dao.getUsers(name, new ArrayList<>(), includeRetired, start, length);
		}

		// add the requested roles and all child roles for consideration
		Set<Role> allRoles = new HashSet<>();
		for (Role r : roles) {
			allRoles.add(r);
			allRoles.addAll(r.getAllChildRoles());
		}

		return dao.getUsers(name, new ArrayList<>(allRoles), includeRetired, start, length);
	}

	@Override
	public User saveUserProperty(String key, String value) {
		return saveStoredUserProperties(requireAuthenticatedUserId(), properties -> properties.put(key, value));
	}

	@Override
	public User saveUserProperties(Map<String, String> properties) {
		// copied first, since properties may be the very map being cleared
		Map<String, String> replacement = new HashMap<>(properties);
		return saveStoredUserProperties(requireAuthenticatedUserId(), stored -> {
			stored.clear();
			stored.putAll(replacement);
		});
	}

	/**
	 * @throws org.springframework.security.access.AccessDeniedException if the current user lacks
	 *             permission
	 * @see UserService#changePassword(User, String, String)
	 */
	@Override
	@Logging(ignoredArgumentIndexes = { 1, 2 })
	public void changePassword(User user, String oldPassword, String newPassword) throws APIException {
		if (user.getUserId() == null) {
			throw new APIException("user.must.exist", (Object[]) null);
		}

		if (oldPassword == null) {
			// without the old password only a privilege granted through the caller's roles will do: a
			// proxy is added by code for its own purposes and says nothing about who is calling
			if (!Context.hasPrivilege(PrivilegeConstants.EDIT_USER_PASSWORDS, false)) {
				throw new APIException("null.old.password.privilege.required", (Object[]) null);
			}
			requireCanChangeSuperUser(user.getUserId());
		} else if (!dao.getLoginCredential(user).checkPassword(oldPassword)) {
			throw new APIException("old.password.not.correct", (Object[]) null);

		} else if (oldPassword.equals(newPassword)) {
			throw new APIException("new.password.equal.to.old", (Object[]) null);
		}

		requireAdminPasswordNotLocked(user);

		updatePassword(user, newPassword);
	}

	private static void requireAdminPasswordNotLocked(User user) {
		if (("admin".equals(user.getSystemId()) || "admin".equals(user.getUsername())) && Boolean
		        .parseBoolean(Context.getRuntimeProperties().getProperty(ADMIN_PASSWORD_LOCKED_PROPERTY, "false"))) {
			throw new APIException("admin.password.is.locked");
		}
	}

	@Override
	@Logging(ignoredArgumentIndexes = { 1 })
	public void changePassword(User user, String newPassword) {
		Context.getUserService().changePassword(user, null, newPassword);
	}

	/**
	 * @see UserService#unlockUser(User)
	 */
	@Override
	public void unlockUser(User user) {
		User account = user.getUserId() == null ? null : dao.getUser(user.getUserId());
		if (account != null) {
			checkPrivileges(dao.getStoredRoleNames(account.getUserId()));
			dao.unlockUser(account);
			// not in the DAO's unlockUser, which a successful login also calls
			userSecurityStateDao.delete(account.getUserId(), OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_ATTEMPTS);
			userSecurityStateDao.delete(account.getUserId(),
			    OpenmrsConstants.USER_SECURITY_STATE_SECRET_ANSWER_LOCKOUT_TIMESTAMP);
		}
	}

	/**
	 * @see UserService#isLockedOut(User)
	 */
	@Override
	@Transactional(readOnly = true)
	public boolean isLockedOut(User user) {
		return dao.isLockedOut(user);
	}

	/**
	 * @see org.openmrs.api.UserService#getSecurityState(User, String)
	 */
	@Override
	@Transactional(readOnly = true)
	public String getSecurityState(User user, String property) {
		requireSecurityStateAccess();
		if (user == null || user.getUserId() == null) {
			throw new APIException("error.null", (Object[]) null);
		}
		return userSecurityStateDao.getValue(user.getUserId(), property);
	}

	/**
	 * @see org.openmrs.api.UserService#saveSecurityState(User, String, String)
	 */
	@Override
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public void saveSecurityState(User user, String property, String value) {
		requireSecurityStateAccess();
		UserSecurityState entry = validatedSecurityState(user, property, value);
		userSecurityStateDao.setValue(entry.getUserId(), entry.getProperty(), entry.getValue());
	}

	/**
	 * @see org.openmrs.api.UserService#saveSecurityStateIfValueMatches(User, String, String, String)
	 */
	@Override
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public boolean saveSecurityStateIfValueMatches(User user, String property, String expectedValue, String newValue) {
		requireSecurityStateAccess();
		UserSecurityState entry = validatedSecurityState(user, property, newValue);
		return userSecurityStateDao.compareAndSet(entry.getUserId(), entry.getProperty(), expectedValue, entry.getValue());
	}

	/**
	 * @see org.openmrs.api.UserService#deleteSecurityStateIfValueMatches(User, String, String)
	 */
	@Override
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public boolean deleteSecurityStateIfValueMatches(User user, String property, String expectedValue) {
		requireSecurityStateAccess();
		UserSecurityState entry = validatedSecurityState(user, property, expectedValue);
		return userSecurityStateDao.deleteIfValueMatches(entry.getUserId(), entry.getProperty(), entry.getValue());
	}

	/**
	 * @see org.openmrs.api.UserService#deleteSecurityState(User, String)
	 */
	@Override
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public boolean deleteSecurityState(User user, String property) {
		requireSecurityStateAccess();
		if (user == null || user.getUserId() == null) {
			throw new APIException("error.null", (Object[]) null);
		}
		return userSecurityStateDao.delete(user.getUserId(), property);
	}

	/**
	 * @see org.openmrs.api.UserService#incrementSecurityState(User, String)
	 */
	@Override
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public long incrementSecurityState(User user, String property) {
		requireSecurityStateAccess();
		UserSecurityState entry = validatedSecurityState(user, property, "1");
		return userSecurityStateDao.increment(entry.getUserId(), entry.getProperty());
	}

	private static void requireSecurityStateAccess() {
		if (!Daemon.isDaemonThread() && Context.getUserContext().getProxyPrivileges().stream()
		        .noneMatch(PrivilegeConstants.MANAGE_USER_SECURITY_STATE::equalsIgnoreCase)) {
			throw new AccessDeniedException("Security state may be accessed only from a daemon thread or under the "
			        + PrivilegeConstants.MANAGE_USER_SECURITY_STATE + " proxy privilege");
		}
	}

	private static UserSecurityState validatedSecurityState(User user, String property, String value) {
		UserSecurityState entry = new UserSecurityState();
		entry.setUserId(user == null ? null : user.getUserId());
		entry.setProperty(property);
		entry.setValue(value);
		ValidateUtil.validate(entry);
		return entry;
	}

	@Override
	@Logging(ignoredArgumentIndexes = { 1, 2 })
	@Transactional(noRollbackFor = InvalidSecretAnswerException.class, isolation = Isolation.READ_COMMITTED)
	public void changePasswordUsingSecretAnswer(String secretAnswer, String pw) throws APIException {
		User user = Context.getAuthenticatedUser();

		if (!isSecretAnswer(user, secretAnswer)) {
			throw new InvalidSecretAnswerException("secret.answer.not.correct");
		}

		updatePassword(user, pw);
	}

	/**
	 * @see UserService#changePasswordUsingSecretAnswer(User, String, String)
	 */
	@Override
	// a wrong answer must still be counted towards the limit isSecretAnswer enforces
	@Transactional(noRollbackFor = InvalidSecretAnswerException.class, isolation = Isolation.READ_COMMITTED)
	public void changePasswordUsingSecretAnswer(User user, String secretAnswer, String newPassword) throws APIException {
		// the caller is anonymous, so only the id of the given object is trusted
		User stored = user == null || user.getUserId() == null ? null : dao.getUser(user.getUserId());
		if (stored == null || !isSecretAnswer(stored, secretAnswer)) {
			throw new InvalidSecretAnswerException("secret.answer.not.correct");
		}

		requireAdminPasswordNotLocked(stored);
		updatePassword(stored, newPassword);
	}

	private void updatePassword(User user, String newPassword) {
		OpenmrsUtil.validatePassword(user.getUsername(), newPassword, user.getSystemId());
		daoChangePassword(user, newPassword);
	}

	@Override
	public String getSecretQuestion(User user) throws APIException {
		if (user.getUserId() != null) {
			LoginCredential loginCredential = dao.getLoginCredential(user);
			return loginCredential.getSecretQuestion();
		} else {
			return null;
		}
	}

	/**
	 * @see org.openmrs.api.UserService#getUserByUsernameOrEmail(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserByUsernameOrEmail(String usernameOrEmail) {
		if (StringUtils.isNotBlank(usernameOrEmail)) {
			User user = dao.getUserByEmail(usernameOrEmail);
			if (user == null) {
				return getUserByUsername(usernameOrEmail);
			}
			return user;
		}
		throw new APIException("error.usernameOrEmail.notNullOrBlank", (Object[]) null);
	}

	/**
	 * @see org.openmrs.api.UserService#getUserByActivationKey(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public User getUserByActivationKey(String activationKey) {
		LoginCredential loginCred = dao.getLoginCredentialByActivationKey(activationKey);
		if (loginCred != null) {
			String[] credTokens = loginCred.getActivationKey().split(":");
			if (System.currentTimeMillis() <= Long.parseLong(credTokens[1])) {
				return getUser(loginCred.getUserId());
			}
		}
		return null;
	}

	/**
	 * @throws APIException
	 * @throws MessageException
	 * @see org.openmrs.api.UserService#setUserActivationKey(org.openmrs.User)
	 */
	@Override
	public User setUserActivationKey(User user) throws MessageException {
		// an anonymous caller is the forgot-password flow, which sends the link to the user themselves
		if (Context.isAuthenticated()) {
			requireCanChangeSuperUser(user.getUserId());
		}
		String token = RandomStringUtils.secureStrong().nextAlphanumeric(20);
		long time = System.currentTimeMillis() + getValidTime();
		String hashedKey = Security.encodeString(token);
		String activationKey = hashedKey + ":" + time;
		LoginCredential credentials = dao.getLoginCredential(user);
		credentials.setActivationKey(activationKey);
		dao.setUserActivationKey(credentials);

		MessageSourceService messages = Context.getMessageSourceService();
		AdministrationService adminService = Context.getAdministrationService();
		Locale locale = getDefaultLocaleForUser(user);

		//		Delete this method call when removing {@link OpenmrsConstants#GP_HOST_URL}
		copyHostURLGlobalPropertyToPasswordResetGlobalProperty(adminService);

		String link = adminService.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_RESET_URL).replace("{activationKey}",
		    token);

		Properties mailProperties = Context.getMailProperties();

		String sender = mailProperties.getProperty("mail.from");

		String subject = messages.getMessage("mail.passwordreset.subject", null, locale);

		String body = messages.getMessage("mail.passwordreset.content", null, locale).replace("{name}", user.getUsername())
		        .replace("{time}", String.valueOf(getValidTime() / 60000)).replace("{link}", "");

		String msg;
		if (mailProperties.getProperty("mail.default_content_type", "text/plain").startsWith("text/html")) {
			String escapedLink = link.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"",
			    "&quot;");
			msg = body + "<br/><br/><a href=\"" + escapedLink + "\">" + escapedLink + "</a>";
		} else {
			msg = body + "\n\n" + link + "\n";
		}

		Context.getMessageService().sendMessage(user.getEmail(), sender, subject, msg);

		return user;
	}

	/**
	 * Delete this method when deleting {@link OpenmrsConstants#GP_HOST_URL}
	 */
	private void copyHostURLGlobalPropertyToPasswordResetGlobalProperty(AdministrationService adminService) {
		String hostURLGP = adminService.getGlobalProperty(OpenmrsConstants.GP_HOST_URL);
		String passwordResetGP = adminService.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_RESET_URL);
		if (StringUtils.isNotBlank(hostURLGP) && StringUtils.isBlank(passwordResetGP)) {
			adminService.setGlobalProperty(OpenmrsConstants.GP_PASSWORD_RESET_URL, hostURLGP);
		}
	}

	/**
	 * @see UserService#getDefaultLocaleForUser(User)
	 */
	@Override
	public Locale getDefaultLocaleForUser(User user) {
		Locale locale = null;
		if (user != null) {
			try {
				String preferredLocale = user.getUserProperty(OpenmrsConstants.USER_PROPERTY_DEFAULT_LOCALE);
				if (StringUtils.isNotBlank(preferredLocale)) {
					locale = LocaleUtility.fromSpecification(preferredLocale);
				}
			} catch (Exception e) {
				log.warn("Unable to parse user locale into a Locale", e);
			}
		}
		if (locale == null) {
			locale = Context.getLocale();
		}
		return locale;
	}

	/**
	 * @see org.openmrs.api.UserService#changePasswordUsingActivationKey(String, String);
	 */
	@Override
	public void changePasswordUsingActivationKey(String activationKey, String newPassword) {
		User user = getUserByActivationKey(activationKey);
		if (user == null) {
			throw new InvalidActivationKeyException("activation.key.not.correct");
		}

		LoginCredential credentials = dao.getLoginCredentialForUpdate(user);
		String storedKey = credentials.getActivationKey();
		if (storedKey == null || !storedKey.startsWith(Security.encodeString(activationKey) + ":")) {
			throw new InvalidActivationKeyException("activation.key.not.correct");
		}

		updatePassword(user, newPassword);
	}

	/**
	 * @see org.openmrs.api.UserService#getLastLoginTime(User)
	 */
	public String getLastLoginTime(User user) {
		return dao.getLastLoginTime(user);
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T getRefByUuid(Class<T> type, String uuid) {
		if (Role.class.equals(type)) {
			return (T) getRoleByUuid(uuid);
		}
		if (Privilege.class.equals(type)) {
			return (T) getPrivilegeByUuid(uuid);
		}
		if (User.class.equals(type)) {
			return (T) getUserByUuid(uuid);
		}
		throw new APIException("Unsupported type for getRefByUuid: " + type != null ? type.getName() : "null");
	}

	@Override
	public List<Class<?>> getRefTypes() {
		return Arrays.asList(Role.class, Privilege.class, User.class);
	}

}
