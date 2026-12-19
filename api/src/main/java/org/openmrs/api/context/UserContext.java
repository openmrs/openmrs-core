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

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.Location;
import org.openmrs.PrivilegeListener;
import org.openmrs.Role;
import org.openmrs.User;
import org.openmrs.UserSessionListener;
import org.openmrs.UserSessionListener.Event;
import org.openmrs.UserSessionListener.Status;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.LocationService;
import org.openmrs.api.cache.RegisteredComponentsCache;
import org.openmrs.api.cache.RolePrivilegeCache;
import org.openmrs.api.cache.RolePrivileges;
import org.openmrs.security.AuthenticatedResultToken;
import org.openmrs.security.CredentialsAuthenticationToken;
import org.openmrs.util.LocaleUtility;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.openmrs.util.RoleConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

/**
 * Represents an OpenMRS <code>User Context</code> which stores the current user information. Only
 * one <code>User</code> may be authenticated within a UserContext at any given time. The
 * UserContext should not be accessed directly, but rather used through the <code>Context</code>.
 * This class should be kept light-weight. There is one instance of this class per user that is
 * logged into the system.
 *
 * @see org.openmrs.api.context.Context
 */
public class UserContext implements Serializable {

	private static final long serialVersionUID = -806631231941890648L;

	/**
	 * Logger - shared by entire class
	 */
	private static final Logger log = LoggerFactory.getLogger(UserContext.class);

	/**
	 * Guards the one-time warning emitted when the role privilege cache component cannot be obtained
	 * outside of a context refresh. Static so the warning is emitted once across all user contexts
	 * rather than once per session.
	 */
	private static final AtomicBoolean rolePrivilegeCacheUnavailableWarned = new AtomicBoolean(false);

	private static final RegisteredComponentsCache<PrivilegeListener> privilegeListeners = new RegisteredComponentsCache<>(
	        PrivilegeListener.class);

	private static final RegisteredComponentsCache<UserSessionListener> userSessionListeners = new RegisteredComponentsCache<>(
	        UserSessionListener.class);

	/**
	 * The authenticated user, with the id and roles read from the database when they were loaded.
	 * Privilege checks, role checks and refreshes use these recorded values, never the user object,
	 * which any caller can change in memory. Replaced as a whole, so a check never mixes one user's id
	 * with another's roles. Null in a session serialized before this field existed, which is treated as
	 * logged out.
	 */
	private volatile Principal principal = Principal.NONE;

	/**
	 * Proxy privileges, held per thread: a context is shared by every concurrent request of an HTTP
	 * session, and a proxy must only grant to the code that added it. Each thread's list is touched by
	 * that thread alone, so it needs no synchronization. Not serialized, since proxies only live for
	 * the duration of a try/finally on a running thread.
	 */
	private transient ThreadLocal<List<String>> proxies = new ThreadLocal<>();

	/**
	 * User's locale
	 */
	private Locale locale = null;

	/**
	 * Cached Role given to all authenticated users
	 */
	private Role authenticatedRole = null;

	/**
	 * Cache Role given to all users
	 */
	private Role anonymousRole = null;

	/**
	 * User's defined location
	 */
	private Integer locationId;

	/**
	 * The authentication scheme for this user
	 */
	private final AuthenticationScheme authenticationScheme;

	/**
	 * Creates a user context based on the provided auth. scheme.
	 *
	 * @param authenticationScheme The auth. scheme that applies for this user context.
	 * @since 2.3.0
	 */
	public UserContext(AuthenticationScheme authenticationScheme) {
		this.authenticationScheme = authenticationScheme;
	}

