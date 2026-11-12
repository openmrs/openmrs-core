/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.impl;

import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import org.apache.commons.lang3.StringUtils;
import org.openmrs.ConceptSource;
import org.openmrs.GlobalProperty;
import org.openmrs.ImplementationId;
import org.openmrs.OpenmrsData;
import org.openmrs.OpenmrsMetadata;
import org.openmrs.OpenmrsObject;
import org.openmrs.Privilege;
import org.openmrs.User;
import org.openmrs.api.APIException;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.EventListeners;
import org.openmrs.api.GlobalPropertyListener;
import org.openmrs.api.RefByUuid;
import org.openmrs.api.cache.GlobalPropertyCache;
import org.openmrs.api.context.Context;
import org.openmrs.api.db.AdministrationDAO;
import org.openmrs.customdatatype.CustomDatatype;
import org.openmrs.customdatatype.CustomDatatypeUtil;
import org.openmrs.customdatatype.CustomValueDescriptor;
import org.openmrs.customdatatype.Customizable;
import org.openmrs.customdatatype.SingleCustomValue;
import org.openmrs.layout.LayoutSupport;
import org.openmrs.layout.LayoutTemplate;
import org.openmrs.messagesource.PresentationMessage;
import org.openmrs.module.Module;
import org.openmrs.module.ModuleClassLoader;
import org.openmrs.module.ModuleFactory;
import org.openmrs.module.ModuleUtil;
import org.openmrs.obs.ComplexData;
import org.openmrs.person.PersonMergeLogData;
import org.openmrs.util.DatabaseUpdateException;
import org.openmrs.util.DatabaseUpdater;
import org.openmrs.util.HttpClient;
import org.openmrs.util.LocaleUtility;
import org.openmrs.util.OpenmrsConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.Errors;

/**
 * Default implementation of the administration services. This class should not be used on its own.
 * The current OpenMRS implementation should be fetched from the Context
 *
 * @see org.openmrs.api.AdministrationService
 * @see org.openmrs.api.context.Context
 */
@Service("adminService")
@Transactional
public class AdministrationServiceImpl extends BaseOpenmrsService implements AdministrationService, GlobalPropertyListener, RefByUuid {

	private static final Logger log = LoggerFactory.getLogger(AdministrationServiceImpl.class);

	@Autowired
	protected AdministrationDAO dao;

	@Autowired
	private GlobalPropertyCache globalPropertyCache;

	@Autowired
	@Qualifier("openmrsEventListeners")
	private EventListeners eventListeners;

	/**
	 * An always up-to-date collection of the allowed locales.
	 */
	@Autowired
	@Qualifier("globalLocaleList")
	private GlobalLocaleList globalLocaleList;

	@Autowired
	@Qualifier("implementationIdHttpClient")
	private HttpClient implementationIdHttpClient;

	/**
	 * Default empty constructor
	 */
	public AdministrationServiceImpl() {
	}

	/**
	 * @see org.openmrs.api.AdministrationService#setAdministrationDAO(org.openmrs.api.db.AdministrationDAO)
	 */
	@Override
	public void setAdministrationDAO(AdministrationDAO dao) {
		this.dao = dao;
	}

	public void setEventListeners(EventListeners eventListeners) {
		this.eventListeners = eventListeners;
	}

	/**
	 * Static-ish variable used to cache the system variables. This is not static so that every time a
	 * module is loaded or removed the variable is destroyed (along with the administration service) and
	 * recreated the next time it is called
	 */
	protected SortedMap<String, String> systemVariables = null;

	/**
	 * Set of locales which can be used to present messages in the user interface. Created lazily as
	 * needed by {@link #getAllowedLocales()}.
	 */
	private Set<Locale> presentationLocales;

