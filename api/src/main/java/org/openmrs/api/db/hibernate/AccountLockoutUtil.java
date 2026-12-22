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

import java.util.concurrent.TimeUnit;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.api.context.Context;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Utility methods for the account lockout mechanism. The first lockout lasts the duration
 * configured in {@link OpenmrsConstants#GP_UNLOCK_ACCOUNT_WAITING_TIME}, and every consecutive
 * lockout doubles that duration up to
 * {@link OpenmrsConstants#GP_MAX_ACCOUNT_LOCKOUT_DURATION}; an initial duration configured above
 * that maximum is honored as-is.
 */
final class AccountLockoutUtil {
	
	private static final Logger log = LoggerFactory.getLogger(AccountLockoutUtil.class);
	
	private static final long DEFAULT_INITIAL_LOCKOUT_DURATION_MS = TimeUnit.MINUTES.toMillis(10);
	
	private static final long DEFAULT_MAX_LOCKOUT_DURATION_MS = TimeUnit.HOURS.toMillis(24);
	
	private AccountLockoutUtil() {
	}
	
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
	
	static long getLockoutDurationMs(long lockoutCount) {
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
	
	static long getLockoutEndTimeMs(long lockoutStartMs, long lockoutCount) {
		long lockoutDuration = getLockoutDurationMs(lockoutCount);
		return lockoutStartMs > Long.MAX_VALUE - lockoutDuration ? Long.MAX_VALUE : lockoutStartMs + lockoutDuration;
	}
	
	static Long getLockoutStartMs(String lockoutTimestampString) {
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
	
	static long getLockoutCount(String lockoutCountString) {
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