	private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
		in.defaultReadObject();
		proxies = new ThreadLocal<>();
	}

	/**
	 * Captures this context as a marshallable {@link SessionPrincipal} (user uuid, locale, location)
	 * for storage in a possibly replicated HTTP session. Proxy privileges are excluded.
	 *
	 * @return a serializable snapshot of this context
	 * @since 3.0.0
	 */
	public SessionPrincipal toSessionPrincipal() {
		return new SessionPrincipal(getAuthenticatedUser(), locale, locationId);
	}

	/**
	 * Rebuilds a {@link UserContext} from a {@link #toSessionPrincipal()} snapshot. The user is
	 * re-fetched by uuid via {@link org.openmrs.api.db.ContextDAO} (bypassing authorization, as login
	 * does), so no privilege is needed to re-establish an authenticated session. A missing or retired
	 * user yields an anonymous context, so a revoked account cannot keep acting from a valid session.
	 * <p>
	 * A transient failure to re-fetch the user (for example the database is briefly unavailable) is
	 * propagated rather than degrading to anonymous: the caller must not mistake it for a logged-out
	 * session and invalidate the replicated session, which would log the user out.
	 *
	 * @param authenticationScheme the scheme to inject; never serialized into the session
	 * @param principal the snapshot to rebuild from; {@code null} yields an anonymous context
	 * @return a rebuilt, thread-ready user context
	 * @since 3.0.0
	 */
	public static UserContext fromSessionPrincipal(AuthenticationScheme authenticationScheme, SessionPrincipal principal) {
		UserContext userContext = new UserContext(authenticationScheme);
		if (principal == null) {
			return userContext;
		}
		if (principal.getUserUuid() != null) {
			User user = Context.getContextDAO().getUserByUuid(principal.getUserUuid());
			if (user != null && !user.getRetired()) {
				userContext.setUser(hydrate(user));
			} else {
				log.debug("Session principal referenced a missing or retired user {}; leaving context anonymous",
				    principal.getUserUuid());
			}
		}
		userContext.locale = principal.getLocale();
		userContext.locationId = principal.getLocationId();
		return userContext;
	}

	/**
	 * Authenticate user with the provided credentials.
	 * <p>
	 * As of 3.0.0, this delegates to Spring Security's
	 * {@link org.springframework.security.authentication.AuthenticationManager}, which in turn invokes
	 * whichever {@link AuthenticationScheme} is configured (the authentication scheme must be Spring
	 * wired, see {@link Context#getAuthenticationScheme()}) - Spring Security is the real entry point
	 * for authentication; this method's observable behavior (event notifications, thrown exception
	 * type, location/locale side effects) is unchanged.
	 *
	 * @param credentials The credentials to use to authenticate
	 * @return The authenticated client information
	 * @throws ContextAuthenticationException if authentication fails
	 * @since 2.3.0
	 */
	public Authenticated authenticate(Credentials credentials) throws ContextAuthenticationException {

		log.debug("Authenticating client '{}' with scheme '{}'", credentials.getClientName(),
		    credentials.getAuthenticationScheme());

		Authenticated authenticated = null;
		try {
			authenticated = performAuthenticate(credentials);
			setUser(authenticated.getUser());
			notifyUserSessionListener(getAuthenticatedUser(), Event.LOGIN, Status.SUCCESS);
		} catch (ContextAuthenticationException e) {
			User loggingInUser = new User();
			loggingInUser.setUsername(credentials.getClientName());
			notifyUserSessionListener(loggingInUser, Event.LOGIN, Status.FAIL);
			throw e;
		}

		setUserLocation(true);
		setUserLocale(true);

		log.debug("Authenticated as: {}", getAuthenticatedUser());

		return authenticated;
	}

	/**
	 * Routes authentication through the Spring Security {@link AuthenticationManager}, falling back to
	 * invoking the configured {@link AuthenticationScheme} directly if no {@code AuthenticationManager}
	 * bean is available yet (for example a very early bootstrap phase, or a {@link UserContext}
	 * constructed directly outside of a running Spring context, as some tests do) - preserving
	 * pre-3.0.0 behavior in that fallback case.
	 * <p>
	 * Either way this context's own {@link AuthenticationScheme} answers, carried on the
	 * {@link CredentialsAuthenticationToken} rather than resolved globally by the provider.
	 *
	 * @param credentials The credentials to use to authenticate
	 * @return The authenticated client information
	 * @throws ContextAuthenticationException if authentication fails
	 */
	private Authenticated performAuthenticate(Credentials credentials) throws ContextAuthenticationException {
		AuthenticationManager authenticationManager = resolveAuthenticationManager();
		if (authenticationManager == null) {
			return authenticationScheme.authenticate(credentials);
		}

		try {
			Authentication result = authenticationManager
			        .authenticate(new CredentialsAuthenticationToken(credentials, authenticationScheme));
			if (result instanceof AuthenticatedResultToken authenticatedResult) {
				return authenticatedResult.getAuthenticatedResult();
			}

			// a module can replace the authenticationManager bean or order a provider ahead of ours, so
			// fail closed with the documented exception rather than a ClassCastException
			throw new ContextAuthenticationException("The authenticationManager bean did not answer with an "
			        + AuthenticatedResultToken.class.getSimpleName() + ", so no OpenMRS authentication was performed");
		} catch (AuthenticationException e) {
			Throwable cause = e.getCause();
			if (cause instanceof ContextAuthenticationException contextAuthenticationException) {
				throw contextAuthenticationException;
			}
			throw new ContextAuthenticationException(e.getMessage(), e);
		}
	}

	private AuthenticationManager resolveAuthenticationManager() {
		try {
			return Context.getRegisteredComponent("authenticationManager", AuthenticationManager.class);
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * Refresh the authenticated user object in this UserContext. This should be used when updating
	 * information in the database about the current user and it needs to be reflecting in the (cached)
	 * {@link #getAuthenticatedUser()} User object.
	 *
	 * @since 1.5
	 */
	public void refreshAuthenticatedUser() {
		log.debug("Refreshing authenticated user");

		if (isAuthenticated()) {
			// by the id recorded when the user was loaded, never the user object's, which any caller can
			// change in memory; read through ContextDAO rather than UserService: the user may lack Get Users
			Integer userId = getPrincipal().userId;
			User user = userId == null ? null : hydrate(Context.getContextDAO().getUserById(userId));
			principal = Principal.of(user, userId);
			//update the stored location in the user's session
			setUserLocation(false);
			setUserLocale(false);
		}
	}

	/**
	 * Makes the given user the authenticated one, or logs out if null. Package-private for tests; see
	 * {@link Principal#of(User)} for how the user's roles are recorded.
	 */
	void setUser(User newUser) {
		principal = Principal.of(newUser);
	}

	private Principal getPrincipal() {
		Principal current = principal;
		return current == null ? Principal.NONE : current;
	}

	/**
	 * Initializes the user's lazy state, since the user is kept beyond the Hibernate session it was
	 * loaded in.
	 */
	private static User hydrate(User user) {
		if (user != null) {
			user.getAllRoles().size();
			user.getUserProperties().size();
			user.getPrivileges().size();
		}
		return user;
	}

	/**
	 * Change current authentication to become another user. (You can only do this if you're already
	 * authenticated as a superuser.)
	 *
	 * @param systemId
	 * @return The new user that this context has been set to. (null means no change was made)
	 * @throws ContextAuthenticationException
	 */
	public User becomeUser(String systemId) throws ContextAuthenticationException {
		if (!Daemon.isDaemonThread() && !hasRole(RoleConstants.SUPERUSER)) {
			throw new APIAuthenticationException("You must be a superuser to assume another user's identity");
		}

		log.debug("Turning the authenticated user into user with systemId: {}", systemId);

		User userToBecome = Context.getUserService().getUserByUsername(systemId);

		if (userToBecome == null) {
			throw new ContextAuthenticationException("User not found with systemId: " + systemId);
		}

		// hydrate the user object
		if (userToBecome.getAllRoles() != null) {
			userToBecome.getAllRoles().size();
		}

		if (userToBecome.getUserProperties() != null) {
			userToBecome.getUserProperties().size();
		}

		if (userToBecome.getPrivileges() != null) {
			userToBecome.getPrivileges().size();
		}

		setUser(userToBecome);

		//update the user's location and locale
		setUserLocation(false);
		setUserLocale(false);

		log.debug("Becoming user: {}", userToBecome);

		return userToBecome;
	}

	/**
	 * @return "active" user who has been authenticated, otherwise <code>null</code>
	 */
	public User getAuthenticatedUser() {
		return getPrincipal().user;
	}

	/**
	 * @return the id the authenticated user had when they were loaded, which, unlike the id on
	 *         {@link #getAuthenticatedUser()}, can't be changed in memory; the daemon user's id on a
	 *         daemon thread; or null if no stored user is authenticated
	 * @since 2.8.11
	 */
	public Integer getAuthenticatedUserId() {
		if (Daemon.isDaemonThread()) {
			User daemonUser = Daemon.getDaemonThreadUser();
			return daemonUser == null ? null : daemonUser.getUserId();
		}

		return getPrincipal().userId;
	}

	/**
	 * @return true if user has been authenticated in this UserContext
	 */
	public boolean isAuthenticated() {
		return getAuthenticatedUser() != null;
	}

	/**
	 * logs out the "active" (authenticated) user within this UserContext
	 *
	 * @see #authenticate
	 */
	public void logout() {
		log.debug("setting user to null on logout");
		notifyUserSessionListener(getAuthenticatedUser(), Event.LOGOUT, Status.SUCCESS);
		setUser(null);
		locationId = null;
		locale = null;
		proxies.remove();
	}

	/**
	 * Gives the given privilege to all calls to hasPrivilege made on the calling thread, until it is
	 * removed. Other threads using this context, such as concurrent requests of the same HTTP session,
	 * do not see it. This method was visualized as being used as follows (try/finally is important):
	 * <pre>
	 * try {
	 *   Context.addProxyPrivilege(&quot;AAA&quot;);
	 *   Context.get*Service().methodRequiringAAAPrivilege();
	 * }
	 * finally {
	 *   Context.removeProxyPrivilege(&quot;AAA&quot;);
	 * }
	 * </pre>
	 *
	 * @param privilege to give to users
	 */
	public void addProxyPrivilege(String privilege) {
		if (privilege == null) {
			throw new IllegalArgumentException("UserContext.addProxyPrivilege does not accept null privileges");
		}

		log.debug("Adding proxy privilege: {}", privilege);
		List<String> current = proxies.get();
		if (current == null) {
			current = new ArrayList<>();
			proxies.set(current);
		}
		current.add(privilege);
	}

	/**
	 * Will remove one instance of privilege from the privileges that are currently proxied. The name is
	 * matched case-insensitively, like every other privilege check, but only the first match is
	 * removed: a nested read can legitimately stack the same privilege on top of the one its caller
	 * added, so one remove must undo exactly one add.
	 *
	 * @param privilege Privilege to remove in string form
	 */
	public void removeProxyPrivilege(String privilege) {
		if (privilege == null) {
			return;
		}

		log.debug("Removing privilege: {}", privilege);
		List<String> current = proxies.get();
		if (current == null) {
			return;
		}
		for (Iterator<String> i = current.iterator(); i.hasNext();) {
			if (i.next().equalsIgnoreCase(privilege)) {
				i.remove();
				break;
			}
		}
		// pooled threads must not keep an entry once their last proxy is gone
		if (current.isEmpty()) {
			proxies.remove();
		}
	}

	/**
	 * Adds one or more privileges to the list of privileges that that {@link #hasPrivilege(String)}
	 * will regard as available regardless of whether the user would otherwise have the privilege. Like
	 * {@link #addProxyPrivilege(String)}, they apply only on the calling thread.
	 * <p/>
	 * This is useful for situations where a system process may need access to some piece of data that
	 * the user would not otherwise have access to, like a GlobalProperty. <strong>This facility should
	 * not be used to return data to the user that they otherwise would be unable to see.</strong>
	 * <p/>
	 * The expected usage is:
	 * <p/>
	 * <pre>{@code
	 * try {
	 *   Context.addProxyPrivilege(&quot;AAA&quot;);
	 *   Context.get*Service().methodRequiringAAAPrivilege();
	 * }
	 * finally {
	 *   Context.removeProxyPrivilege(&quot;AAA&quot;);
	 * }}
	 * </pre>
	 * <p/>
	 *
	 * @param privileges privileges to add in string form
	 * @see #hasPrivilege(String)
	 * @see #removeProxyPrivilege(String...)
	 */
	public void addProxyPrivilege(String... privileges) {
		if (privileges == null || Arrays.stream(privileges).anyMatch(Objects::isNull)) {
			throw new IllegalArgumentException("UserContext.addProxyPrivilege does not accept null privileges");
		}

		for (String privilege : privileges) {
			addProxyPrivilege(privilege);
		}
	}

	/**
	 * Removes one or more privileges to the list of privileges that that {@link #hasPrivilege(String)}
	 * will regard as available regardless of whether the user would otherwise have the privilege.
	 * <p/>
	 * This is the compliment for {@link #addProxyPrivilege(String...)} to clean-up the context.
	 * <p/>
	 *
	 * @param privileges privileges to remove in string form
	 * @see #hasPrivilege(String)
	 * @see #addProxyPrivilege(String...)
	 */
	public void removeProxyPrivilege(String... privileges) {
		if (privileges == null || Arrays.stream(privileges).allMatch(Objects::isNull)) {
			return;
		}

		for (String privilege : privileges) {
			if (privilege != null) {
				removeProxyPrivilege(privilege);
			}
		}
	}

	/**
	 * @return true if the calling thread has any proxy privileges on this context
	 * @since 2.9.0
	 */
	public boolean hasProxyPrivileges() {
		List<String> current = proxies.get();
		return current != null && !current.isEmpty();
	}

	/**
	 * @return a copy of the privilege names the calling thread has added via
	 *         {@link #addProxyPrivilege(String...)} on this context
	 * @since 3.0.0
	 */
	public List<String> getProxyPrivileges() {
		List<String> current = proxies.get();
		return current == null ? new ArrayList<>() : new ArrayList<>(current);
	}

	/**
	 * @param locale new locale for this context
	 */
	public void setLocale(Locale locale) {
		this.locale = locale;
	}

	/**
	 * @return current locale for this context
	 */
	public Locale getLocale() {
		if (locale == null) {
			// don't cache default locale - allows recognition of changed default at login page
			return LocaleUtility.getDefaultLocale();
		}

		return locale;
	}

	/**
	 * Gets all the roles for the (un)authenticated user. Anonymous and Authenticated roles are appended
	 * if necessary
	 *
	 * @return all expanded roles for a user
	 * @throws Exception
	 */
	public Set<Role> getAllRoles() throws Exception {
		return getAllRoles(getAuthenticatedUser());
	}

	/**
	 * Gets all the roles for a user. Anonymous and Authenticated roles are appended if necessary
	 * <p>
	 * <strong>Should</strong> not fail with null user<br/>
	 * <strong>Should</strong> add anonymous role to all users<br/>
	 * <strong>Should</strong> add authenticated role to all authenticated users<br/>
	 * <strong>Should</strong> return same roles as user getAllRoles method
	 *
	 * @param user
	 * @return all expanded roles for a user
	 */
	public Set<Role> getAllRoles(User user) throws Exception {
		Set<Role> roles = new HashSet<>();

		// add the Anonymous Role
		roles.add(getAnonymousRole());

		// add the Authenticated role
		if (getAuthenticatedUser() != null && getAuthenticatedUser().equals(user)) {
			roles.addAll(user.getAllRoles());
			roles.add(getAuthenticatedRole());
		}

		return roles;
	}

	/**
	 * Unlike {@link #getAllRoles()}, which reads the authenticated user's roles in memory, this gives
	 * the roles privilege checks use.
	 *
	 * @return the names of the roles the authenticated user held when loaded, plus
	 *         {@link RoleConstants#AUTHENTICATED} if a user is authenticated, and
	 *         {@link RoleConstants#ANONYMOUS}; not including the roles those inherit
	 * @since 2.8.11
	 */
	public Set<String> getAssignedRoleNames() {
		Set<String> names = new HashSet<>();
		Principal current = getPrincipal();
		if (current.isAuthenticated()) {
			names.addAll(current.roleNames);
			names.add(RoleConstants.AUTHENTICATED);
		}
		names.add(RoleConstants.ANONYMOUS);
		return names;
	}

	/**
	 * Tests whether the authenticated user holds a role, directly or by inheritance, as stored when
	 * they were loaded. Like {@link User#hasRole(String)}, a superuser holds every role, and names are
	 * compared case-insensitively.
	 *
	 * @param role the name of the role
	 * @return true if the authenticated user holds the role
	 * @since 2.8.11
	 */
	public boolean hasRole(String role) {
		Principal current = getPrincipal();
		if (!current.isAuthenticated()) {
			return false;
		}
		RolePrivilegeCache cache = getRolePrivilegeCache();
		for (String roleName : current.roleNames) {
			if (roleName.equalsIgnoreCase(role)) {
				return true;
			}
		}
		for (String roleName : current.roleNames) {
			RolePrivileges rolePrivileges = resolveRole(cache, roleName);
			if (rolePrivileges.grantsSuperuser() || rolePrivileges.includesRole(role)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Tests whether the currently authenticated user has a particular privilege
	 * <p>
	 * <strong>Should</strong> authorize if authenticated user has specified privilege<br/>
	 * <strong>Should</strong> authorize if authenticated role has specified privilege<br/>
	 * <strong>Should</strong> authorize if proxied user has specified privilege<br/>
	 * <strong>Should</strong> authorize if anonymous user has specified privilege<br/>
	 * <strong>Should</strong> not authorize if authenticated user does not have specified
	 * privilege<br/>
	 * <strong>Should</strong> not authorize if authenticated role does not have specified
	 * privilege<br/>
	 * <strong>Should</strong> not authorize if proxied user does not have specified privilege<br/>
	 * <strong>Should</strong> not authorize if anonymous user does not have specified privilege
	 *
	 * @param privilege The privilege to check if it's available
	 * @return true if authenticated user has given privilege
	 */
	public boolean hasPrivilege(String privilege) {
		return hasPrivilege(privilege, true);
	}

	/**
	 * Tests whether the current user has a particular privilege, optionally excluding proxy privileges.
	 * <p>
	 * Passing <code>false</code> resolves the privilege only from the user's roles (and the anonymous
	 * and authenticated roles), ignoring any {@link #addProxyPrivilege(String...) proxy privileges}.
	 * This is intended for per-resource access checks that must reflect the user's actual granted roles
	 * and must not be satisfied by a proxy privilege added merely to invoke the surrounding service
	 * method. Role privileges are still resolved authoritatively (from the role privilege cache),
	 * unlike {@link User#hasPrivilege(String)} which reads a potentially stale in-memory role graph.
	 *
	 * @param privilege The privilege to check if it's available
	 * @param includeProxyPrivileges whether proxy privileges may satisfy the check
	 * @return true if the current user has the given privilege
	 * @since 3.0.0, 2.9.0, 2.8.9
	 */
	public boolean hasPrivilege(String privilege, boolean includeProxyPrivileges) {
		List<String> current = includeProxyPrivileges ? proxies.get() : null;
		if (current != null) {
			log.debug("Checking '{}' against proxies: {}", privilege, current);
			for (String s : current) {
				if (s.equalsIgnoreCase(privilege)) {
					notifyPrivilegeListeners(getAuthenticatedUser(), privilege, true);
					return true;
				}
			}
		}

		boolean hasPrivilege = resolvePrivilege(privilege);
		notifyPrivilegeListeners(getAuthenticatedUser(), privilege, hasPrivilege);
		return hasPrivilege;
	}

	/**
	 * Resolves whether the current user (authenticated or anonymous) holds the given privilege by
	 * consulting the per-role privilege cache instead of recursively re-expanding the role graph on
	 * every call. Proxy privileges are handled separately by {@link #hasPrivilege(String)}.
	 *
	 * @param privilege the privilege to check
	 * @return true if the privilege is granted
	 */
	private boolean resolvePrivilege(String privilege) {
		RolePrivilegeCache cache = getRolePrivilegeCache();

		// if a user has logged in, check their privileges
		Principal current = getPrincipal();
		if (current.isAuthenticated()) {
			// All authenticated users have the "" (empty) privilege, matching User.hasPrivilege.
			if (StringUtils.isEmpty(privilege)) {
				return true;
			}

			for (String roleName : current.roleNames) {
				if (roleGrants(cache, roleName, privilege)) {
					return true;
				}
			}

			// by name, never the cached Role instance, which getAllRoles hands to callers
			if (roleGrants(cache, RoleConstants.AUTHENTICATED, privilege)) {
				return true;
			}
		}

		return roleGrants(cache, RoleConstants.ANONYMOUS, privilege);
	}

	/**
	 * Tests whether a single role (and its inherited closure) grants the given privilege.
	 *
	 * @param cache the role privilege cache, or <code>null</code> if unavailable
	 * @param roleName the name of the directly assigned role to test
	 * @param privilege the privilege to check
	 * @return true if the role grants superuser status or contains the privilege
	 */
	private boolean roleGrants(RolePrivilegeCache cache, String roleName, String privilege) {
		RolePrivileges rolePrivileges = resolveRole(cache, roleName);
		return rolePrivileges.grantsSuperuser() || rolePrivileges.containsPrivilege(privilege);
	}

	/**
	 * Resolves a role as stored, through the cache when it is available. Without it, as while the
	 * application context refreshes, the role is read from the database on every call, and grants
	 * nothing if that read fails.
	 *
	 * @param cache the role privilege cache, or <code>null</code> if unavailable
	 * @param roleName the name of the role
	 * @return the role's flattened privileges
	 */
	private static RolePrivileges resolveRole(RolePrivilegeCache cache, String roleName) {
		if (cache != null) {
			return cache.getRolePrivileges(roleName);
		}
		try {
			return RolePrivilegeCache.resolve(roleName, Context.getContextDAO()::getStoredRole);
		} catch (RuntimeException e) {
			log.error("Could not read role {} without the role privilege cache; it grants nothing", roleName, e);
			return new RolePrivileges(Collections.emptySet(), false);
		}
	}

	/**
	 * Looks up the {@link RolePrivilegeCache} component, or returns <code>null</code> so callers fall
	 * back to direct computation. Absence during a context refresh is expected (logged at debug);
	 * absence otherwise is a misconfiguration that silently drops every check to the uncached path, so
	 * it is warned once.
	 *
	 * @return the cache component, or <code>null</code> if unavailable
	 */
	private RolePrivilegeCache getRolePrivilegeCache() {
		try {
			return Context.getRegisteredComponent("rolePrivilegeCache", RolePrivilegeCache.class);
		} catch (Exception e) {
			if (Context.isRefreshingContext()) {
				log.debug("Role privilege cache is unavailable while the context is refreshing; "
				        + "computing role privileges directly",
				    e);
			} else if (rolePrivilegeCacheUnavailableWarned.compareAndSet(false, true)) {
				log.warn("Could not obtain the rolePrivilegeCache component; privilege checks will recompute role "
				        + "privileges on every call until this is resolved",
				    e);
			}
			return null;
		}
	}

	/**
	 * Convenience method to get the Role in the system designed to be given to all users
	 * <p>
	 * <strong>Should</strong> fail if database doesn't contain anonymous role
	 *
	 * @return Role
	 */
	private Role getAnonymousRole() {
		if (anonymousRole != null) {
			return anonymousRole;
		}

		anonymousRole = readImplicitRole(RoleConstants.ANONYMOUS);
		if (anonymousRole == null) {
			throw new RuntimeException(
			        "Database out of sync with code: " + RoleConstants.ANONYMOUS + " role does not exist");
		}

		return anonymousRole;
	}

	/**
	 * Convenience method to get the Role in the system designed to be given to all users that have
	 * authenticated in some manner
	 * <p>
	 * <strong>Should</strong> fail if database doesn't contain authenticated role
	 *
	 * @return Role
	 */
	private Role getAuthenticatedRole() {
		if (authenticatedRole != null) {
			return authenticatedRole;
		}

		authenticatedRole = readImplicitRole(RoleConstants.AUTHENTICATED);
		if (authenticatedRole == null) {
			throw new RuntimeException(
			        "Database out of sync with code: " + RoleConstants.AUTHENTICATED + " role does not exist");
		}

		return authenticatedRole;
	}

	/**
	 * Holds the proxy privilege around the read because {@code getRole} is itself privilege-checked;
	 * without it, resolving any privilege recurses.
	 */
	private Role readImplicitRole(String roleName) {
		Context.addProxyPrivilege(PrivilegeConstants.GET_ROLES);
		try {
			return Context.getUserService().getRole(roleName);
		} finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_ROLES);
		}
	}

	/**
	 * @return locationId for this user context if any is set
	 * @since 1.10
	 */
	public Integer getLocationId() {
		return locationId;
	}

	/**
	 * @param locationId locationId to set
	 * @since 1.10
	 */
	public void setLocationId(Integer locationId) {
		this.locationId = locationId;
	}

	/**
	 * @return current location for this user context if any is set
	 * @since 1.9
	 */
	public Location getLocation() {
		if (locationId == null) {
			return null;
		}
		return Context.getLocationService().getLocation(locationId);
	}

	/**
	 * @param location the location to set to
	 * @since 1.9
	 */
	public void setLocation(Location location) {
		if (location != null) {
			this.locationId = location.getLocationId();
		}
	}

	/**
	 * Convenience method that sets the default location of the currently authenticated user using the
	 * value of the user's default location property
	 */
	private void setUserLocation(boolean useDefault) {
		// location should be null if no user is logged in
		User user = getAuthenticatedUser();
		if (user == null) {
			this.locationId = null;
			return;
		}

		// intended to be when the user initially authenticates
		if (this.locationId == null && useDefault) {
			this.locationId = getDefaultLocationId(user);
		}
	}

	/**
	 * Convenience method that sets the default locale used by the currently authenticated user, using
	 * the value of the user's default local property
	 */
	private void setUserLocale(boolean useDefault) {
		// local should be null if no user is logged in
		User user = getAuthenticatedUser();
		if (user == null) {
			this.locale = null;
			return;
		}

		// intended to be when the user initially authenticates
		if (user.getUserProperties().containsKey("defaultLocale")) {
			String localeString = user.getUserProperty("defaultLocale");
			locale = LocaleUtility.fromSpecification(localeString);
		}

		if (locale == null && useDefault) {
			locale = LocaleUtility.getDefaultLocale();
		}

	}

	protected Integer getDefaultLocationId(User user) {
		String defaultLocation = user.getUserProperty(OpenmrsConstants.USER_PROPERTY_DEFAULT_LOCATION);
		if (StringUtils.isNotBlank(defaultLocation)) {
			LocationService ls = Context.getLocationService();
			//only go ahead if it has actually changed OR if wasn't set before
			try {
				int defaultId = Integer.parseInt(defaultLocation);
				if (this.locationId == null || this.locationId != defaultId) {
					// validate that the id is a valid id
					if (ls.getLocation(defaultId) != null) {
						return defaultId;
					}
				}
			} catch (NumberFormatException ignored) {}

			Location possibleLocation = ls.getLocationByUuid(defaultLocation);

			if (possibleLocation != null && (this.locationId == null || !this.locationId.equals(possibleLocation.getId()))) {
				return possibleLocation.getId();
			}

			log.warn("The default location for user '{}' is set to '{}', which is not a valid location", user.getUsername(),
			    defaultLocation);
		}

		return null;
	}

	/**
	 * Notifies privilege listener beans about any privilege check.
	 * <p>
	 * It is called by {@link UserContext#hasPrivilege(java.lang.String)}.
	 *
	 * @param user the authenticated user or <code>null</code> if not authenticated
	 * @param privilege the checked privilege
	 * @param hasPrivilege <code>true</code> if the authenticated user has the required privilege or if
	 *            it is a proxy privilege
	 * @see PrivilegeListener
	 * @since 1.8.4, 1.9.1, 1.10
	 */
	private void notifyPrivilegeListeners(User user, String privilege, boolean hasPrivilege) {
		for (PrivilegeListener privilegeListener : privilegeListeners.get()) {
			try {
				privilegeListener.privilegeChecked(user, privilege, hasPrivilege);
			} catch (Exception e) {
				log.error("Privilege listener has failed", e);
			}
		}
	}

	private void notifyUserSessionListener(User user, Event event, Status status) {
		for (UserSessionListener userSessionListener : userSessionListeners.get()) {
			userSessionListener.loggedInOrOut(user, event, status);
		}
	}

	/**
	 * The authenticated user's identity and roles as read from the database when they were loaded.
	 */
	private static final class Principal implements Serializable {

		private static final long serialVersionUID = 1L;

		private static final Principal NONE = new Principal(null, null, Collections.emptySet());

		/** The user object this was recorded for */
		private final User user;

		private final Integer userId;

		/** Names of the roles the user holds directly */
		private final Set<String> roleNames;

		private Principal(User user, Integer userId, Set<String> roleNames) {
			this.user = user;
			this.userId = userId;
			this.roleNames = Collections.unmodifiableSet(new HashSet<>(roleNames));
		}

		private boolean isAuthenticated() {
			return user != null;
		}

		/**
		 * Records a stored user's roles as read from the database. A user that isn't stored, as in tests or
		 * authentication schemes that don't persist users, keeps its in-memory roles.
		 */
		private static Principal of(User user) {
			return user == null ? NONE : of(user, user.getUserId());
		}

		/**
		 * As {@link #of(User)}, but for a user already known to be stored under {@code userId}, such as one
		 * reloaded by that id, whose own id may have been changed in memory.
		 */
		private static Principal of(User user, Integer userId) {
			if (user == null) {
				return NONE;
			}
			Set<String> roleNames;
			if (userId != null) {
				roleNames = Context.getContextDAO().getStoredRoleNames(userId);
			} else {
				roleNames = user.getRoles() == null ? Collections.emptySet()
				        : user.getRoles().stream().filter(Objects::nonNull).map(Role::getRole).filter(Objects::nonNull)
				                .collect(Collectors.toSet());
			}
			return new Principal(user, userId, roleNames);
		}
	}
}
