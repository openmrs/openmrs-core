/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db;

import java.util.List;

import org.openmrs.DrugOrder;
import org.openmrs.MedicationDispense;
import org.openmrs.parameter.MedicationDispenseCriteria;

/**
 * This interface defines database methods for the MedicationDispense domain
 *
 * @since 2.6.0
 */
public interface MedicationDispenseDAO {

	/**
	 * Gets a MedicationDispense by id
	 *
	 * @param medicationDispenseId the id of the MedicationDispense to retrieve
	 * @return the MedicationDispense with the given id, or null if none exists
	 */
	MedicationDispense getMedicationDispense(Integer medicationDispenseId);

	/**
	 * Gets a MedicationDispense based on the uuid
	 *
	 * @param uuid - uuid of the MedicationDispense to be returned
	 * @return the MedicationDispense
	 */
	MedicationDispense getMedicationDispenseByUuid(String uuid);

	/**
	 * Gets all MedicationDispense results that match the given criteria
	 *
	 * @param criteria - the criteria for the returned MedicationDispense results
	 * @return a list of MedicationDispenses
	 */
	List<MedicationDispense> getMedicationDispenseByCriteria(MedicationDispenseCriteria criteria);

	/**
	 * Saves a MedicationDispense
	 *
	 * @param medicationDispense - the MedicationDispense to be saved
	 */
	MedicationDispense saveMedicationDispense(MedicationDispense medicationDispense);

	/**
	 * Checks what is currently saved in the database for the given dispense, ignoring any unsaved
	 * changes to it.
	 *
	 * @param medicationDispense the dispense to check
	 * @param drugOrder the drug order to compare with
	 * @return true if the dispense is saved as not voided and for the given drug order
	 * @since 3.0.0
	 */
	boolean isSavedAsActiveDispenseOf(MedicationDispense medicationDispense, DrugOrder drugOrder);

	/**
	 * Remove a MedicationDispense from the database.
	 *
	 * @param medicationDispense the MedicationDispense to be purged
	 */
	void deleteMedicationDispense(MedicationDispense medicationDispense);
}
