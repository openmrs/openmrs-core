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

/**
 * Thrown when an attempt is made to void a drug order that has a non-voided medication dispense.
 *
 * @since 3.0.0
 */
public class CannotVoidDispensedOrderException extends OrderEntryException {

	public static final long serialVersionUID = 22121316L;

	public CannotVoidDispensedOrderException() {
		super("Order.cannot.void.dispensed", new Object[0]);
	}
}
