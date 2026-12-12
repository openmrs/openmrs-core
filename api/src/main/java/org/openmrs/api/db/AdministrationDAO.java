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

import org.openmrs.GlobalProperty;
import org.openmrs.OpenmrsObject;
import org.openmrs.api.AdministrationService;
import org.springframework.validation.Errors;

/**
 * Database methods for the AdministrationService
 *
 * @see org.openmrs.api.context.Context
 * @see org.openmrs.api.AdministrationService
 */
public interface AdministrationDAO {

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalProperty(String)
	 */
	public String getGlobalProperty(String propertyName) throws DAOException;

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertyObject(java.lang.String)
	 */
	public GlobalProperty getGlobalPropertyObject(String propertyName);

	/**
	 * Gets the name that the global property {@link #getGlobalPropertyObject(String)} finds for
	 * <code>propertyName</code> is stored under, which differs from <code>propertyName</code> when the
	 * lookup ignores case or the database treats other spellings as equal.
	 *
	 * @param propertyName the name to look up, not null
	 * @return the stored name, or null if no property is found
	 * @since 2.8.10
	 */
	public String getStoredGlobalPropertyName(String propertyName);

	/**
	 * Gets the value of the global property stored under <code>propertyName</code>, reading only the
	 * name and value columns of global_property. Unlike {@link #getGlobalProperty(String)} it does not
	 * load a {@link GlobalProperty}, so it works before Liquibase has added the other columns that the
	 * mapping expects, which is when startup reads the stored core and module versions.
	 *
	 * @param propertyName the name to look up, compared by the database as given, not null
	 * @return the value, or null if no property is found
	 * @since 2.9.0, 3.0.0
	 */
	public String getGlobalPropertyValue(String propertyName);

	/**
	 * @see org.openmrs.api.AdministrationService#getAllGlobalProperties()
	 */
	public List<GlobalProperty> getAllGlobalProperties() throws DAOException;

	public GlobalProperty getGlobalPropertyByUuid(String uuid) throws DAOException;

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertiesByPrefix(java.lang.String)
	 */
	public List<GlobalProperty> getGlobalPropertiesByPrefix(String prefix);

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertiesBySuffix(java.lang.String)
	 */
	public List<GlobalProperty> getGlobalPropertiesBySuffix(String suffix);

	/**
	 * @see org.openmrs.api.AdministrationService#purgeGlobalProperty(org.openmrs.GlobalProperty)
	 */
	public void deleteGlobalProperty(GlobalProperty gp) throws DAOException;

	/**
	 * @see org.openmrs.api.AdministrationService#saveGlobalProperty(org.openmrs.GlobalProperty)
	 */
	public GlobalProperty saveGlobalProperty(GlobalProperty gp) throws DAOException;

	/**
	 * @see org.openmrs.api.db.AdministrationDAO#executeSQL(java.lang.String, boolean)
	 */
	public List<List<Object>> executeSQL(String sql, boolean selectOnly) throws DAOException;

	/**
	 * @see org.openmrs.api.AdministrationService#getMaximumPropertyLength(Class, String)
	 */
	public long getMaximumPropertyLength(Class<? extends OpenmrsObject> aClass, String fieldName);

	/**
	 * @see org.openmrs.api.AdministrationService#validate(Object, Errors)
	 */
	public void validate(Object object, Errors errors) throws DAOException;

	/**
	 * @see AdministrationService#isDatabaseStringComparisonCaseSensitive()
	 */
	public boolean isDatabaseStringComparisonCaseSensitive() throws DAOException;

	/**
	 * @see AdministrationService#updatePostgresSequence()
	 */
	public void updatePostgresSequence() throws DAOException;
}
