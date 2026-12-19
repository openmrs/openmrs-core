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

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.GlobalProperty;
import org.openmrs.Person;
import org.openmrs.PersonName;
import org.openmrs.Provider;
import org.openmrs.ProviderAttribute;
import org.openmrs.ProviderAttributeType;
import org.openmrs.ProviderRole;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.customdatatype.datatype.FreeTextDatatype;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.security.access.AccessDeniedException;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * This test class (should) contain tests for all of the ProviderService
 *
 * @see org.openmrs.api.ProviderService
 */
public class ProviderServiceTest extends BaseContextSensitiveTest {

	private static final String PROVIDERS_INITIAL_XML = "org/openmrs/api/include/ProviderServiceTest-initial.xml";

	private static final String PROVIDER_ATTRIBUTE_TYPES_XML = "org/openmrs/api/include/ProviderServiceTest-providerAttributes.xml";

	private static final String OTHERS_PROVIDERS_XML = "org/openmrs/api/include/ProviderServiceTest-otherProviders.xml";

	private ProviderService service;

	@BeforeEach
	public void before() {
		service = Context.getProviderService();
		executeDataSet(PROVIDERS_INITIAL_XML);
		executeDataSet(PROVIDER_ATTRIBUTE_TYPES_XML);
	}

	/**
	 * @see ProviderService#getAllProviderAttributeTypes(boolean)
	 */
	@Test
	public void getAllProviderAttributeTypes_shouldGetAllProviderAttributeTypesExcludingRetired() {
		List<ProviderAttributeType> types = service.getAllProviderAttributeTypes(false);
		assertEquals(2, types.size());
	}

	/**
	 * @see ProviderService#getAllProviderAttributeTypes(boolean)
	 */
	@Test
	public void getAllProviderAttributeTypes_shouldGetAllProviderAttributeTypesIncludingRetired() {
		List<ProviderAttributeType> types = service.getAllProviderAttributeTypes(true);
		assertEquals(3, types.size());
	}

	/**
	 * @see ProviderService#getAllProviderAttributeTypes()
	 */
	@Test
	public void getAllProviderAttributeTypes_shouldGetAllProviderAttributeTypesIncludingRetiredByDefault() {
		List<ProviderAttributeType> types = service.getAllProviderAttributeTypes();
		assertEquals(3, types.size());
	}

	/**
	 * @see ProviderService#getAllProviders()
	 */
	@Test
	public void getAllProviders_shouldGetAllProviders() {
		List<Provider> providers = service.getAllProviders();
		assertEquals(9, providers.size());
	}

	/**
	 * @see ProviderService#getAllProviders(boolean)
	 */
	@Test
	public void getAllProviders_shouldGetAllProvidersThatAreUnretired() {
		List<Provider> providers = service.getAllProviders(false);
		assertEquals(7, providers.size());
	}

	/**
	 * @see ProviderService#getProvider(Integer)
	 */
	@Test
	public void getProvider_shouldGetProviderGivenID() {
		Provider provider = service.getProvider(2);
		assertEquals("Mr. Horatio Test Hornblower", provider.getName());
	}

	/**
	 * @see ProviderService#getProviderAttribute(Integer)
	 */
	@Test
	public void getProviderAttribute_shouldGetProviderAttributeGivenID() {
		ProviderAttribute providerAttribute = service.getProviderAttribute(321);
		assertEquals("Mr. Horatio Test Hornblower", providerAttribute.getProvider().getName());
	}

	/**
	 * @see ProviderService#getProviderAttributeByUuid(String)
	 */

	@Test
	public void getProviderAttributeByUuid_shouldGetProviderAttributeGivenUuid() {
		ProviderAttribute providerAttribute = service.getProviderAttributeByUuid("823382cd-5faa-4b57-8b34-fed33b9c8c65");
		assertEquals("Mr. Horatio Test Hornblower", providerAttribute.getProvider().getName());
	}

