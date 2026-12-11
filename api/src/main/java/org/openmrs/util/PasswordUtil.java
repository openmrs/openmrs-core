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

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.User;
import org.openmrs.api.APIException;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.InvalidCharactersPasswordException;
import org.openmrs.api.PasswordException;
import org.openmrs.api.ShortPasswordException;
import org.openmrs.api.WeakPasswordException;
import org.openmrs.api.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PasswordUtil {

	private static final Logger log = LoggerFactory.getLogger(PasswordUtil.class);

	/**
	 * Utility to check the validity of a password for a certain {@link User}. Passwords must be
	 * non-null. Their required strength is configured via global properties:
	 * <table summary="Configuration props">
	 * <tr>
	 * <th>Description</th>
	 * <th>Property</th>
	 * <th>Default Value</th>
	 * </tr>
	 * <tr>
	 * <th>Require that it not match the {@link User}'s username or system id
	 * <th>{@link OpenmrsConstants#GP_PASSWORD_CANNOT_MATCH_USERNAME_OR_SYSTEMID}</th>
	 * <th>true</th>
	 * </tr>
	 * <tr>
	 * <th>Require a minimum length
	 * <th>{@link OpenmrsConstants#GP_PASSWORD_MINIMUM_LENGTH}</th>
	 * <th>8</th>
	 * </tr>
	 * <tr>
	 * <th>Require both an upper and lower case character
	 * <th>{@link OpenmrsConstants#GP_PASSWORD_REQUIRES_UPPER_AND_LOWER_CASE}</th>
	 * <th>true</th>
	 * </tr>
	 * <tr>
	 * <th>Require at least one numeric character
	 * <th>{@link OpenmrsConstants#GP_PASSWORD_REQUIRES_DIGIT}</th>
	 * <th>true</th>
	 * </tr>
	 * <tr>
	 * <th>Require at least one non-numeric character
	 * <th>{@link OpenmrsConstants#GP_PASSWORD_REQUIRES_NON_DIGIT}</th>
	 * <th>true</th>
	 * </tr>
	 * <tr>
	 * <th>Require a match on the specified regular expression
	 * <th>{@link OpenmrsConstants#GP_PASSWORD_CUSTOM_REGEX}</th>
	 * <th>null</th>
	 * </tr>
	 * </table>
	 * <p>
	 * <strong>Should</strong> fail with short password by default<br/>
	 * <strong>Should</strong> fail with short password if not allowed<br/>
	 * <strong>Should</strong> pass with short password if allowed<br/>
	 * <strong>Should</strong> fail with digit only password by default<br/>
	 * <strong>Should</strong> fail with digit only password if not allowed<br/>
	 * <strong>Should</strong> pass with digit only password if allowed<br/>
	 * <strong>Should</strong> fail with char only password by default<br/>
	 * <strong>Should</strong> fail with char only password if not allowed<br/>
	 * <strong>Should</strong> pass with char only password if allowed<br/>
	 * <strong>Should</strong> fail without both upper and lower case password by default<br/>
	 * <strong>Should</strong> fail without both upper and lower case password if not allowed<br/>
	 * <strong>Should</strong> pass without both upper and lower case password if allowed<br/>
	 * <strong>Should</strong> fail with password equals to user name by default<br/>
	 * <strong>Should</strong> fail with password equals to user name if not allowed<br/>
	 * <strong>Should</strong> pass with password equals to user name if allowed<br/>
	 * <strong>Should</strong> fail with password equals to system id by default<br/>
	 * <strong>Should</strong> fail with password equals to system id if not allowed<br/>
	 * <strong>Should</strong> pass with password equals to system id if allowed<br/>
	 * <strong>Should</strong> fail with password not matching configured regex<br/>
	 * <strong>Should</strong> pass with password matching configured regex<br/>
	 * <strong>Should</strong> allow password to contain non alphanumeric characters<br/>
	 * <strong>Should</strong> allow password to contain white spaces<br/>
	 * <strong>Should</strong> still work without an open session
	 *
	 * @param username user name of the user with password to validated
	 * @param password string that will be validated
	 * @param systemId system id of the user with password to be validated
	 * @throws PasswordException
	 * @since 1.5
	 */
	public static void validatePassword(String username, String password, String systemId) throws PasswordException {

		// default values for all of the global properties
		String userGp = "true";
		String lengthGp = "8";
		String caseGp = "true";
		String digitGp = "true";
		String nonDigitGp = "true";
		String regexGp = null;
		AdministrationService svc = null;

		try {
			svc = Context.getAdministrationService();
		} catch (APIException apiEx) {
			// if a service isn't available, fail quietly and just do the
			// defaults
			PasswordUtil.log.debug("Unable to get global properties", apiEx);
		}

		if (svc != null && Context.isSessionOpen()) {
			// (the session won't be open here to allow for the unit test to
			// fake not having the admin service available)
			// these properties are the system's own password policy, which it has to be able to enforce
			// against any user, including one who holds no privilege to read global properties at all
			Context.addProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			try {
				userGp = svc.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_CANNOT_MATCH_USERNAME_OR_SYSTEMID, userGp);
				lengthGp = svc.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_MINIMUM_LENGTH, lengthGp);
				caseGp = svc.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_REQUIRES_UPPER_AND_LOWER_CASE, caseGp);
				digitGp = svc.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_REQUIRES_DIGIT, digitGp);
				nonDigitGp = svc.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_REQUIRES_NON_DIGIT, nonDigitGp);
				regexGp = svc.getGlobalProperty(OpenmrsConstants.GP_PASSWORD_CUSTOM_REGEX, regexGp);
			} finally {
				Context.removeProxyPrivilege(PrivilegeConstants.GET_GLOBAL_PROPERTIES);
			}
		}

		if (password == null) {
			throw new WeakPasswordException();
		}

		if ("true".equals(userGp) && (password.equals(username) || password.equals(systemId))) {
			throw new WeakPasswordException();
		}

		if (StringUtils.isNotEmpty(lengthGp)) {
			try {
				int minLength = Integer.parseInt(lengthGp);
				if (password.length() < minLength) {
					throw new ShortPasswordException(OpenmrsUtil.getMessage("error.password.length", lengthGp));
				}
			} catch (NumberFormatException nfe) {
				PasswordUtil.log.warn(
				    "Error in global property <" + OpenmrsConstants.GP_PASSWORD_MINIMUM_LENGTH + "> must be an Integer");
			}
		}

		if ("true".equals(caseGp) && !containsUpperAndLowerCase(password)) {
			throw new InvalidCharactersPasswordException(OpenmrsUtil.getMessage("error.password.requireMixedCase"));
		}

		if ("true".equals(digitGp) && !containsDigit(password)) {
			throw new InvalidCharactersPasswordException(OpenmrsUtil.getMessage("error.password.requireNumber"));
		}

		if ("true".equals(nonDigitGp) && containsOnlyDigits(password)) {
			throw new InvalidCharactersPasswordException(OpenmrsUtil.getMessage("error.password.requireLetter"));
		}

		if (StringUtils.isNotEmpty(regexGp)) {
			try {
				Pattern pattern = Pattern.compile(regexGp);
				Matcher matcher = pattern.matcher(password);
				if (!matcher.matches()) {
					throw new InvalidCharactersPasswordException(OpenmrsUtil.getMessage("error.password.different"));
				}
			} catch (PatternSyntaxException pse) {
				PasswordUtil.log.warn("Invalid regex of " + regexGp + " defined in global property <"
				        + OpenmrsConstants.GP_PASSWORD_CUSTOM_REGEX + ">.");
			}
		}
	}

	/**
	 * <p>
	 * <strong>Should</strong> return true if string contains upper and lower case<br/>
	 * <strong>Should</strong> return false if string does not contain lower case characters<br/>
	 * <strong>Should</strong> return false if string does not contain upper case characters
	 *
	 * @param test the string to test
	 * @return true if the passed string contains both upper and lower case characters
	 */
	public static boolean containsUpperAndLowerCase(String test) {
		if (test != null) {
			Pattern pattern = Pattern.compile("^(?=.*?[A-Z])(?=.*?[a-z])[\\w|\\W]*$");
			Matcher matcher = pattern.matcher(test);
			return matcher.matches();
		}
		return false;
	}

	/**
	 * <p>
	 * <strong>Should</strong> return true if string contains only digits<br/>
	 * <strong>Should</strong> return false if string contains any non-digits
	 *
	 * @param test the string to test
	 * @return true if the passed string contains only numeric characters
	 */
	public static boolean containsOnlyDigits(String test) {
		if (test != null) {
			for (char c : test.toCharArray()) {
				if (!Character.isDigit(c)) {
					return false;
				}
			}
		}
		return StringUtils.isNotEmpty(test);
	}

	/**
	 * <p>
	 * <strong>Should</strong> return true if string contains any digits<br/>
	 * <strong>Should</strong> return false if string contains no digits
	 *
	 * @param test the string to test
	 * @return true if the passed string contains any numeric characters
	 */
	public static boolean containsDigit(String test) {
		if (test != null) {
			for (char c : test.toCharArray()) {
				if (Character.isDigit(c)) {
					return true;
				}
			}
		}
		return false;
	}
}
