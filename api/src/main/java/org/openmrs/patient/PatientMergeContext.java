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

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.openmrs.Patient;
import org.openmrs.person.PersonMergeLogData;

/**
 * State shared by the participants in one merge. Configuration keys are defined by
 * {@link org.openmrs.api.PatientMergeService}. Do not retain this context after the merge.
 *
 * @since 3.0.0
 */
public class PatientMergeContext {

	private final Patient preferred;

	private final Patient notPreferred;

	private final Map<String, Object> configuration;

	private final PersonMergeLogData mergeLog = new PersonMergeLogData();

	public PatientMergeContext(Patient preferred, Patient notPreferred, Map<String, Object> configuration) {
		this.preferred = preferred;
		this.notPreferred = notPreferred;
		Map<String, Object> options = configuration == null ? new HashMap<>() : new HashMap<>(configuration);
		options.values().removeIf(Objects::isNull);
		this.configuration = Map.copyOf(options);
	}

	public Patient getPreferred() {
		return preferred;
	}

	public Patient getNotPreferred() {
		return notPreferred;
	}

	public Map<String, Object> getConfiguration() {
		return configuration;
	}

	public PersonMergeLogData getMergeLog() {
		return mergeLog;
	}
}
