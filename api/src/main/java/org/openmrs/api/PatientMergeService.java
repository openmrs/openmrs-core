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

import java.util.Map;

import org.openmrs.Patient;
import org.openmrs.serialization.SerializationException;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.security.access.prepost.PreAuthorize;

/**
 * Merges two patients in one transaction. An empty configuration retains the standard checks.
 *
 * @since 3.0.0
 */
public interface PatientMergeService extends OpenmrsService {

	/** Collection of person attribute type UUIDs to exclude from the copy. */
	String PERSON_ATTRIBUTES_TO_IGNORE = "personAttributesToIgnore";

	/** Boolean override of the default same-type active order check. */
	String REQUIRE_NO_ACTIVE_ORDER_OF_SAME_TYPE = "requireNoActiveOrderOfSameType";

	/**
	 * Move the records of notPreferred to preferred and void notPreferred.
	 *
	 * @param mergeConfig options for this merge only
	 */
	@PreAuthorize("hasPermission(#preferred, '" + PrivilegeConstants.MERGE_PATIENTS + "') and hasPermission(#notPreferred, '"
	        + PrivilegeConstants.MERGE_PATIENTS + "')")
	void mergePatients(Patient preferred, Patient notPreferred, Map<String, Object> mergeConfig)
	        throws APIException, SerializationException;
}
