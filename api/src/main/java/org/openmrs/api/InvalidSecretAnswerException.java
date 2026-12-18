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

import org.openmrs.api.context.Context;

/**
 * Thrown when a password change that relies on a user's secret answer is refused, because the user
 * has no secret question, the answer is wrong or too many wrong answers have been given.
 *
 * @since 2.6.18, 2.7.10, 2.8.11
 */
public class InvalidSecretAnswerException extends APIException {
	
	private static final long serialVersionUID = 1L;
	
	/**
	 * @param messageKey the message code to resolve with the message source
	 */
	public InvalidSecretAnswerException(String messageKey) {
		super(Context.getMessageSourceService().getMessage(messageKey));
	}
}