	/**
	 * @see ProviderService#getProviderAttributeType(Integer)
	 */
	@Test
	public void getProviderAttributeType_shouldGetProviderAttributeTypeForTheGivenId() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(1);
		assertEquals("Audit Date", providerAttributeType.getName());
		assertEquals("9516cc50-6f9f-11e0-8414-001e378eb67e", providerAttributeType.getUuid());
	}

	/**
	 * @see ProviderService#getProviderAttributeTypeByUuid(String)
	 */
	@Test
	public void getProviderAttributeTypeByUuid_shouldGetTheProviderAttributeTypeByItsUuid() {
		ProviderAttributeType providerAttributeType = service
		        .getProviderAttributeTypeByUuid("9516cc50-6f9f-11e0-8414-001e378eb67e");
		assertEquals("Audit Date", providerAttributeType.getName());
	}

	/**
	 * @see ProviderService#getProviderAttributeTypeByName(String)
	 */
	@Test
	public void getProviderAttributeTypeByName_shouldGetTheProviderAttributeTypeByItsName() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeTypeByName("Audit Date");
		assertEquals("Audit Date", providerAttributeType.getName());
		assertEquals("9516cc50-6f9f-11e0-8414-001e378eb67e", providerAttributeType.getUuid());
	}

	/**
	 * @see ProviderService#getProviderByUuid(String)
	 */
	@Test
	public void getProviderByUuid_shouldGetProviderGivenUuid() {
		Provider provider = service.getProviderByUuid("ba4781f4-6b94-11e0-93c3-18a905e044dc");
		assertEquals("Collet Test Chebaskwony", provider.getName());
		assertNotNull(provider);
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldFetchProviderWithGivenNameWithCaseInSensitive() {
		List<Provider> providers = service.getProviders("colle", 0, null, null);
		assertEquals(1, providers.size());
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldFetchProviderByMatchingQueryStringWithAnyUnVoidedPersonNamesGivenName() {
		assertEquals(1, service.getProviders("COL", 0, null, null).size());
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldFetchProviderByMatchingQueryStringWithAnyUnVoidedPersonNamesMiddleName() {
		assertEquals(6, service.getProviders("Tes", 0, null, null).size());
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldFetchProviderByMatchingQueryStringWithAnyUnVoidedPersonsFamilyName() {
		assertEquals(2, service.getProviders("Che", 0, null, null, true).size());
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldNotFetchProviderIfTheQueryStringMatchesWithAnyVoidedPersonNameForThat() {
		assertEquals(0, service.getProviders("Hit", 0, null, null).size());
		assertEquals(1, service.getProviders("coll", 0, null, null).size());
	}

	/**
	 * @see ProviderService#purgeProvider(Provider)
	 */
	@Test
	public void purgeProvider_shouldDeleteAProvider() {
		Provider provider = service.getProvider(2);
		service.purgeProvider(provider);
		assertEquals(8, Context.getProviderService().getAllProviders().size());
	}

	/**
	 * @see ProviderService#purgeProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void purgeProviderAttributeType_shouldDeleteAProviderAttributeType() {
		int size = service.getAllProviderAttributeTypes().size();
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(2);
		service.purgeProviderAttributeType(providerAttributeType);
		assertEquals(size - 1, service.getAllProviderAttributeTypes().size());
	}

	/**
	 * @see ProviderService#retireProvider(Provider,String)
	 */
	@Test
	public void retireProvider_shouldRetireAProvider() {
		Provider provider = service.getProvider(1);
		assertFalse(provider.getRetired());
		assertNull(provider.getRetireReason());
		service.retireProvider(provider, "retire reason");
		assertTrue(provider.getRetired());
		assertEquals("retire reason", provider.getRetireReason());
		assertEquals(6, service.getAllProviders(false).size());
	}

	/**
	 * @see ProviderService#retireProviderAttributeType(ProviderAttributeType,String)
	 */
	@Test
	public void retireProviderAttributeType_shouldRetireProviderTypeAttribute() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(1);
		assertFalse(providerAttributeType.getRetired());
		assertNull(providerAttributeType.getRetireReason());
		assertEquals(2, service.getAllProviderAttributeTypes(false).size());
		service.retireProviderAttributeType(providerAttributeType, "retire reason");
		assertTrue(providerAttributeType.getRetired());
		assertEquals("retire reason", providerAttributeType.getRetireReason());
		assertEquals(1, service.getAllProviderAttributeTypes(false).size());
	}

	/**
	 * @see ProviderService#saveProvider(Provider)
	 */
	@Test
	public void saveProvider_shouldSaveAProviderWithPersonAlone() {
		Provider provider = new Provider();
		provider.setIdentifier("unique");
		Person person = Context.getPersonService().getPerson(999);
		provider.setPerson(person);
		service.saveProvider(provider);
		assertNotNull(provider.getId());
		assertNotNull(provider.getUuid());
		assertNotNull(provider.getCreator());
		assertNotNull(provider.getDateCreated());
		assertEquals(999, provider.getPerson().getId().intValue());

	}

	/**
	 * @see ProviderService#saveProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void saveProviderAttributeType_shouldSaveTheProviderAttributeType() {
		int size = service.getAllProviderAttributeTypes().size();
		ProviderAttributeType providerAttributeType = new ProviderAttributeType();
		providerAttributeType.setName("new");
		providerAttributeType.setDatatypeClassname(FreeTextDatatype.class.getName());
		providerAttributeType = service.saveProviderAttributeType(providerAttributeType);
		assertEquals(size + 1, service.getAllProviderAttributeTypes().size());
		assertNotNull(providerAttributeType.getId());
	}

	/**
	 * @see ProviderService#saveProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void saveProviderAttributeType_shouldNotSaveProviderAttributeTypeWithDuplicateName() {
		//duplication
		ProviderAttributeType duplicatedAttributeType = new ProviderAttributeType();
		duplicatedAttributeType.setName("Audit Date");
		duplicatedAttributeType.setDatatypeClassname(FreeTextDatatype.class.getName());

		assertThrows(ValidationException.class, () -> {
			service.saveProviderAttributeType(duplicatedAttributeType);
		});
	}

	@Test
	public void saveProviderAttributeType_shouldSaveProviderAttributeTypeWithSameNameAsRetiredType() {
		int size = service.getAllProviderAttributeTypes().size();
		ProviderAttributeType providerAttributeType = new ProviderAttributeType();
		providerAttributeType.setName("A Date We Don't Care About");
		providerAttributeType.setDatatypeClassname(FreeTextDatatype.class.getName());
		providerAttributeType = service.saveProviderAttributeType(providerAttributeType);
		assertEquals(size + 1, service.getAllProviderAttributeTypes().size());
		assertNotNull(providerAttributeType.getId());
	}

	/**
	 * @see ProviderService#unretireProvider(Provider)
	 */
	@Test
	public void unretireProvider_shouldUnretireAProvider() {
		Provider provider = service.getProvider(2);
		service.unretireProvider(provider);
		assertFalse(provider.getRetired());
		assertNull(provider.getRetireReason());
	}

	/**
	 * @see ProviderService#unretireProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void unretireProviderAttributeType_shouldUnretireAProviderAttributeType() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(2);
		assertTrue(providerAttributeType.getRetired());
		service.unretireProviderAttributeType(providerAttributeType);
		assertFalse(providerAttributeType.getRetired());
		assertNull(providerAttributeType.getRetireReason());
	}

	/**
	 * @throws ParseException
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldGetAllProvidersWithGivenAttributeValues() throws ParseException {
		Map<ProviderAttributeType, Object> attributes = new HashMap<>();
		attributes.put(service.getProviderAttributeType(1), new SimpleDateFormat("yyyy-MM-dd").parse("2011-04-25"));
		List<Provider> providers = service.getProviders("RobertClive", 0, null, attributes);
		assertEquals(1, providers.size());
		assertEquals(Integer.valueOf(1), providers.get(0).getProviderId());
	}

	/**
	 * @throws ParseException
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldNotFindAnyProvidersIfNoneHaveGivenAttributeValues() throws ParseException {
		Map<ProviderAttributeType, Object> attributes = new HashMap<>();
		attributes.put(service.getProviderAttributeType(1), new SimpleDateFormat("yyyy-MM-dd").parse("1411-04-25"));
		List<Provider> providers = service.getProviders("RobertClive", 0, null, attributes);
		assertEquals(0, providers.size());
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map)
	 */
	@Test
	public void getProviders_shouldReturnRetiredProvidersByDefault() {
		List<Provider> providers = service.getProviders(null, null, null, null);
		assertEquals(9, providers.size());
	}

	/**
	 * @see ProviderService#getProviders(String, Integer, Integer, java.util.Map, boolean)
	 */
	@Test
	public void getProviders_shouldNotReturnRetiredProvidersIfIncludeRetiredIsFalse() {
		List<Provider> providers = service.getProviders(null, null, null, null, false);
		assertEquals(7, providers.size());
	}

	/**
	 * @see ProviderService#getProvidersByPerson(Person)
	 */
	@Test
	public void getProvidersByPerson_shouldFailIfPersonIsNull() {
		//given

		//when
		assertThrows(IllegalArgumentException.class, () -> service.getProvidersByPerson(null));

		//then
	}

	/**
	 * @see ProviderService#getProvidersByPerson(Person)
	 */
	@Test
	public void getProvidersByPerson_shouldReturnProvidersForGivenPerson() {
		//given
		Person person = Context.getPersonService().getPerson(999);
		Provider provider = new Provider();
		provider.setIdentifier("unique");
		provider.setPerson(person);
		provider = service.saveProvider(provider);

		//when
		Collection<Provider> providers = service.getProvidersByPerson(person);

		//then
		assertEquals(1, providers.size());
		assertTrue(providers.contains(provider));
	}

	/**
	 * @see ProviderService#getProviders(String,Integer,Integer,Map)
	 */
	@Test
	public void getProviders_shouldReturnAllProvidersIfQueryIsEmptyAndIncludeRetiredTrue() {
		//given
		List<Provider> allProviders = service.getAllProviders();

		//when
		List<Provider> providers = service.getProviders("", null, null, null, true);

		//then
		assertEquals(allProviders.size(), providers.size());
	}

	/**
	 * @see ProviderService#isProviderIdentifierUnique(Provider)
	 */
	@Test
	public void isProviderIdentifierUnique_shouldReturnFalseIfTheIdentifierIsADuplicate() {
		executeDataSet(OTHERS_PROVIDERS_XML);
		Provider duplicateProvider = service.getProvider(200);

		Provider existingProviderToEdit = service.getProvider(1);
		existingProviderToEdit.setIdentifier(duplicateProvider.getIdentifier());
		assertFalse(service.isProviderIdentifierUnique(existingProviderToEdit));
	}

	/**
	 * @see ProviderService#getProviderByIdentifier(String)
	 */
	@Test
	public void getProviderByIdentifier_shouldGetAProviderMatchingTheSpecifiedIdentifierIgnoringCase() {
		String identifier = "8a760";
		Provider provider = service.getProviderByIdentifier(identifier);
		assertEquals("a2c3868a-6b90-11e0-93c3-18a905e044dc", provider.getUuid());
		//ensures that the case sensitive test stays valid just in case
		//the test dataset is edited and the case is changed
		assertNotSame(identifier, provider.getIdentifier());
	}

	/**
	 * @see ProviderService#getProviders(String,Integer,Integer,Map,boolean)
	 */
	@Test
	public void getProviders_shouldFindProviderByIdentifier() {
		String identifier = "8a760";
		List<Provider> providers = service.getProviders(identifier, null, null, null, true);
		Provider provider = service.getProviderByIdentifier(identifier);

		assertTrue(providers.contains(provider));
	}

	/**
	 * @see ProviderService#isProviderIdentifierUnique(Provider)
	 */
	@Test
	public void isProviderIdentifierUnique_shouldReturnTrueIfTheIdentifierIsNull() {
		Provider provider = new Provider();
		assertTrue(service.isProviderIdentifierUnique(provider));
	}

	/**
	 * @see ProviderService#isProviderIdentifierUnique(Provider)
	 */
	@Test
	public void isProviderIdentifierUnique_shouldReturnTrueIfTheIdentifierIsABlankString() {
		Provider provider = new Provider();
		provider.setIdentifier("");
		assertTrue(service.isProviderIdentifierUnique(provider));
	}

	/**
	 * @see ProviderService#getCountOfProviders(String)
	 */
	@Test
	public void getCountOfProviders_shouldFetchNumberOfProviderMatchingGivenQuery() {
		assertEquals(1, service.getCountOfProviders("Hippo").intValue());
		Person person = Context.getPersonService().getPerson(502);
		Set<PersonName> names = person.getNames();
		for (PersonName name : names) {
			name.setVoided(true);

		}
		PersonName personName = new PersonName("Hippot", "A", "B");
		personName.setPreferred(true);
		person.addName(personName);
		Context.getPersonService().savePerson(person);
		assertEquals(1, service.getCountOfProviders("Hippo").intValue());
	}

	/**
	 * @see ProviderService#getCountOfProviders(String)
	 */
	@Test
	public void getCountOfProviders_shouldExcludeRetiredProviders() {
		assertEquals(2, service.getCountOfProviders("provider").intValue());
	}

	/**
	 * @see ProviderService#getCountOfProviders(String, boolean)
	 */
	@Test
	public void getCountOfProviders_shouldIncludeRetiredProvidersIfIncludeRetiredIsSetToTrue() {
		assertEquals(4, service.getCountOfProviders("provider", true).intValue());
	}

	/**
	 * @see ProviderService#getUnknownProvider()
	 */
	@Test
	public void getUnknownProvider_shouldGetTheUnknownProviderAccount() {
		Provider provider = new Provider();

		provider.setPerson(new Person(2));

		provider.setIdentifier("Test Unknown Provider");
		provider = service.saveProvider(provider);
		GlobalProperty gp = new GlobalProperty(OpenmrsConstants.GP_UNKNOWN_PROVIDER_UUID, provider.getUuid(), null);
		Context.getAdministrationService().saveGlobalProperty(gp);
		assertEquals(provider, service.getUnknownProvider());
	}

	/**
	 * @see ProviderService#getProviderRole(Integer)
	 */
	@Test
	public void getProviderRole_shouldReturnTheProviderRoleIfExists() {
		assertNotNull(service.getProviderRole(1003));
	}

	/**
	 * @see ProviderService#getProviderRole(Integer)
	 */
	@Test
	public void getProviderRole_shouldReturnNullIfNotExists() {
		assertNull(service.getProviderRole(200));
	}

	/**
	 * @see ProviderService#getProvidersByRoles(List)
	 */
	@Test
	public void getProvidersByRoles_shouldGetProvidersByRoles() {
		List<ProviderRole> roles = new ArrayList<>();
		roles.add(service.getProviderRole(1001));
		roles.add(service.getProviderRole(1002));

		List<Provider> providers = service.getProvidersByRoles(roles);
		assertEquals(5, providers.size());
	}

	@Test
	public void getAllProviderRoles_shouldGetAllProviderRoles() {
		List<ProviderRole> roles = service.getAllProviderRoles(true);
		assertEquals(7, roles.size());
	}

	@Test
	public void getAllProviderRoles_shouldGetAllProviderRolesExcludingRetired() {
		List<ProviderRole> roles = service.getAllProviderRoles(false);
		assertEquals(4, roles.size());
	}

	/**
	 * @see ProviderService#saveProviderRole(ProviderRole)
	 */
	@Test
	public void saveProviderRole_shouldSaveTheProviderRole() {
		int size = service.getAllProviderRoles(true).size();
		ProviderRole providerRole = new ProviderRole();
		providerRole.setName("new");
		providerRole.setDescription("a new role");
		providerRole = service.saveProviderRole(providerRole);
		assertEquals(size + 1, service.getAllProviderRoles(true).size());
		assertNotNull(providerRole.getId());
		ProviderRole fetchedProviderRole = service.getProviderRoleByUuid(providerRole.getUuid());
		assertNotNull(fetchedProviderRole);
		assertEquals(providerRole, fetchedProviderRole);
		assertEquals("new", fetchedProviderRole.getName());
		assertEquals("a new role", fetchedProviderRole.getDescription());
	}

	/**
	 * @see ProviderService#purgeProviderRole(ProviderRole)
	 */
	@Test
	public void purgeProviderRole_shouldPurgeProviderRole() {
		List<ProviderRole> startingRoles = service.getAllProviderRoles(true);
		assertThat(startingRoles.size(), greaterThan(0));
		ProviderRole providerRole = service.getProviderRole(1011);
		assertTrue(startingRoles.contains(providerRole));
		service.purgeProviderRole(providerRole);
		ProviderRole fetchedProviderRole = service.getProviderRole(providerRole.getProviderRoleId());
		assertNull(fetchedProviderRole, "We shouldn't find the ProviderRole after deletion");
		List<ProviderRole> endingRoles = service.getAllProviderRoles(true);
		assertThat(endingRoles.size(), equalTo(startingRoles.size() - 1));
		assertFalse(endingRoles.contains(providerRole));
	}

	/**
	 * @see ProviderService#purgeProviderRole(ProviderRole)
	 */
	@Test
	public void purgeProviderRole_shouldNotAllowPurgingAProviderRoleThatIsInUse() {
		final ProviderRole providerRole = service.getProviderRole(1001);
		assertNotNull(providerRole);
		List<Provider> providers = service.getProvidersByRoles(Collections.singletonList(providerRole));
		assertThat(providers.size(), greaterThan(0));
		assertThrows(APIException.class, () -> service.purgeProviderRole(providerRole));
		ProviderRole fetchedProviderRole = service.getProviderRole(1001);
		assertNotNull(fetchedProviderRole);
		assertEquals(providerRole, fetchedProviderRole);
	}

	/**
	 * @see ProviderService#retireProviderRole(ProviderRole, String)
	 */
	@Test
	public void retireProviderRole_shouldRetireProviderRoleAndSetRetiredAttributes() {
		List<ProviderRole> unretiredRoles = service.getAllProviderRoles(false);
		ProviderRole providerRole = service.getProviderRole(1001);
		assertFalse(providerRole.getRetired());
		assertNull(providerRole.getRetiredBy());
		assertNull(providerRole.getRetireReason());
		assertNull(providerRole.getDateRetired());
		ProviderRole retiredProviderRole = service.retireProviderRole(providerRole, "Just Testing");
		List<ProviderRole> fetchedUnretiredRoles = service.getAllProviderRoles(false);
		assertEquals(retiredProviderRole, providerRole);
		assertTrue(retiredProviderRole.getRetired());
		assertNotNull(retiredProviderRole.getDateRetired());
		assertEquals(Context.getAuthenticatedUser(), retiredProviderRole.getRetiredBy());
		assertEquals("Just Testing", retiredProviderRole.getRetireReason());
		assertThat(fetchedUnretiredRoles.size(), equalTo(unretiredRoles.size() - 1));
	}

	/**
	 * @see ProviderService#unretireProviderRole(ProviderRole)
	 */
	@Test
	public void unretireProviderRole_shouldUnretireProviderRoleAndUnsetRetiredAttributes() {
		List<ProviderRole> unretiredRoles = service.getAllProviderRoles(false);
		ProviderRole providerRole = service.getProviderRole(1011);
		assertTrue(providerRole.getRetired());
		assertNotNull(providerRole.getRetiredBy());
		assertNotNull(providerRole.getRetireReason());
		assertNotNull(providerRole.getDateRetired());
		ProviderRole unretiredProviderRole = service.unretireProviderRole(providerRole);
		List<ProviderRole> fetchedUnretiredRoles = service.getAllProviderRoles(false);
		assertEquals(unretiredProviderRole, providerRole);
		assertFalse(unretiredProviderRole.getRetired());
		assertNull(unretiredProviderRole.getDateRetired());
		assertNull(unretiredProviderRole.getRetiredBy());
		assertNull(unretiredProviderRole.getRetireReason());
		assertThat(fetchedUnretiredRoles.size(), equalTo(unretiredRoles.size() + 1));
	}

	/**
	 * @see ProviderService#saveProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void saveProviderAttributeType_shouldFailIfUserHasNoManageProviderAttributeTypesPrivilege() {
		ProviderAttributeType providerAttributeType = new ProviderAttributeType();
		providerAttributeType.setName("new");
		providerAttributeType.setDatatypeClassname(FreeTextDatatype.class.getName());

		assertThrows(AccessDeniedException.class,
		    () -> runAsUserWithPrivileges(() -> service.saveProviderAttributeType(providerAttributeType),
		        PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES));
	}

	/**
	 * @see ProviderService#saveProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void saveProviderAttributeType_shouldSaveIfUserHasManageProviderAttributeTypesPrivilege() {
		int size = service.getAllProviderAttributeTypes().size();
		ProviderAttributeType providerAttributeType = new ProviderAttributeType();
		providerAttributeType.setName("new");
		providerAttributeType.setDatatypeClassname(FreeTextDatatype.class.getName());

		runAsUserWithPrivileges(() -> service.saveProviderAttributeType(providerAttributeType),
		    PrivilegeConstants.MANAGE_PROVIDER_ATTRIBUTE_TYPES, PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES);

		assertNotNull(providerAttributeType.getId());
		assertEquals(size + 1, service.getAllProviderAttributeTypes().size());
	}

	/**
	 * @see ProviderService#retireProviderAttributeType(ProviderAttributeType, String)
	 */
	@Test
	public void retireProviderAttributeType_shouldFailIfUserHasNoManageProviderAttributeTypesPrivilege() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(1);

		assertThrows(AccessDeniedException.class,
		    () -> runAsUserWithPrivileges(() -> service.retireProviderAttributeType(providerAttributeType, "retire reason"),
		        PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES));
		assertFalse(service.getProviderAttributeType(1).getRetired());
	}

	/**
	 * @see ProviderService#retireProviderAttributeType(ProviderAttributeType, String)
	 */
	@Test
	public void retireProviderAttributeType_shouldRetireIfUserHasManageProviderAttributeTypesPrivilege() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(1);
		User user = Context.getUserService().getUserByUsername("butch");

		runAsUserWithPrivileges(() -> service.retireProviderAttributeType(providerAttributeType, "retire reason"),
		    PrivilegeConstants.MANAGE_PROVIDER_ATTRIBUTE_TYPES, PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES);

		assertTrue(providerAttributeType.getRetired());
		assertEquals("retire reason", providerAttributeType.getRetireReason());
		assertEquals(user, providerAttributeType.getRetiredBy());
		assertNotNull(providerAttributeType.getDateRetired());
	}

	/**
	 * @see ProviderService#unretireProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void unretireProviderAttributeType_shouldFailIfUserHasNoManageProviderAttributeTypesPrivilege() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(2);

		assertThrows(AccessDeniedException.class,
		    () -> runAsUserWithPrivileges(() -> service.unretireProviderAttributeType(providerAttributeType),
		        PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES));
		assertTrue(service.getProviderAttributeType(2).getRetired());
	}

	/**
	 * @see ProviderService#unretireProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void unretireProviderAttributeType_shouldUnretireIfUserHasManageProviderAttributeTypesPrivilege() {
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(2);

		runAsUserWithPrivileges(() -> service.unretireProviderAttributeType(providerAttributeType),
		    PrivilegeConstants.MANAGE_PROVIDER_ATTRIBUTE_TYPES, PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES);

		assertFalse(providerAttributeType.getRetired());
		assertNull(providerAttributeType.getRetireReason());
	}

	/**
	 * @see ProviderService#purgeProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void purgeProviderAttributeType_shouldFailIfUserHasNoPurgeProviderAttributeTypesPrivilege() {
		int size = service.getAllProviderAttributeTypes().size();
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(2);

		assertThrows(AccessDeniedException.class,
		    () -> runAsUserWithPrivileges(() -> service.purgeProviderAttributeType(providerAttributeType),
		        PrivilegeConstants.MANAGE_PROVIDER_ATTRIBUTE_TYPES, PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES));
		assertEquals(size, service.getAllProviderAttributeTypes().size());
	}

	/**
	 * @see ProviderService#purgeProviderAttributeType(ProviderAttributeType)
	 */
	@Test
	public void purgeProviderAttributeType_shouldPurgeIfUserHasPurgeProviderAttributeTypesPrivilege() {
		int size = service.getAllProviderAttributeTypes().size();
		ProviderAttributeType providerAttributeType = service.getProviderAttributeType(2);

		runAsUserWithPrivileges(() -> service.purgeProviderAttributeType(providerAttributeType),
		    PrivilegeConstants.PURGE_PROVIDER_ATTRIBUTE_TYPES);

		assertEquals(size - 1, service.getAllProviderAttributeTypes().size());
	}

	/**
	 * @see ProviderService#getAllProviderAttributeTypes()
	 */
	@Test
	public void getAllProviderAttributeTypes_shouldFailIfUserHasNoGetProviderAttributeTypesPrivilege() {
		// log out so the context no longer holds the Get Provider Attribute Types privilege
		Context.logout();

		assertThrows(AccessDeniedException.class, () -> service.getAllProviderAttributeTypes());
	}

	/**
	 * @see ProviderService#getProviderAttributeType(Integer)
	 */
	@Test
	public void getProviderAttributeType_shouldFailIfUserHasNoGetProviderAttributeTypesPrivilege() {
		// a valid id so the missing privilege is the only possible reason for failure
		Integer providerAttributeTypeId = 1;

		// log out so the context no longer holds the Get Provider Attribute Types privilege
		Context.logout();

		assertThrows(AccessDeniedException.class, () -> service.getProviderAttributeType(providerAttributeTypeId));
	}

	/**
	 * @see ProviderService#getProviderAttributeTypeByUuid(String)
	 */
	@Test
	public void getProviderAttributeTypeByUuid_shouldFailIfUserHasNoGetProviderAttributeTypesPrivilege() {
		// a valid uuid so the missing privilege is the only possible reason for failure
		String uuid = "9516cc50-6f9f-11e0-8414-001e378eb67e";

		// log out so the context no longer holds the Get Provider Attribute Types privilege
		Context.logout();

		assertThrows(AccessDeniedException.class, () -> service.getProviderAttributeTypeByUuid(uuid));
	}

	/**
	 * @see ProviderService#getProviderAttribute(Integer)
	 */
	@Test
	public void getProviderAttribute_shouldFailIfUserHasNoGetProvidersPrivilege() {
		// a valid id so the missing privilege is the only possible reason for failure
		Integer providerAttributeId = 321;

		// log out so the context no longer holds the Get Providers privilege
		Context.logout();

		assertThrows(AccessDeniedException.class, () -> service.getProviderAttribute(providerAttributeId));
	}

	/**
	 * @see ProviderService#getProviderAttributeByUuid(String)
	 */
	@Test
	public void getProviderAttributeByUuid_shouldFailIfUserHasNoGetProvidersPrivilege() {
		// a valid uuid so the missing privilege is the only possible reason for failure
		String uuid = "823382cd-5faa-4b57-8b34-fed33b9c8c65";

		// log out so the context no longer holds the Get Providers privilege
		Context.logout();

		assertThrows(AccessDeniedException.class, () -> service.getProviderAttributeByUuid(uuid));
	}

	/**
	 * @see ProviderService#getAllProviderAttributeTypes(boolean)
	 */
	@Test
	public void getAllProviderAttributeTypesIncludingRetired_shouldFailIfUserHasNoGetProviderAttributeTypesPrivilege() {
		// log out so the context no longer holds the Get Provider Attribute Types privilege
		Context.logout();

		assertThrows(AccessDeniedException.class, () -> service.getAllProviderAttributeTypes(true));
	}

	/**
	 * @see ProviderService#getAllProviderAttributeTypes(boolean)
	 */
	@Test
	public void getAllProviderAttributeTypes_shouldReturnTypesIfUserHasGetProviderAttributeTypesPrivilege() {
		int size = service.getAllProviderAttributeTypes(true).size();
		List<ProviderAttributeType> types = new ArrayList<>();

		runAsUserWithPrivileges(() -> types.addAll(service.getAllProviderAttributeTypes(true)),
		    PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES);

		assertEquals(size, types.size());
	}

	/**
	 * ProviderValidator reads all provider attribute types to validate a provider's attributes, so
	 * saving a provider needs Get Provider Attribute Types, as saving a location needs Get Location
	 * Attribute Types.
	 *
	 * @see ProviderService#saveProvider(Provider)
	 */
	@Test
	public void saveProvider_shouldSaveAProviderWithAttributesIfUserHasManageProvidersAndGetProviderAttributeTypes() {
		Provider provider = newProviderWithAttribute();

		runAsUserWithPrivileges(() -> service.saveProvider(provider), PrivilegeConstants.MANAGE_PROVIDERS,
		    PrivilegeConstants.GET_PROVIDERS, PrivilegeConstants.GET_PROVIDER_ATTRIBUTE_TYPES);

		assertNotNull(provider.getId());
		assertEquals("Boston", service.getProvider(provider.getId()).getActiveAttributes().iterator().next().getValue());
	}

	/**
	 * @see ProviderService#saveProvider(Provider)
	 */
	@Test
	public void saveProvider_shouldFailIfUserHasNoGetProviderAttributeTypesPrivilege() {
		Provider provider = newProviderWithAttribute();

		assertThrows(AccessDeniedException.class, () -> runAsUserWithPrivileges(() -> service.saveProvider(provider),
		    PrivilegeConstants.MANAGE_PROVIDERS, PrivilegeConstants.GET_PROVIDERS));
	}

	private Provider newProviderWithAttribute() {
		ProviderAttribute attribute = new ProviderAttribute();
		attribute.setAttributeType(service.getProviderAttributeType(3));
		attribute.setValue("Boston");
		Provider provider = new Provider();
		provider.setPerson(Context.getPersonService().getPerson(999));
		provider.setIdentifier("unique-with-attribute");
		provider.addAttribute(attribute);
		return provider;
	}

	/**
	 * Runs the action as a non-superuser who holds only the given privileges, then restores the
	 * superuser for the rest of the test.
	 */
	private void runAsUserWithPrivileges(Runnable action, String... privileges) {
		User user = Context.getUserService().getUserByUsername("butch");
		assertNotNull(user);
		Context.becomeUser(user.getSystemId());
		for (String privilege : privileges) {
			Context.addProxyPrivilege(privilege);
		}
		try {
			action.run();
		} finally {
			for (String privilege : privileges) {
				Context.removeProxyPrivilege(privilege);
			}
			authenticate();
		}
	}
}
