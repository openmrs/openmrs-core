/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.util;

import java.util.concurrent.TimeUnit;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.api.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Utility methods for the account lockout mechanism. The first lockout lasts the duration
 * configured in {@link OpenmrsConstants#GP_UNLOCK_ACCOUNT_WAITING_TIME}, and every consecutive
 * lockout doubles that duration up to
 * {@link OpenmrsConstants#GP_MAX_ACCOUNT_LOCKOUT_DURATION}.
 */
public final class AccountLockoutUtil {
	
	private static final Logger log = LoggerFactory.getLogger(AccountLockoutUtil.class);
	
	private static final long DEFAULT_INITIAL_LOCKOUT_DURATION_MS = TimeUnit.MINUTES.toMillis(10);
	
	private static final long DEFAULT_MAX_LOCKOUT_DURATION_MS = TimeUnit.HOURS.toMillis(24);
	
	private AccountLockoutUtil() {
	}
	
	/**
	 * Calculates the duration of a lockout. The first lockout lasts
	 * {@code initialDurationMs}, and every consecutive lockout doubles that duration until
	 * {@code maximumDurationMs} is reached. The maximum only caps how far the duration grows; it
	 * does not shorten an initial duration configured above it. The loop stops once the maximum is
	 * reached so that a corrupt or unusually large lockout count cannot overflow the calculation.
	 *
	 * @param lockoutCount the number of consecutive lockouts, where the first lockout is 1
	 * @param initialDurationMs the duration of the first lockout in milliseconds
	 * @param maximumDurationMs the maximum duration that a lockout can grow to in milliseconds
	 * @return the lockout duration in milliseconds
	 */
	static long calculateLockoutDurationMs(long lockoutCount, long initialDurationMs, long maximumDurationMs) {
		if (initialDurationMs <= 0) {
			return 0L;
		}
		
		long maximum = maximumDurationMs > 0 ? maximumDurationMs : initialDurationMs;
		long durationMs = initialDurationMs;
		
		for (long lockout = 1; lockout < lockoutCount && durationMs < maximum; lockout++) {
			durationMs = durationMs > maximum / 2 ? maximum : durationMs * 2;
		}
		return durationMs;
	}
	
	/**
	 * Gets the configured lockout duration for the given number of consecutive lockouts.
	 *
	 * @param lockoutCount the number of consecutive lockouts, where the first lockout is 1
	 * @return the lockout duration in milliseconds
	 */
	public static long getLockoutDurationMs(long lockoutCount) {
		long initialDurationMs = DEFAULT_INITIAL_LOCKOUT_DURATION_MS;
		long maximumDurationMs = DEFAULT_MAX_LOCKOUT_DURATION_MS;
		
		try {
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			initialDurationMs = getMinutesGlobalProperty(OpenmrsConstants.GP_UNLOCK_ACCOUNT_WAITING_TIME, initialDurationMs);
			maximumDurationMs = getMinutesGlobalProperty(OpenmrsConstants.GP_MAX_ACCOUNT_LOCKOUT_DURATION, maximumDurationMs);
		}
		catch (Exception e) {
			log.error("Unable to read the account lockout global properties. Using the default initial duration "
			        + "of 10 minutes and maximum duration of 24 hours.", e);
		}
		finally {
			Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
		}
		
		return calculateLockoutDurationMs(lockoutCount, initialDurationMs, maximumDurationMs);
	}
	
	private static long getMinutesGlobalProperty(String property, long defaultDurationMs) {
		String configuredValue = Context.getAdministrationService().getGlobalProperty(property);
		if (StringUtils.isNotBlank(configuredValue)) {
			try {
				long minutes = Long.parseLong(configuredValue.trim());
				if (minutes >= 0) {
					return TimeUnit.MINUTES.toMillis(minutes);
				}
			}
			catch (NumberFormatException e) {
				log.error("Unable to convert the global property {} to a valid number of minutes. Using the default.",
				    property, e);
			}
		}
		return defaultDurationMs;
	}
	
	/**
	 * Gets the time at which a lockout that started at {@code lockoutStartMs} ends for the given
	 * number of consecutive lockouts. The result saturates at {@link Long#MAX_VALUE} so that a
	 * corrupt timestamp or count cannot overflow into a negative time.
	 *
	 * @param lockoutStartMs the time the lockout started in milliseconds since the epoch
	 * @param lockoutCount the number of consecutive lockouts, where the first lockout is 1
	 * @return the time the lockout ends in milliseconds since the epoch
	 */
	public static long getLockoutEndTimeMs(long lockoutStartMs, long lockoutCount) {
		long lockoutDuration = getLockoutDurationMs(lockoutCount);
		if (lockoutStartMs < 0) {
			return lockoutDuration;
		}
		return lockoutStartMs > Long.MAX_VALUE - lockoutDuration ? Long.MAX_VALUE : lockoutStartMs + lockoutDuration;
	}
	
	/**
	 * Gets the stored lockout start time in milliseconds since the epoch.
	 *
	 * @param lockoutTimestampString the stored value, may be null or blank
	 * @return the lockout start time, or null when no lockout start is recorded
	 */
	public static Long getLockoutStartMs(String lockoutTimestampString) {
		if (StringUtils.isBlank(lockoutTimestampString) || "0".equals(lockoutTimestampString)) {
			return null;
		}
		
		try {
			long lockoutStart = Long.parseLong(lockoutTimestampString.trim());
			return lockoutStart > 0 ? lockoutStart : null;
		}
		catch (NumberFormatException e) {
			return null;
		}
	}
	
	/**
	 * Gets the number of consecutive lockouts stored in the given property or security state value.
	 *
	 * @param lockoutCountString the stored value, may be null or blank
	 * @return the number of consecutive lockouts, defaulting to zero if none is defined
	 */
	public static long getLockoutCount(String lockoutCountString) {
		if (StringUtils.isBlank(lockoutCountString)) {
			return 0L;
		}
		
		try {
			return Math.max(Long.parseLong(lockoutCountString.trim()), 0L);
		}
		catch (NumberFormatException e) {
			log.warn("bad value stored in lockout count: {}", lockoutCountString);
			return 0L;
		}
	}
}
