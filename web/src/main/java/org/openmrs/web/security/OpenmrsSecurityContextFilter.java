/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.web.security;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;

import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.SessionPrincipal;
import org.openmrs.api.context.UserContext;
import org.openmrs.util.OpenmrsClassLoader;
import org.openmrs.web.SessionTimeoutHttpSessionListener;
import org.openmrs.web.WebConstants;
import org.openmrs.web.session.DistributedHttpSessionCondition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.web.util.OnCommittedResponseWrapper;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts the user's {@link UserContext} on the request thread, so the OpenMRS API - which keeps
 * authentication on the current {@link Thread} - sees it on whichever thread serves the request.
 * Registered as part of {@link WebSecurityConfig}'s {@code SecurityFilterChain}, superseding
 * {@code org.openmrs.web.filter.OpenmrsFilter}, which did this from outside Spring Security.
 * <p>
 * It runs early - before {@code CSRFGuard}, {@code ModuleFilter} and everything downstream - since
 * all of those need the {@link org.springframework.security.core.Authentication} it installs via
 * {@link Context#setUserContext(UserContext)}. {@link OpenmrsAuthorizationFilter} sits further down
 * {@code web.xml}, after {@code ModuleFilter}, and authorizes against whatever authentication is
 * current by then - possibly one a module's own filter installed in between. See
 * {@link OpenmrsAuthenticationToken} for the token type installed here.
 * <p>
 * When distributed sessions are enabled ({@code session.distributed=true}) the non-replicable
 * {@link UserContext} is not stored on the session; a marshallable {@link SessionPrincipal}
 * snapshot is stored instead and rebuilt into a {@link UserContext} each request, with changes
 * written back explicitly at end of request (a replicated store only persists {@code setAttribute}
 * calls, not in-place mutation). When the feature is off (the default) the legacy behavior is
 * unchanged: the live {@link UserContext} is created once and kept on the session.
 *
 * @since 3.0.0
 */
public class OpenmrsSecurityContextFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger(OpenmrsSecurityContextFilter.class);

	private volatile Boolean distributedSessionsEnabled;

	/**
	 * @see org.springframework.web.filter.OncePerRequestFilter#doFilterInternal(HttpServletRequest,
	 *      HttpServletResponse, FilterChain)
	 */
	@Override
	protected void doFilterInternal(HttpServletRequest httpRequest, HttpServletResponse httpResponse, FilterChain chain)
	        throws ServletException, IOException {

		// used by htmlInclude tag
		httpRequest.setAttribute(WebConstants.INIT_REQ_UNIQUE_ID, String.valueOf(System.currentTimeMillis()));

		log.debug("requestURI {}", httpRequest.getRequestURI());
		log.debug("requestURL {}", httpRequest.getRequestURL());
		log.debug("request path info {}", httpRequest.getPathInfo());

		applyCsrfCacheHeaders(httpRequest, httpResponse);

		if (distributedSessionsEnabled()) {
			doFilterWithDistributedSession(httpRequest, httpResponse, chain);
		} else {
			doFilterWithLocalSession(httpRequest, httpResponse, chain);
		}
	}

	/**
	 * The {@code session.distributed} flag is fixed at startup, so it is resolved once and cached;
	 * resolving it per request would copy the runtime properties every time when the feature is off
	 * (the default). The single source of truth is {@link DistributedHttpSessionCondition#isEnabled()},
	 * so this filter and {@link org.openmrs.web.session.DistributedHttpSessionConfig} never disagree.
	 */
	private boolean distributedSessionsEnabled() {
		Boolean cached = distributedSessionsEnabled;
		if (cached == null) {
			cached = DistributedHttpSessionCondition.isEnabled();
			distributedSessionsEnabled = cached;
		}
		return cached;
	}

	/**
	 * Legacy behaviour (unchanged), used when {@code session.distributed=false}: the live
	 * {@link UserContext} is created once and kept on the HTTP session, mutated in place across
	 * requests.
	 */
	private void doFilterWithLocalSession(HttpServletRequest httpRequest, HttpServletResponse httpResponse,
	        FilterChain chain) throws ServletException, IOException {

		HttpSession httpSession = httpRequest.getSession();

		// User context is created if it doesn't already exist and added to the session
		// note: this usercontext storage logic is copied to webinf/view/uncaughtexception.jsp to
		// 		 prevent stack traces being shown to non-authenticated users
		UserContext userContext = (UserContext) httpSession.getAttribute(WebConstants.OPENMRS_USER_CONTEXT_HTTPSESSION_ATTR);

		// if there isn't a userContext on the session yet, create one and set it onto the session
		if (userContext == null) {
			userContext = new UserContext(Context.getAuthenticationScheme());
			httpSession.setAttribute(WebConstants.OPENMRS_USER_CONTEXT_HTTPSESSION_ATTR, userContext);

			log.debug("Just set user context {} as attribute on session", userContext);
		}

		// determine the username to store on the session
		String username = "-anonymous user-";
		User user = userContext.getAuthenticatedUser();

		if (user != null) {
			// set username as attribute on session so parent servlet container
			// can identify sessions easier
			username = user.getUsername();
		}

		setSessionAttributeIfChanged(httpSession, "username", username);
		setSessionAttributeIfChanged(httpSession, "locale", userContext.getLocale());

		// Add the user context to the current thread
		Context.setUserContext(userContext);
		Thread.currentThread().setContextClassLoader(OpenmrsClassLoader.getInstance());

		log.debug("before chain.Filter");

		// Bind the request so downstream filters reaching for it via RequestContextHolder (e.g.
		// CSRFGuard's session-backed token holder) behave as they do with the flag on. Bound above the
		// try so a throw earlier in this method cannot leave the request bound to the thread.
		RequestAttributes previousAttributes = RequestContextHolder.getRequestAttributes();
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));

		// continue the filter chain (going on to the rest of Spring Security, authorization, etc)
		try {
			chain.doFilter(httpRequest, httpResponse);
		} finally {
			Context.clearUserContext();
			RequestContextHolder.setRequestAttributes(previousAttributes);
		}

		log.debug("after chain.doFilter");
	}

	/**
	 * @return whether the request targets a legacy UI page (*.htm/*.html/*.jsp/*.form) or the context
	 *         root / a welcome-file directory URI: the requests whose responses embed CSRFGuard tokens
	 *         and so need a session. The context root matters because CSRFGuard only mints a master
	 *         token for a request that already had a session; without it the welcome page's csrfguard
	 *         script gets an empty token and the login POST fails.
	 */
	private static boolean isLegacyPageRequest(HttpServletRequest httpRequest) {
		String uri = httpRequest.getRequestURI();
		return uri.endsWith("/") || uri.endsWith(".htm") || uri.endsWith(".html") || uri.endsWith(".jsp")
		        || uri.endsWith(".form");
	}

	/**
	 * Distributed behaviour, used when {@code session.distributed=true}: rebuild the
	 * {@link UserContext} from the replicated {@link SessionPrincipal} snapshot for this request, then
	 * write any change back explicitly so it replicates. Login stores the authenticated state inside
	 * the request scope. Anonymous non-legacy requests spawn no replicated session; legacy
	 * (non-{@code /ws/}) requests get one so CSRFGuard further down the chain keeps minting tokens, and
	 * that session also persists the anonymous state (so a language choice survives the next request
	 * and a node failover).
	 * <p>
	 * A stored session that fails to deserialize never reaches this filter: the repository wrapper
	 * ({@code UnreadableSessionPurgingSessionRepository}) drops it at the load point, so every caller
	 * (including {@code CookieClearingFilter}, which {@code web.xml} runs above this filter) sees an
	 * absent session. Transient cache failures propagate instead, so a request never replaces the
	 * browser's session cookie.
	 */
	private void doFilterWithDistributedSession(HttpServletRequest httpRequest, HttpServletResponse httpResponse,
	        FilterChain chain) throws ServletException, IOException {

		// CSRFGuard (further down the chain) only mints a token for a request that already has a
		// session. Scoping session creation to legacy page URIs keeps asset and bot requests from
		// minting a replicated session per hit; under anonymous traffic that would flood the sessions
		// cache and evict authenticated users. REST (/ws/) stays sessionless.
		if (isLegacyPageRequest(httpRequest)) {
			httpRequest.getSession(true);
		}
		HttpSession existing = httpRequest.getSession(false);
		Object stored = existing == null ? null
		        : existing.getAttribute(WebConstants.OPENMRS_SESSION_PRINCIPAL_HTTPSESSION_ATTR);
		// instanceof (not a cast): an incompatible stored value degrades to anonymous rather than
		// throwing on every request (e.g. after a class/serialVersionUID change across an upgrade).
		SessionPrincipal before = stored instanceof SessionPrincipal principal ? principal : null;

		boolean principalRebuilt;
		UserContext userContext;
		try {
			userContext = UserContext.fromSessionPrincipal(Context.getAuthenticationScheme(), before);
			principalRebuilt = true;
		} catch (RuntimeException e) {
			// Transient failure re-fetching the user (e.g. the database is briefly unavailable). Serve this
			// one request anonymously, but do NOT treat it as a logout: skip the end-of-request write below so
			// the replicated session (and the user's login) survives. The next request retries the rebuild.
			log.warn("Could not rebuild the user from the session principal; serving this request anonymously", e);
			userContext = new UserContext(Context.getAuthenticationScheme());
			principalRebuilt = false;
		}
		Context.setUserContext(userContext);
		Thread.currentThread().setContextClassLoader(OpenmrsClassLoader.getInstance());

		// Bind the request so the login listener can reach it: REST authenticates in a filter, before the
		// servlet binds request attributes. Restore any previous binding afterwards.
		RequestAttributes previousAttributes = RequestContextHolder.getRequestAttributes();
		ServletRequestAttributes attributes = new ServletRequestAttributes(httpRequest, httpResponse);
		RequestContextHolder.setRequestAttributes(attributes);

		// REST answers go out before the chain returns, so a changed location or locale is stored just
		// before the response commits, not only at end of request, but only while the session still holds
		// the same user (logout may invalidate it). The end-of-request write compares against what was stored.
		UserContext current = userContext;
		AtomicReference<SessionPrincipal> known = new AtomicReference<>(before);
		HttpServletResponse storing = new OnCommittedResponseWrapper(httpResponse) {

			@Override
			protected void onResponseCommitted() {
				try {
					HttpSession session = httpRequest.getSession(false);
					Object held = session == null ? null
					        : session.getAttribute(WebConstants.OPENMRS_SESSION_PRINCIPAL_HTTPSESSION_ATTR);
					SessionPrincipal now = current.toSessionPrincipal();
					if (held instanceof SessionPrincipal principal
					        && Objects.equals(principal.getUserUuid(), now.getUserUuid())) {
						setSessionAttributeIfChanged(session, WebConstants.OPENMRS_SESSION_PRINCIPAL_HTTPSESSION_ATTR, now);
						known.set(now);
					}
				} catch (Exception e) {
					log.warn("Could not persist the distributed session before the response", e);
				}
			}
		};

		try {
			chain.doFilter(httpRequest, storing);
		} finally {
			// End-of-request work runs in a finally, so guard it: a failure here must not mask an
			// exception thrown by the filter chain.
			if (principalRebuilt) {
				try {
					writeSessionPrincipal(known.get(), httpRequest);
				} catch (Exception e) {
					log.warn("Could not persist the distributed session at end of request", e);
				}
			}
			try {
				attributes.requestCompleted();
			} catch (Exception e) {
				log.warn("Could not complete request attributes", e);
			}
			RequestContextHolder.setRequestAttributes(previousAttributes);
			Context.clearUserContext();
		}
	}

	/**
	 * Persists end-of-request session state in distributed mode: INVALIDATE drops the session, WRITE
	 * stores the current {@link SessionPrincipal} (plus username/locale) on an existing session, NONE
	 * does nothing. The principal and the username/locale attributes come from a single snapshot of the
	 * current context so they always describe the same state.
	 */
	private void writeSessionPrincipal(SessionPrincipal before, HttpServletRequest httpRequest) {
		try {
			UserContext current = Context.getUserContext();
			SessionPrincipal after = current.toSessionPrincipal();
			SessionWrite decision = decideSessionWrite(before, after);

			if (decision == SessionWrite.INVALIDATE) {
				HttpSession toInvalidate = httpRequest.getSession(false);
				if (toInvalidate != null) {
					toInvalidate.invalidate();
				}
				return;
			}

			// Reuse an existing session only; do not create one here, since that would fail once the response
			// is committed. It was already established at login, or pre-exists.
			HttpSession session = httpRequest.getSession(false);
			if (session == null) {
				if (decision == SessionWrite.WRITE && after.isAuthenticated()) {
					log.warn("Authenticated state was not persisted: no HTTP session exists at end of request "
					        + "(login may have happened after the response was committed)");
				}
				return;
			}
			if (session.isNew()) {
				// session.timeout has to be applied to the real session: Spring Session hands
				// HttpSessionListener beans a copy, so the SessionTimeoutHttpSessionListener registered in
				// web.xml never sees this one.
				new SessionTimeoutHttpSessionListener().sessionCreated(new HttpSessionEvent(session));
			}
			if (decision == SessionWrite.WRITE) {
				session.setAttribute(WebConstants.OPENMRS_SESSION_PRINCIPAL_HTTPSESSION_ATTR, after);
			}
			// Keep the username/locale convenience attributes current even when the principal itself is
			// unchanged (e.g. a renamed account): setSessionAttributeIfChanged is a no-op when nothing changed.
			setSessionAttributeIfChanged(session, "username", usernameOf(current));
			setSessionAttributeIfChanged(session, "locale", current.getLocale());
		} catch (Exception e) {
			// Never fail the request for end-of-request persistence, and never invalidate on an
			// unexpected error: a transient failure must not log the user out.
			log.warn("Skipping distributed session write due to end-of-request failure", e);
		}
	}

	/**
	 * Side-effect-free decision of what to persist at end of request, comparing the principal loaded at
	 * the start ({@code before}) with the one after any change ({@code after}): INVALIDATE (became
	 * unauthenticated), WRITE (any principal change, including the first anonymous snapshot on an
	 * existing session, so a language choice survives the next request), or NONE (unchanged). Session
	 * existence is not an input: {@link #writeSessionPrincipal} never creates one, so a sessionless
	 * anonymous request stays sessionless.
	 */
	static SessionWrite decideSessionWrite(SessionPrincipal before, SessionPrincipal after) {
		boolean wasAuthenticated = before != null && before.isAuthenticated();
		boolean isAuthenticated = after != null && after.isAuthenticated();

		if (wasAuthenticated && !isAuthenticated) {
			return SessionWrite.INVALIDATE;
		}
		if (after != null && !Objects.equals(before, after)) {
			return SessionWrite.WRITE;
		}
		return SessionWrite.NONE;
	}

	enum SessionWrite {
		NONE,
		WRITE,
		INVALIDATE
	}

	private static String usernameOf(UserContext userContext) {
		User user = userContext.getAuthenticatedUser();
		return user != null ? user.getUsername() : "-anonymous user-";
	}

	/**
	 * The csrfguard script has the CSRF token dynamically embedded in it, so it must never be cached: a
	 * cached copy would hand one user's token to another. For that to be safe, this filter (part of
	 * {@code springSecurityFilterChain}) must run before {@code CSRFGuard}, which {@code web.xml}
	 * guarantees.
	 */
	private void applyCsrfCacheHeaders(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
		if (httpRequest.getRequestURI().endsWith("csrfguard")) {
			httpResponse.setHeader("Cache-Control", "no-cache, no-store, must-revalidate"); // HTTP 1.1.
			httpResponse.setHeader("Pragma", "no-cache"); // HTTP 1.0.
			httpResponse.setHeader("Expires", "0"); // Proxies.
		}
	}

	private void setSessionAttributeIfChanged(HttpSession session, String name, Object value) {
		if (!Objects.equals(session.getAttribute(name), value)) {
			session.setAttribute(name, value);
		}
	}
}