	/**
	 * @see org.openmrs.api.AdministrationService#getSystemVariables()
	 */
	@Override
	@Transactional(readOnly = true)
	public SortedMap<String, String> getSystemVariables() throws APIException {
		if (systemVariables == null) {
			systemVariables = new TreeMap<>();

			// Added the server's fully qualified domain name
			try {
				systemVariables.put("OPENMRS_HOSTNAME", InetAddress.getLocalHost().getCanonicalHostName());
			} catch (UnknownHostException e) {
				systemVariables.put("OPENMRS_HOSTNAME", "Unknown host: " + e.getMessage());
			}
			systemVariables.put("OPENMRS_VERSION", String.valueOf(OpenmrsConstants.OPENMRS_VERSION));
			systemVariables.put("DATABASE_NAME", OpenmrsConstants.DATABASE_NAME);
			systemVariables.put("DATABASE_BUSINESS_NAME", OpenmrsConstants.DATABASE_BUSINESS_NAME);
			systemVariables.put("OBSCURE_PATIENTS", String.valueOf(OpenmrsConstants.OBSCURE_PATIENTS));
			systemVariables.put("OBSCURE_PATIENTS_FAMILY_NAME", OpenmrsConstants.OBSCURE_PATIENTS_FAMILY_NAME);
			systemVariables.put("OBSCURE_PATIENTS_GIVEN_NAME", OpenmrsConstants.OBSCURE_PATIENTS_GIVEN_NAME);
			systemVariables.put("OBSCURE_PATIENTS_MIDDLE_NAME", OpenmrsConstants.OBSCURE_PATIENTS_MIDDLE_NAME);
			systemVariables.put("MODULE_REPOSITORY_PATH", ModuleUtil.getModuleRepository().getAbsolutePath());
			systemVariables.put("OPERATING_SYSTEM_KEY", String.valueOf(OpenmrsConstants.OPERATING_SYSTEM_KEY));
			systemVariables.put("OPERATING_SYSTEM", String.valueOf(OpenmrsConstants.OPERATING_SYSTEM));
		}

		return systemVariables;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalProperty(java.lang.String)
	 */
	@Override
	// a cache hit needs no transaction, and a miss can read through the caller's session or one opened
	// for the call
	@Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
	public String getGlobalProperty(String propertyName) throws APIException {
		// This method should not have any authorization check
		if (propertyName == null) {
			return null;
		}

		GlobalPropertyCache.Entry gp = globalPropertyCache.get(propertyName);
		checkCanView(gp, propertyName);
		return gp.getValue();
	}

	private void checkCanView(GlobalPropertyCache.Entry gp, String propertyName) {
		if (gp.getViewPrivilege() != null && !Context.hasPrivilege(gp.getViewPrivilege(), false)) {
			throw new APIException("GlobalProperty.error.privilege.required.view",
			        new Object[] { gp.getViewPrivilege(), propertyName });
		}
	}

	private boolean canViewGlobalProperty(GlobalProperty property) {
		if (property.getViewPrivilege() == null) {
			return true;
		}

		return Context.hasPrivilege(property.getViewPrivilege().getPrivilege(), false);
	}

	private boolean canDeleteGlobalProperty(GlobalProperty property) {
		if (property.getDeletePrivilege() == null) {
			return true;
		}

		return Context.hasPrivilege(property.getDeletePrivilege().getPrivilege(), false);
	}

	private boolean canEditGlobalProperty(GlobalProperty property) {
		if (property.getEditPrivilege() == null) {
			return true;
		}

		return Context.hasPrivilege(property.getEditPrivilege().getPrivilege(), false);
	}

	private List<GlobalProperty> filterGlobalPropertiesByViewPrivilege(List<GlobalProperty> properties) {
		if (properties != null) {
			for (Iterator<GlobalProperty> iterator = properties.iterator(); iterator.hasNext();) {
				GlobalProperty property = iterator.next();
				Privilege vp = property.getViewPrivilege();
				if (vp != null && !Context.hasPrivilege(vp.getPrivilege(), false)) {
					iterator.remove();
				}
			}
		}
		return properties;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalProperty(java.lang.String, java.lang.String)
	 */
	@Override
	@Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
	public String getGlobalProperty(String propertyName, String defaultValue) throws APIException {
		String s = Context.getAdministrationService().getGlobalProperty(propertyName);
		if (s == null) {
			return defaultValue;
		}
		return s;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertyObject(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public GlobalProperty getGlobalPropertyObject(String propertyName) {
		GlobalProperty gp = dao.getGlobalPropertyObject(propertyName);
		if (gp != null) {
			if (canViewGlobalProperty(gp)) {
				return gp;
			} else {
				throw new APIException("GlobalProperty.error.privilege.required.view",
				        new Object[] { gp.getViewPrivilege().getPrivilege(), propertyName });
			}
		} else {
			return null;
		}
	}

	/**
	 * @see org.openmrs.api.AdministrationService#setGlobalProperty(java.lang.String, java.lang.String)
	 */
	@Override
	public void setGlobalProperty(String propertyName, String propertyValue) throws APIException {
		GlobalProperty gp = Context.getAdministrationService().getGlobalPropertyObject(propertyName);
		if (gp == null) {
			gp = new GlobalProperty();
			gp.setProperty(propertyName);
		}
		gp.setPropertyValue(propertyValue);
		Context.getAdministrationService().saveGlobalProperty(gp);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#updateGlobalProperty(java.lang.String,
	 *      java.lang.String)
	 */
	@Override
	public void updateGlobalProperty(String propertyName, String propertyValue) throws IllegalStateException {
		GlobalProperty gp = Context.getAdministrationService().getGlobalPropertyObject(propertyName);
		if (gp == null) {
			throw new IllegalStateException("Global property with the given propertyName does not exist" + propertyName);
		}

		if (!canEditGlobalProperty(gp)) {
			throw new APIException("GlobalProperty.error.privilege.required.edit",
			        new Object[] { gp.getEditPrivilege().getPrivilege(), propertyName });
		}

		gp.setPropertyValue(propertyValue);
		validateSerializerTypeConfiguration(gp);
		dao.saveGlobalProperty(gp);
		globalPropertyCache.evict(propertyName);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getAllGlobalProperties()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<GlobalProperty> getAllGlobalProperties() throws APIException {
		return filterGlobalPropertiesByViewPrivilege(dao.getAllGlobalProperties());
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertiesByPrefix(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<GlobalProperty> getGlobalPropertiesByPrefix(String prefix) {
		return filterGlobalPropertiesByViewPrivilege(dao.getGlobalPropertiesByPrefix(prefix));
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertiesBySuffix(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<GlobalProperty> getGlobalPropertiesBySuffix(String suffix) {
		return filterGlobalPropertiesByViewPrivilege(dao.getGlobalPropertiesBySuffix(suffix));
	}

	/**
	 * @see org.openmrs.api.AdministrationService#purgeGlobalProperty(org.openmrs.GlobalProperty)
	 */
	@Override
	public void purgeGlobalProperty(GlobalProperty globalProperty) throws APIException {
		if (!canDeleteGlobalProperty(globalProperty)) {
			throw new APIException("GlobalProperty.error.privilege.required.purge",
			        new Object[] { globalProperty.getDeletePrivilege().getPrivilege(), globalProperty.getProperty() });
		}

		notifyGlobalPropertyDelete(globalProperty.getProperty());
		dao.deleteGlobalProperty(globalProperty);
		globalPropertyCache.evict(globalProperty.getProperty());
	}

	/**
	 * @see org.openmrs.api.AdministrationService#saveGlobalProperties(java.util.List)
	 */
	@Override
	@CacheEvict(value = "userSearchLocales", allEntries = true)
	public List<GlobalProperty> saveGlobalProperties(List<GlobalProperty> props) throws APIException {
		log.debug("saving a list of global properties");

		// add all of the new properties
		for (GlobalProperty prop : props) {
			if (prop.getProperty() != null && prop.getProperty().length() > 0) {
				Context.getAdministrationService().saveGlobalProperty(prop);
			}
		}

		return props;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#saveGlobalProperty(org.openmrs.GlobalProperty)
	 */
	@Override
	@CacheEvict(value = "userSearchLocales", allEntries = true)
	public GlobalProperty saveGlobalProperty(GlobalProperty gp) throws APIException {

		if (!canEditGlobalProperty(gp)) {
			throw new APIException("GlobalProperty.error.privilege.required.edit",
			        new Object[] { gp.getEditPrivilege().getPrivilege(), gp.getProperty() });
		}

		// only try to save it if the global property has a key
		if (gp.getProperty() != null && gp.getProperty().length() > 0) {
			if (gp.getProperty().equals(OpenmrsConstants.GLOBAL_PROPERTY_LOCALE_ALLOWED_LIST)) {
				if (gp.getPropertyValue() != null) {
					List<Locale> localeList = new ArrayList<>();

					for (String localeString : gp.getPropertyValue().split(",")) {
						localeList.add(LocaleUtility.fromSpecification(localeString.trim()));
					}
					if (!localeList.contains(LocaleUtility.getDefaultLocale())) {
						gp.setPropertyValue(StringUtils.join(getAllowedLocales(), ", "));
						throw new APIException(Context.getMessageSourceService().getMessage(
						    "general.locale.localeListNotIncludingDefaultLocale",
						    new Object[] { LocaleUtility.getDefaultLocale() }, null));
					}
				}
			} else if (gp.getProperty().equals(OpenmrsConstants.GLOBAL_PROPERTY_DEFAULT_LOCALE)
			        && gp.getPropertyValue() != null) {

				List<Locale> localeList = getAllowedLocales();

				if (!localeList.contains(LocaleUtility.fromSpecification(gp.getPropertyValue().trim()))) {
					String value = gp.getPropertyValue();
					gp.setPropertyValue(LocaleUtility.getDefaultLocale().toString());
					throw new APIException((Context.getMessageSourceService()
					        .getMessage("general.locale.defaultNotInAllowedLocalesList", new Object[] { value }, null)));
				}
			}

			CustomDatatypeUtil.saveIfDirty(gp);
			validateSerializerTypeConfiguration(gp);
			dao.saveGlobalProperty(gp);
			globalPropertyCache.evict(gp.getProperty());
			notifyGlobalPropertyChange(gp);
			return gp;
		}

		return gp;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#executeSQL(java.lang.String, boolean)
	 */
	@Override
	public List<List<Object>> executeSQL(String sql, boolean selectOnly) throws APIException {
		if (sql == null || "".equals(sql.trim())) {
			return null;
		}

		return dao.executeSQL(sql, selectOnly);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#addGlobalPropertyListener(GlobalPropertyListener)
	 */
	@Override
	public void addGlobalPropertyListener(GlobalPropertyListener listener) {
		eventListeners.getGlobalPropertyListeners().add(listener);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#removeGlobalPropertyListener(GlobalPropertyListener)
	 */
	@Override
	public void removeGlobalPropertyListener(GlobalPropertyListener listener) {
		eventListeners.getGlobalPropertyListeners().remove(listener);
	}

	/**
	 * Calls global property listeners registered for this create/change
	 *
	 * @param gp
	 */
	private void notifyGlobalPropertyChange(GlobalProperty gp) {
		for (GlobalPropertyListener listener : eventListeners.getGlobalPropertyListeners()) {
			if (listener.supportsPropertyName(gp.getProperty())) {
				listener.globalPropertyChanged(gp);
			}
		}
	}

	/**
	 * Calls global property listeners registered for this delete
	 *
	 * @param propertyName
	 */
	private void notifyGlobalPropertyDelete(String propertyName) {
		for (GlobalPropertyListener listener : eventListeners.getGlobalPropertyListeners()) {
			if (listener.supportsPropertyName(propertyName)) {
				listener.globalPropertyDeleted(propertyName);
			}
		}
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getImplementationId()
	 */
	@Override
	@Transactional(readOnly = true)
	public ImplementationId getImplementationId() throws APIException {
		String property = Context.getAdministrationService()
		        .getGlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_IMPLEMENTATION_ID);

		// fail early if no gp has been defined yet
		if (property == null) {
			return null;
		}

		try {
			return Context.getSerializationService().getDefaultSerializer().deserialize(property, ImplementationId.class);
		} catch (Exception e) {
			log.debug("Error while getting implementation id", e);
		}

		return null;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#setImplementationId(org.openmrs.ImplementationId)
	 */
	@Override
	public void setImplementationId(ImplementationId implementationId) throws APIException {

		if (implementationId == null) {
			return;
		}

		// check the validity of this implementation id with the server
		String description = implementationId.getDescription();
		try {
			// check that source id is valid
			description = checkImplementationIdValidity(implementationId.getImplementationId(), description,
			    implementationId.getPassphrase());

			// save the server's description back to this concept source object
			implementationId.setDescription(description);

			boolean foundMatchingSource = false;
			// loop over the concept sources to make sure one exists for this hl7Code/implementationId
			List<ConceptSource> sources = Context.getConceptService().getAllConceptSources(false);
			if (sources != null) {
				for (ConceptSource source : sources) {
					if (implementationId.getImplementationId().equals(source.getHl7Code())) {
						foundMatchingSource = true;
					}
				}
			}

			// if no ConceptSource currently exists with this implementationId, save this implId
			// as a new ConceptSource
			if (!foundMatchingSource) {
				ConceptSource newConceptSource = new ConceptSource();
				newConceptSource.setName(implementationId.getName());
				newConceptSource.setDescription(implementationId.getDescription());
				newConceptSource.setHl7Code(implementationId.getImplementationId());
				if (Context.getAuthenticatedUser() == null) {
					// (hackish)
					newConceptSource.setCreator(new User(1)); // fake the user because no one is logged in
				}
				Context.getConceptService().saveConceptSource(newConceptSource);
			}

			// serialize and save the ImplementationId to the global properties table
			String value = Context.getSerializationService().getDefaultSerializer().serialize(implementationId);
			Context.getAdministrationService()
			        .saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_IMPLEMENTATION_ID, value));
		} catch (APIException e) {
			throw e;
		} catch (Exception e) {
			// pass any other exceptions on up the train
			throw new APIException(e);
		} finally {
			// save an empty concept source to the database when something fails?
		}
	}

	/**
	 * Checks the remote server for this exact implementation id. Returns the description if 1) there is
	 * no implementation id or 2) there is a implementation id and this passphrase matches it. In the
	 * case of 1), this implementation id and passphrase are saved to the remote server's database
	 *
	 * @param implementationId
	 * @param description
	 * @param passphrase
	 * @return the stored description on the remote server
	 * @throws APIException
	 * @throws UnsupportedEncodingException
	 */
	private String checkImplementationIdValidity(String implementationId, String description, String passphrase)
	        throws APIException {

		if (StringUtils.isEmpty(implementationId)) {
			throw new APIException("cannot.be.empty", new Object[] { "implementationid" });
		}
		if (StringUtils.isEmpty(description)) {
			throw new APIException("cannot.be.empty", new Object[] { "description" });
		}
		if (StringUtils.isEmpty(passphrase)) {
			throw new APIException("cannot.be.empty", new Object[] { "passphrase" });
		}

		// set up the data map to post to the openmrs server
		Map<String, String> data = new HashMap<>();
		data.put("implementationId", implementationId);
		data.put("description", description);
		data.put("passphrase", passphrase);

		String response = implementationIdHttpClient.post(data);
		response = response.trim();

		if ("".equals(response)) {
			String ms = Context.getMessageSourceService().getMessage("ImplementationId.connectionError",
			    new String[] { implementationId }, Context.getLocale());
			throw new APIException(ms);
		}

		log.debug("Response: {}", response);

		if (response.startsWith("Success")) {
			response = response.replace("Success", "");
			return response.trim();
		}

		String ms = Context.getMessageSourceService().getMessage("ImplementationId.invalidIdorPassphrase",
		    new String[] { description }, Context.getLocale());
		throw new APIException(ms);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getAllowedLocales()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<Locale> getAllowedLocales() {
		// lazy-load the global locale list and initialize with current global property value
		if (globalLocaleList == null) {
			globalLocaleList = new GlobalLocaleList();
			Context.getAdministrationService().addGlobalPropertyListener(globalLocaleList);
		}

		Set<Locale> allowedLocales = globalLocaleList.getAllowedLocales();

		// update the GlobalLocaleList.allowedLocales by faking a global property change
		if (allowedLocales == null) {
			// use a default language of "english" if they have cleared this GP for some reason
			String currentPropertyValue = Context.getAdministrationService().getGlobalProperty(
			    OpenmrsConstants.GLOBAL_PROPERTY_LOCALE_ALLOWED_LIST, LocaleUtility.getDefaultLocale().toString());
			GlobalProperty allowedLocalesProperty = new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_LOCALE_ALLOWED_LIST,
			        currentPropertyValue);
			globalLocaleList.globalPropertyChanged(allowedLocalesProperty);
			allowedLocales = globalLocaleList.getAllowedLocales();
		}

		// allowedLocales is guaranteed to not be null at this point
		return new ArrayList<>(allowedLocales);
	}

	/**
	 * Used by spring to set the GlobalLocaleList on this implementation
	 *
	 * @param gll the GlobalLocaleList object that is registered to the GlobalPropertyListeners as well
	 */
	public void setGlobalLocaleList(GlobalLocaleList gll) {
		globalLocaleList = gll;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getPresentationLocales()
	 */
	@Override
	@Transactional(readOnly = true)
	public Set<Locale> getPresentationLocales() {
		if (presentationLocales == null) {
			presentationLocales = new LinkedHashSet<>();
			Collection<Locale> messageLocales = Context.getMessageSourceService().getLocales();
			List<Locale> allowedLocales = getAllowedLocales();

			for (Locale locale : allowedLocales) {
				// if no country is specified all countries with this language will be added
				if (StringUtils.isEmpty(locale.getCountry())) {
					List<Locale> localsWithSameLanguage = new ArrayList<>();
					for (Locale possibleLocale : messageLocales) {
						if (locale.getLanguage().equals(possibleLocale.getLanguage())
						        && !StringUtils.isEmpty(possibleLocale.getCountry())) {
							localsWithSameLanguage.add(possibleLocale);
						}
					}

					// if there are country locales we add those only
					if (!localsWithSameLanguage.isEmpty()) {
						presentationLocales.addAll(localsWithSameLanguage);
					} else {
						// if there are no country locales we add possibleLocale which has country as ""
						// e.g: if 'es' locale has no country based entries es_CL etc. we show default 'es'
						if (messageLocales.contains(locale)) {
							presentationLocales.add(locale);
						}
					}
				} else {
					// if locales list contains exact <language,country> pair add it
					if (messageLocales.contains(locale)) {
						presentationLocales.add(locale);
					} else {
						// if no such entry add possibleLocale with country ""
						// e.g: we specify es_CL but it is not in list so we add es locale here
						for (Locale possibleLocale : messageLocales) {
							if (locale.getLanguage().equals(possibleLocale.getLanguage())
							        && StringUtils.isEmpty(possibleLocale.getCountry())) {
								presentationLocales.add(possibleLocale);
							}
						}
					}
				}
			}
		}
		return presentationLocales;
	}

	/**
	 * @see org.openmrs.api.GlobalPropertyListener#globalPropertyChanged(org.openmrs.GlobalProperty)
	 */
	@Override
	public void globalPropertyChanged(GlobalProperty newValue) {
		if (newValue.getProperty().equals(OpenmrsConstants.GLOBAL_PROPERTY_LOCALE_ALLOWED_LIST)) {
			// reset the calculated locale values
			presentationLocales = null;
		}
	}

	/**
	 * @see org.openmrs.api.GlobalPropertyListener#globalPropertyDeleted(java.lang.String)
	 */
	@Override
	public void globalPropertyDeleted(String propertyName) {
		// TODO Auto-generated method stub

	}

	/**
	 * @see org.openmrs.api.GlobalPropertyListener#supportsPropertyName(java.lang.String)
	 */
	@Override
	public boolean supportsPropertyName(String propertyName) {
		return propertyName.equals(OpenmrsConstants.GLOBAL_PROPERTY_LOCALE_ALLOWED_LIST);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertyByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public GlobalProperty getGlobalPropertyByUuid(String uuid) {
		GlobalProperty gp = dao.getGlobalPropertyByUuid(uuid);
		if (gp == null) {
			return null;
		} else if (canViewGlobalProperty(gp)) {
			return gp;
		} else {
			throw new APIException("GlobalProperty.error.privilege.required.view",
			        new Object[] { gp.getViewPrivilege().getPrivilege(), gp.getProperty() });
		}
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getGlobalPropertyValue(java.lang.String,
	 *      java.lang.Object)
	 */
	@Override
	@SuppressWarnings("unchecked")
	@Transactional(propagation = Propagation.SUPPORTS, readOnly = true)
	public <T> T getGlobalPropertyValue(String propertyName, T defaultValue) throws APIException {
		if (defaultValue == null) {
			throw new IllegalArgumentException("The defaultValue argument cannot be null");
		}

		String propVal = Context.getAdministrationService().getGlobalProperty(propertyName);
		if (StringUtils.isEmpty(propVal)) {
			return defaultValue;
		}

		try {
			return (T) defaultValue.getClass().getDeclaredConstructor(String.class).newInstance(propVal);
		} catch (InstantiationException e) {
			throw new APIException("is.not.able.instantiated", new Object[] { defaultValue.getClass().getName(), propVal },
			        e);
		} catch (NoSuchMethodException e) {
			throw new APIException("does.not.have.string.constructor", new Object[] { defaultValue.getClass().getName() },
			        e);
		} catch (Exception e) {
			log.error("Unable to turn value '" + propVal + "' into type " + defaultValue.getClass().getName(), e);
			return defaultValue;
		}
	}

	/**
	 * @see org.openmrs.api.AdministrationService#getSystemInformation()
	 */
	@Override
	@Transactional(readOnly = true)
	public Map<String, Map<String, String>> getSystemInformation() throws APIException {
		Map<String, Map<String, String>> systemInfoMap = new LinkedHashMap<>();

		systemInfoMap.put("SystemInfo.title.openmrsInformation", new LinkedHashMap<String, String>() {

			private static final long serialVersionUID = 1L;

			{
				put("SystemInfo.OpenMRSInstallation.systemDate",
				    new SimpleDateFormat("yyyy-MM-dd").format(Calendar.getInstance().getTime()));
				put("SystemInfo.OpenMRSInstallation.systemTime",
				    new SimpleDateFormat("HH:mm:ss").format(Calendar.getInstance().getTime()));
				put("SystemInfo.OpenMRSInstallation.openmrsVersion", OpenmrsConstants.OPENMRS_VERSION);
				try {
					put("SystemInfo.hostname", InetAddress.getLocalHost().getCanonicalHostName());
				} catch (UnknownHostException e) {
					put("SystemInfo.hostname", "Unknown host: " + e.getMessage());
				}
			}
		});

		systemInfoMap.put("SystemInfo.title.javaRuntimeEnvironmentInformation", new LinkedHashMap<String, String>() {

			Properties properties = System.getProperties();

			private static final long serialVersionUID = 1L;

			{
				put("SystemInfo.JavaRuntimeEnv.operatingSystem", properties.getProperty("os.name"));
				put("SystemInfo.JavaRuntimeEnv.operatingSystemArch", properties.getProperty("os.arch"));
				put("SystemInfo.JavaRuntimeEnv.operatingSystemVersion", properties.getProperty("os.version"));
				put("SystemInfo.JavaRuntimeEnv.javaVersion", properties.getProperty("java.version"));
				put("SystemInfo.JavaRuntimeEnv.javaVendor", properties.getProperty("java.vendor"));
				put("SystemInfo.JavaRuntimeEnv.jvmVersion", properties.getProperty("java.vm.version"));
				put("SystemInfo.JavaRuntimeEnv.jvmVendor", properties.getProperty("java.vm.vendor"));
				put("SystemInfo.JavaRuntimeEnv.javaRuntimeName", properties.getProperty("java.runtime.name"));
				put("SystemInfo.JavaRuntimeEnv.javaRuntimeVersion", properties.getProperty("java.runtime.version"));
				put("SystemInfo.JavaRuntimeEnv.userName", properties.getProperty("user.name"));
				put("SystemInfo.JavaRuntimeEnv.systemLanguage", properties.getProperty("user.language"));
				put("SystemInfo.JavaRuntimeEnv.systemTimezone", properties.getProperty("user.timezone"));
				put("SystemInfo.JavaRuntimeEnv.fileSystemEncoding", properties.getProperty("sun.jnu.encoding"));
				put("SystemInfo.JavaRuntimeEnv.userDirectory", properties.getProperty("user.dir"));
				put("SystemInfo.JavaRuntimeEnv.tempDirectory", properties.getProperty("java.io.tmpdir"));
			}
		});

		systemInfoMap.put("SystemInfo.title.memoryInformation", new LinkedHashMap<String, String>() {

			private static final long serialVersionUID = 1L;

			Runtime runtime = Runtime.getRuntime();

			{
				put("SystemInfo.Memory.totalMemory", convertToMegaBytes(runtime.totalMemory()));
				put("SystemInfo.Memory.freeMemory", convertToMegaBytes(runtime.freeMemory()));
				put("SystemInfo.Memory.maximumHeapSize", convertToMegaBytes(runtime.maxMemory()));

			}
		});

		systemInfoMap.put("SystemInfo.title.dataBaseInformation", new LinkedHashMap<String, String>() {

			Properties properties = Context.getRuntimeProperties();

			private static final long serialVersionUID = 1L;

			{
				put("SystemInfo.Database.name", OpenmrsConstants.DATABASE_NAME);
				put("SystemInfo.Database.connectionURL", properties.getProperty("connection.url"));
				put("SystemInfo.Database.userName", properties.getProperty("connection.username"));
				put("SystemInfo.Database.driver", properties.getProperty("hibernate.connection.driver_class"));
				put("SystemInfo.Database.dialect", properties.getProperty("hibernate.dialect"));

			}
		});

		systemInfoMap.put("SystemInfo.title.moduleInformation", new LinkedHashMap<String, String>() {

			private static final long serialVersionUID = 1L;

			{
				put("SystemInfo.Module.repositoryPath", ModuleUtil.getModuleRepository().getAbsolutePath());
				Collection<Module> loadedModules = ModuleFactory.getLoadedModules();
				for (Module module : loadedModules) {
					String moduleInfo = module.getVersion() + " "
					        + (module.isStarted() ? "" : Context.getMessageSourceService().getMessage("Module.notStarted"));
					put(module.getName(), moduleInfo);
				}
			}
		});

		return systemInfoMap;
	}

	/**
	 * @param bytes to be converted into mega bytes
	 * @return memory in mega bytes
	 */
	private String convertToMegaBytes(long bytes) {
		final int ONE_KILO_BYTE = 1024;
		return String.valueOf(bytes / ONE_KILO_BYTE / ONE_KILO_BYTE) + " MB";
	}

	/**
	 * @see org.openmrs.api.AdministrationService#purgeGlobalProperties(java.util.List)
	 */
	@Override
	public void purgeGlobalProperties(List<GlobalProperty> globalProperties) throws APIException {
		for (GlobalProperty globalProperty : globalProperties) {
			Context.getAdministrationService().purgeGlobalProperty(globalProperty);
		}
	}

	/**
	 * @see AdministrationService#getMaximumPropertyLength(Class, String)
	 */
	@Override
	@Transactional(readOnly = true)
	public long getMaximumPropertyLength(Class<? extends OpenmrsObject> aClass, String fieldName) {
		return dao.getMaximumPropertyLength(aClass, fieldName);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#validate(java.lang.Object, Errors)
	 */
	@Override
	@Transactional(readOnly = true)
	public void validate(Object object, Errors errors) throws APIException {
		if (object == null) {
			throw new APIException("error.null", (Object[]) null);
		}

		dao.validate(object, errors);
	}

	@Override
	@Cacheable(value = "userSearchLocales")
	public List<Locale> getSearchLocales(Locale currentLocale, User user) throws APIException {
		Set<Locale> locales = new LinkedHashSet<>();
		locales.add(currentLocale); //the currently used full locale
		locales.add(new Locale(currentLocale.getLanguage()));

		if (user != null) {
			List<Locale> proficientLocales = user.getProficientLocales();
			if (proficientLocales != null) {
				locales.addAll(proficientLocales);
			}
		}

		//limit locales to only allowed locales
		List<Locale> allowedLocales = Context.getAdministrationService().getAllowedLocales();
		if (allowedLocales != null) {
			Set<Locale> retainLocales = new HashSet<>();

			for (Locale allowedLocale : allowedLocales) {
				retainLocales.add(allowedLocale);
				retainLocales.add(new Locale(allowedLocale.getLanguage()));
			}

			locales.retainAll(retainLocales);
		}

		return new ArrayList<>(locales);
	}

	/**
	 * @see AdministrationService#getSearchLocales()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<Locale> getSearchLocales() {
		//call it via interface, so cache interceptor is invoked
		return Context.getAdministrationService().getSearchLocales(Context.getLocale(), Context.getAuthenticatedUser());
	}

	@Override
	public void setImplementationIdHttpClient(HttpClient implementationIdHttpClient) {
		this.implementationIdHttpClient = implementationIdHttpClient;
	}

	/**
	 * @see org.openmrs.api.AdministrationService#isDatabaseStringComparisonCaseSensitive()
	 */
	@Override
	public boolean isDatabaseStringComparisonCaseSensitive() {
		return dao.isDatabaseStringComparisonCaseSensitive();
	}

	/**
	 * @see org.openmrs.api.AdministrationService#updatePostgresSequence()
	 */
	@Override
	public void updatePostgresSequence() {
		dao.updatePostgresSequence();
	}

	/**
	 * Package prefix of a module that does not declare its own package; see
	 * {@link #filterSerializerTypeEntries(String, String, Map)}.
	 */
	private static final String MODULE_PACKAGE_PREFIX = "org.openmrs.module.";

	@Override
	public List<String> getSerializerWhitelistTypes() {
		List<String> whitelistTypes = new ArrayList<>();
		List<Class<?>> hierarchyTypes = getSerializerDefaultWhitelistHierarchyTypes();
		for (Class<?> hierarchyType : hierarchyTypes) {
			whitelistTypes.add(GP_SERIALIZER_WHITELIST_HIERARCHY_TYPES_PREFIX + hierarchyType.getName());
		}

		Map<String, String> loadedModulePackages = getLoadedModulePackages();

		List<GlobalProperty> gpTypes = getGlobalPropertiesBySuffix(
		    AdministrationService.GP_SUFFIX_SERIALIZER_WHITELIST_TYPES);
		for (GlobalProperty gpType : gpTypes) {
			SerializerTypeFilterResult result = filterSerializerTypeEntries(gpType.getProperty(), gpType.getPropertyValue(),
			    loadedModulePackages, AdministrationServiceImpl::moduleProvidesClass);
			if (result.getIgnoreReason() != null) {
				logIgnoredSerializerTypeConfiguration(sanitizeForLog(gpType.getProperty()),
				    "Ignoring serializer type configuration property '{}' because {}", sanitizeForLog(gpType.getProperty()),
				    result.getIgnoreReason());
			}
			for (Map.Entry<String, String> rejected : result.getRejectedEntries().entrySet()) {
				logIgnoredSerializerTypeConfiguration(
				    sanitizeForLog(gpType.getProperty()) + " | " + sanitizeForLog(rejected.getKey()),
				    "Ignoring entry '{}' of serializer type configuration property '{}' because {}",
				    sanitizeForLog(rejected.getKey()), sanitizeForLog(gpType.getProperty()), rejected.getValue());
			}
			if (!result.getAcceptedEntries().isEmpty()
			        || (result.getIgnoreReason() == null && !result.getRejectedEntries().isEmpty())) {
				log.debug("Serializer type configuration property '{}' contributed {} entries; {} entries ignored",
				    sanitizeForLog(gpType.getProperty()), result.getAcceptedEntries().size(),
				    result.getRejectedEntries().size());
			}
			whitelistTypes.addAll(result.getAcceptedEntries());
		}

		return whitelistTypes;
	}

	private static Map<String, String> getLoadedModulePackages() {
		Map<String, String> loadedModulePackages = new HashMap<>();
		for (Module module : ModuleFactory.getLoadedModules()) {
			loadedModulePackages.put(module.getModuleId(), module.getPackageName());
		}
		return loadedModulePackages;
	}

	/** Bound on remembered warning-once problems; cleared when full so reporting resumes. */
	private static final int SERIALIZER_TYPE_PROBLEMS_REMEMBERED_LIMIT = 100;

	/** Problems already reported, so a stored problem logs once at WARN and then at DEBUG. */
	private static final Set<String> reportedSerializerTypeConfigurationProblems = ConcurrentHashMap.newKeySet();

	/**
	 * Logs a serializer type configuration problem at WARN the first time it is seen and at DEBUG
	 * afterwards, so a stored value does not repeat on every rebuild of the list. Arguments must be
	 * sanitized.
	 */
	private static void logIgnoredSerializerTypeConfiguration(String deduplicationKey, String message, Object... args) {
		if (reportedSerializerTypeConfigurationProblems.contains(deduplicationKey)) {
			log.debug(message + " (reported previously)", args);
			return;
		}
		if (reportedSerializerTypeConfigurationProblems.size() >= SERIALIZER_TYPE_PROBLEMS_REMEMBERED_LIMIT) {
			reportedSerializerTypeConfigurationProblems.clear();
		}
		reportedSerializerTypeConfigurationProblems.add(deduplicationKey);
		log.warn(message, args);
	}

	/** Forgets which problems have been reported; used by tests that count the reported lines. */
	static void resetSerializerTypeConfigurationProblemReporting() {
		reportedSerializerTypeConfigurationProblems.clear();
	}

	/**
	 * Returns the part of the property name before
	 * {@link AdministrationService#GP_SUFFIX_SERIALIZER_WHITELIST_TYPES}, or null when the name does
	 * not end with that suffix.
	 */
	static String serializerTypePropertyPrefix(String propertyName) {
		if (propertyName == null || !propertyName.endsWith(AdministrationService.GP_SUFFIX_SERIALIZER_WHITELIST_TYPES)) {
			return null;
		}
		return propertyName.substring(0,
		    propertyName.length() - AdministrationService.GP_SUFFIX_SERIALIZER_WHITELIST_TYPES.length());
	}

	/**
	 * Applies the module scoping rules to one serializer type configuration property: it is honoured
	 * only when the part of its name before
	 * {@link AdministrationService#GP_SUFFIX_SERIALIZER_WHITELIST_TYPES} is exactly the id of a loaded
	 * module (started or not), and only entries naming types inside that module's package are accepted.
	 * Rejected entries never reach the deserializer, and no class named by a rejected entry is
	 * resolved.
	 *
	 * @param propertyName the property name, may be null
	 * @param propertyValue the property value, may be null
	 * @param loadedModulePackages the loaded module ids mapped to their declared package names, may be
	 *            null
	 * @return the accepted entries and, per rejected entry, the reason it was rejected
	 */
	static SerializerTypeFilterResult filterSerializerTypeEntries(String propertyName, String propertyValue,
	        Map<String, String> loadedModulePackages) {
		return filterSerializerTypeEntries(propertyName, propertyValue, loadedModulePackages,
		    (moduleId, className) -> false);
	}

	/**
	 * Applies the module scoping rules to one serializer type configuration property, consulting
	 * {@code moduleProvidesClass} to decide whether the owning module ships a class named outside its
	 * declared package. See {@link #serializerTypeEntryProblem(String, String, Predicate)} for how a
	 * single entry is judged.
	 *
	 * @param moduleProvidesClass (module id, binary class name) -&gt; whether the module provides that
	 *            class; it must locate the class without loading or initialising it
	 */
	static SerializerTypeFilterResult filterSerializerTypeEntries(String propertyName, String propertyValue,
	        Map<String, String> loadedModulePackages, BiPredicate<String, String> moduleProvidesClass) {
		SerializerTypeFilterResult result = new SerializerTypeFilterResult();
		String prefix = serializerTypePropertyPrefix(propertyName);
		if (prefix == null) {
			result.setIgnoreReason("the name does not carry the expected suffix");
			return result;
		}
		if (prefix.isEmpty()) {
			result.setIgnoreReason("the name has no module id before the suffix");
			return result;
		}
		if (loadedModulePackages == null || !loadedModulePackages.containsKey(prefix)) {
			result.setIgnoreReason("no loaded module has this id");
			return result;
		}
		if (propertyValue == null) {
			return result;
		}

		String modulePackage = resolveModulePackage(prefix, loadedModulePackages);
		Predicate<String> providedByThisModule = className -> moduleProvidesClass.test(prefix, className);
		String[] entries = propertyValue.split(",");
		for (String entry : entries) {
			String trimmed = entry.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			String reason = serializerTypeEntryProblem(modulePackage, trimmed, providedByThisModule);
			if (reason == null) {
				result.getAcceptedEntries().add(trimmed);
			} else {
				result.getRejectedEntries().put(trimmed, reason);
			}
		}
		return result;
	}

	/**
	 * Returns null when the entry is an acceptable type entry for the module that owns the property: an
	 * exact class name or wildcard inside the module's declared package. Otherwise a short reason.
	 *
	 * @param modulePackage the package declared by the module that owns the property, may be null
	 * @param entry the trimmed, non-blank entry, not null
	 */
	static String serializerTypeEntryProblem(String modulePackage, String entry) {
		return serializerTypeEntryProblem(modulePackage, entry, className -> false);
	}

	/**
	 * Returns null when the entry is an acceptable type entry for the module that owns the property,
	 * otherwise a short reason. An entry is accepted only when it names <em>one concrete class</em>
	 * that is either inside the module's declared package or reported by {@code moduleProvidesClass} as
	 * a class the owning module actually ships. The provenance path lets a module whitelist a type it
	 * keeps outside its declared package - a legacy {@code org.openmrs.*} class retained for backwards
	 * compatibility, or a type from a companion module it imports.
	 * <p>
	 * Some forms are always refused, regardless of ownership: wildcards and patterns (an entry is a
	 * single class name, never a pattern), {@code hierarchyOf:} entries, and any class under a platform
	 * or framework package ({@link #isForbiddenSerializerPackage(String)}) - a module ships its own
	 * dependencies, so a type from a bundled third-party library is not treated as module-owned.
	 *
	 * @param modulePackage the package declared by the module that owns the property, may be null
	 * @param entry the trimmed, non-blank entry, not null
	 * @param moduleProvidesClass binary class name -&gt; whether the owning module provides that class;
	 *            it must locate the class without loading or initialising it
	 */
	static String serializerTypeEntryProblem(String modulePackage, String entry, Predicate<String> moduleProvidesClass) {
		if (modulePackage == null || modulePackage.isEmpty()) {
			return "no owning module";
		}
		for (int i = 0; i < entry.length(); i++) {
			if (Character.isWhitespace(entry.charAt(i)) || Character.isISOControl(entry.charAt(i))) {
				return "contains whitespace or control characters";
			}
		}
		if (entry.regionMatches(true, 0, AdministrationService.GP_SERIALIZER_WHITELIST_HIERARCHY_TYPES_PREFIX, 0,
		    AdministrationService.GP_SERIALIZER_WHITELIST_HIERARCHY_TYPES_PREFIX.length())) {
			return "hierarchy entries are not accepted";
		}
		if (entry.indexOf('*') >= 0 || entry.indexOf('{') >= 0 || entry.indexOf('}') >= 0 || entry.indexOf('?') >= 0) {
			return "wildcards and patterns are not allowed";
		}
		// Refused even when the owning module bundles the class: a type under a platform or framework
		// package is not treated as module-owned, so this check overrides the ownership check below.
		if (isForbiddenSerializerPackage(entry)) {
			return "names a platform or framework type";
		}
		if (entry.startsWith(".") || entry.endsWith(".") || entry.contains("..")) {
			return "not a valid type name";
		}

		String requiredPrefix = modulePackage.endsWith(".") ? modulePackage : modulePackage + ".";
		if (entry.startsWith(requiredPrefix)) {
			return null;
		}
		if (moduleProvidesClass.test(entry)) {
			return null;
		}
		return "outside the owning module's package and not provided by the module";
	}

	/**
	 * Packages whose types are never accepted from a serializer type configuration property, even when
	 * the owning module ships them: the JDK and common third-party libraries that a module may bundle
	 * transitively but does not own - Groovy (whose classes keep the {@code org.codehaus.groovy.} and
	 * {@code groovy.} packages even under the {@code org.apache.groovy} coordinates), c3p0 via
	 * hibernate-c3p0 ({@code com.mchange.}), Javassist, SnakeYAML, and Jackson
	 * ({@code com.fasterxml.}). The module-ownership check in
	 * {@link #serializerTypeEntryProblem(String, String, Predicate)} is the primary rule; this list
	 * keeps those shared libraries out of a module's own contribution.
	 */
	private static final List<String> SERIALIZER_FORBIDDEN_PACKAGE_PREFIXES = List.of("java.", "javax.", "jdk.", "sun.",
	    "com.sun.", "org.springframework.", "org.hibernate.", "org.apache.", "org.codehaus.groovy.", "groovy.",
	    "com.mchange.", "javassist.", "org.yaml.snakeyaml.", "com.fasterxml.");

	/**
	 * @param className the binary class name to test, not null
	 * @return whether the class is under one of {@link #SERIALIZER_FORBIDDEN_PACKAGE_PREFIXES}
	 */
	static boolean isForbiddenSerializerPackage(String className) {
		for (String prefix : SERIALIZER_FORBIDDEN_PACKAGE_PREFIXES) {
			if (className.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}

	private static String resolveModulePackage(String moduleId, Map<String, String> loadedModulePackages) {
		String modulePackage = loadedModulePackages.get(moduleId);
		if (StringUtils.isBlank(modulePackage)) {
			return MODULE_PACKAGE_PREFIX + moduleId;
		}
		return modulePackage;
	}

	/**
	 * Returns whether the given module provides the named class, by locating the class file as a
	 * resource through the module's class loader (which also sees the modules it imports). The class is
	 * only located, never loaded or initialised, so probing a name has no side effects. This is what
	 * lets a module whitelist a type it ships even when the type lives outside the module's declared
	 * package.
	 *
	 * @param moduleId the id of the owning module
	 * @param className the binary class name to probe (dots as package separators, {@code $} for nested
	 *            classes)
	 * @return true if the module, or a module it imports, contains the class file
	 */
	private static boolean moduleProvidesClass(String moduleId, String className) {
		Module module = ModuleFactory.getModuleById(moduleId);
		if (module == null) {
			return false;
		}
		try {
			ModuleClassLoader moduleClassLoader = ModuleFactory.getModuleClassLoader(module);
			if (moduleClassLoader == null) {
				return false;
			}
			return moduleClassLoader.findResource(className.replace('.', '/') + ".class") != null;
		} catch (Exception e) {
			log.debug("Could not probe class '{}' in module '{}'", sanitizeForLog(className), sanitizeForLog(moduleId), e);
			return false;
		}
	}

	/**
	 * Escapes control characters (line breaks literally, every other control character as a question
	 * mark) so that a value taken from stored data cannot forge log lines.
	 *
	 * @param value the value to make safe for logging, may be null
	 * @return the sanitized value
	 */
	static String sanitizeForLog(String value) {
		if (value == null) {
			return null;
		}
		StringBuilder sanitized = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			char current = value.charAt(i);
			if (current == '\n') {
				sanitized.append("\\n");
			} else if (current == '\r') {
				sanitized.append("\\r");
			} else if (current == '\u2028') {
				sanitized.append("\\u2028");
			} else if (current == '\u2029') {
				sanitized.append("\\u2029");
			} else if (Character.isISOControl(current)) {
				sanitized.append('?');
			} else {
				sanitized.append(current);
			}
		}
		return sanitized.toString();
	}

	/**
	 * The outcome of {@link #filterSerializerTypeEntries(String, String, Map)} for one property.
	 */
	static class SerializerTypeFilterResult {

		private final List<String> acceptedEntries = new ArrayList<>();

		private final Map<String, String> rejectedEntries = new LinkedHashMap<>();

		private String ignoreReason;

		public List<String> getAcceptedEntries() {
			return acceptedEntries;
		}

		public Map<String, String> getRejectedEntries() {
			return rejectedEntries;
		}

		public String getIgnoreReason() {
			return ignoreReason;
		}

		void setIgnoreReason(String ignoreReason) {
			this.ignoreReason = ignoreReason;
		}
	}

	/**
	 * Checks the entries of a serializer type configuration property at save time, naming the offending
	 * entries in the thrown {@link APIException}. A module that is not loaded yet is checked against
	 * the conventional package, so configuration shipped ahead of a module install can still be saved.
	 */
	private void validateSerializerTypeConfiguration(GlobalProperty globalProperty) throws APIException {
		String prefix = serializerTypePropertyPrefix(globalProperty.getProperty());
		if (prefix == null || StringUtils.isBlank(globalProperty.getPropertyValue())) {
			return;
		}

		String modulePackage = resolveModulePackage(prefix, getLoadedModulePackages());
		List<String> problems = new ArrayList<>();
		for (String entry : globalProperty.getPropertyValue().split(",")) {
			String trimmed = entry.trim();
			if (trimmed.isEmpty()) {
				continue;
			}
			String reason = serializerTypeEntryProblem(modulePackage, trimmed,
			    className -> moduleProvidesClass(prefix, className));
			if (reason != null) {
				problems.add(sanitizeForLog(trimmed) + " (" + reason + ")");
			}
		}
		if (!problems.isEmpty()) {
			throw new APIException(Context.getMessageSourceService().getMessage("GlobalProperty.error.serializer.type.entry",
			    new Object[] { StringUtils.join(problems, ", "), sanitizeForLog(globalProperty.getProperty()) },
			    Context.getLocale()));
		}
	}

	public static List<Class<?>> getSerializerDefaultWhitelistHierarchyTypes() {
		List<Class<?>> types = Arrays.asList(OpenmrsObject.class, OpenmrsMetadata.class, OpenmrsData.class,
		    CustomDatatype.class, SingleCustomValue.class, CustomValueDescriptor.class, Customizable.class,
		    LayoutTemplate.class, LayoutSupport.class, ComplexData.class, PresentationMessage.class,
		    PersonMergeLogData.class);
		return types;
	}

	@Override
	@SuppressWarnings("unchecked")
	public <T> T getRefByUuid(Class<T> type, String uuid) {
		if (GlobalProperty.class.equals(type)) {
			return (T) getGlobalPropertyByUuid(uuid);
		}
		throw new APIException("Unsupported type for getRefByUuid: " + type != null ? type.getName() : "null");
	}

	@Override
	public List<Class<?>> getRefTypes() {
		return Arrays.asList(GlobalProperty.class);
	}

	/**
	 * @see org.openmrs.api.AdministrationService#isCoreSetupOnVersionChangeNeeded()
	 */
	@Override
	public boolean isCoreSetupOnVersionChangeNeeded() {
		if (!Context.isOptimizedStartup()) {
			return true;
		}

		return OpenmrsConstants.isCoreVersionChanged(getStoredCoreVersion());
	}

	/**
	 * @see org.openmrs.api.AdministrationService#isModuleSetupOnVersionChangeNeeded(String)
	 */
	@Override
	public boolean isModuleSetupOnVersionChangeNeeded(String moduleId) {
		Module module = ModuleFactory.getModuleById(moduleId);
		if (module == null) {
			log.info("{} module is no longer installed, skipping setup", moduleId);
			return false;
		}

		if (isCoreSetupOnVersionChangeNeeded()) {
			return true;
		}

		String stored = getStoredModuleVersion(moduleId);
		String current = module.getVersion();
		if (!Objects.equals(stored, current)) {
			return true;
		} else {
			log.info("{} module did not change, skipping setup", moduleId);
			return false;
		}
	}

	/**
	 * @see org.openmrs.api.AdministrationService#runCoreSetupOnVersionChange()
	 */
	@Override
	@Transactional
	public void runCoreSetupOnVersionChange() throws DatabaseUpdateException {
		if (!ModuleFactory.getLoadedModules().isEmpty()) {
			String prevCoreVersion = getStoredCoreVersion();

			for (Module module : ModuleFactory.getLoadedModules()) {
				String prevModuleVersion = getStoredModuleVersion(module.getModuleId());

				module.getModuleActivator().setupOnVersionChangeBeforeSchemaChanges(prevCoreVersion, prevModuleVersion);
			}
		}

		boolean updatesRequired;
		try {
			updatesRequired = DatabaseUpdater.updatesRequired();
		} catch (Exception e) {
			throw new DatabaseUpdateException("Unable to check if database updates are required", e);
		}

		// this must be the first thing run in case it changes database mappings
		if (updatesRequired) {
			if (!DatabaseUpdater.allowAutoUpdate()) {
				throw new DatabaseUpdateException(
				        "Database updates are required. Call Context.updateDatabase() before .startup() to continue.");
			}
		}

		DatabaseUpdater.executeChangelog();
		globalPropertyCache.clear();

		storeCoreVersion();
	}

	/**
	 * @see org.openmrs.api.AdministrationService#runModuleSetupOnVersionChange(Module)
	 */
	@Override
	@Transactional
	public void runModuleSetupOnVersionChange(Module module) {
		if (module == null) {
			return;
		}

		String moduleId = module.getModuleId();
		String prevCoreVersion = getStoredCoreVersion();
		String prevModuleVersion = getStoredModuleVersion(moduleId);

		ModuleFactory.runLiquibaseForModule(module);
		globalPropertyCache.clear();
		module.getModuleActivator().setupOnVersionChange(prevCoreVersion, prevModuleVersion);

		storeModuleVersion(moduleId, module.getVersion());
	}

	protected String getStoredCoreVersion() {
		return dao.getGlobalProperty("core.version");
	}

	protected String getStoredModuleVersion(String moduleId) {
		return dao.getGlobalProperty("module." + moduleId + ".version");
	}

	protected void storeCoreVersion() {
		String propertyName = "core.version";
		GlobalProperty gp = new GlobalProperty(propertyName, OpenmrsConstants.OPENMRS_VERSION_BUILD,
		        "Saved core version for future restarts");
		dao.saveGlobalProperty(gp);
		globalPropertyCache.evict(propertyName);
	}

	protected void storeModuleVersion(String moduleId, String version) {
		String propertyName = "module." + moduleId + ".version";
		GlobalProperty gp = new GlobalProperty(propertyName, version, "Saved module version for future restarts");
		dao.saveGlobalProperty(gp);
		globalPropertyCache.evict(propertyName);
	}
}
