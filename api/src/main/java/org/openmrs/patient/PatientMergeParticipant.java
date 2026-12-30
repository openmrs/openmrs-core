/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.patient;

/**
 * Register a Spring bean to participate in a patient merge. Each phase runs in Spring order in the
 * caller's transaction. Throw an APIException to roll back the entire merge.
 *
 * @since 3.0.0
 */
public interface PatientMergeParticipant {

	/** Check constraints before any participant or core writes. Do not modify records here. */
	default void validateMerge(PatientMergeContext context) {
	}

	/** Called after all validation succeeds, before core moves any records. */
	default void beforeCoreMerge(PatientMergeContext context) {
	}

	/** Called after the core records have been merged, before the audit log is saved. */
	default void onCoreMerged(PatientMergeContext context) {
	}
}
