/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db.hibernate;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import org.hibernate.SessionFactory;
import org.hibernate.proxy.HibernateProxy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Patient;
import org.openmrs.PatientIdentifier;
import org.openmrs.PatientIdentifierType;
import org.openmrs.Person;
import org.openmrs.PersonAttribute;
import org.openmrs.PersonName;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;

import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HibernatePatientDAOTest extends BaseContextSensitiveTest {

	private static final String SEARCH_FIXTURE_TOKEN = "BOUNDED";

	private static final int SEARCH_FIXTURE_SIZE = 50;

	private static final int SMALL_PAGE = 5;

	private static final int LARGE_PAGE = 40;

	/**
	 * Headroom for effects that scale with the page without being per-hit loading.
	 */
	private static final int PAGE_GROWTH_ALLOWANCE = 8;

	private static final String PATIENT_SEARCH_XML = "org/openmrs/api/db/hibernate/include/HibernatePatientDAOTest-patientSearchRanking.xml";

	private HibernatePatientDAO hibernatePatientDao;

	private HibernatePersonDAO hibernatePersonDAO;

	/**
	 * Restricts search-index rebuilds to the entity types patient searches actually query, instead of
	 * rebuilding every indexed type on each test.
	 */
	@Override
	public Class<?>[] getIndexedTypes() {
		return new Class<?>[] { PersonName.class, PersonAttribute.class, PatientIdentifier.class };
	}

	@BeforeEach
	public void beforeEach() {
		updateSearchIndex();
		hibernatePatientDao = (HibernatePatientDAO) applicationContext.getBean("patientDAO");
		hibernatePersonDAO = (HibernatePersonDAO) applicationContext.getBean("personDAO");
	}

	@Test
	public void getPatientIdentifiers_shouldGetByIdentifierType() {
		List<PatientIdentifierType> identifierTypes = singletonList(new PatientIdentifierType(2));
		List<PatientIdentifier> identifiers = hibernatePatientDao.getPatientIdentifiers(null, identifierTypes, emptyList(),
		    emptyList(), null);
		List<Integer> identifierIds = identifiers.stream().map(PatientIdentifier::getId).collect(Collectors.toList());

		assertEquals(2, identifiers.size());
		assertThat(identifierIds, hasItems(1, 3));
	}

	@Test
	public void getPatientIdentifiers_shouldGetByPatients() {
		List<Patient> patients = Arrays.asList(hibernatePatientDao.getPatient(6), hibernatePatientDao.getPatient(7));
		List<PatientIdentifier> identifiers = hibernatePatientDao.getPatientIdentifiers(null, emptyList(), emptyList(),
		    patients, null);
		List<Integer> identifierIds = identifiers.stream().map(PatientIdentifier::getId).collect(Collectors.toList());

		assertEquals(2, identifiers.size());
		assertThat(identifierIds, hasItems(3, 4));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldNotReturnPatientsWithUniqueNames() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1 = hibernatePersonDAO.savePerson(person1);
		hibernatePatientDao.savePatient(new Patient(person1));

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan1", "Theo1", "Fletcher1"));
		person2 = hibernatePersonDAO.savePerson(person2);
		hibernatePatientDao.savePatient(new Patient(person2));

		// when
		List<String> attributes = Arrays.asList("givenName", "middleName", "familyName");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(0));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldReturnPatientsWithDuplicatedAllNames() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1 = hibernatePersonDAO.savePerson(person1);
		hibernatePatientDao.savePatient(new Patient(person1));

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person2 = hibernatePersonDAO.savePerson(person2);
		hibernatePatientDao.savePatient(new Patient(person2));
		Context.flushSession(); // needed by postgres

		// when
		List<String> attributes = Arrays.asList("givenName", "middleName", "familyName");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(2));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldReturnPatientsWithDuplicatedFamilyNames() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1 = hibernatePersonDAO.savePerson(person1);
		hibernatePatientDao.savePatient(new Patient(person1));

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan1", "Theo1", "Fletcher"));
		person2 = hibernatePersonDAO.savePerson(person2);
		hibernatePatientDao.savePatient(new Patient(person2));
		Context.flushSession(); // needed by postgres

		// when
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(singletonList("familyName"));

		// then
		assertThat(duplicatePatients.size(), equalTo(2));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldReturnPatientsWithDuplicatedAllFields() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1.setGender("M");
		person1.setBirthdate(Date.valueOf("2021-06-26"));
		person1 = hibernatePersonDAO.savePerson(person1);
		hibernatePatientDao.savePatient(new Patient(person1));

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person2.setGender("M");
		person2.setBirthdate(Date.valueOf("2021-06-26"));
		person2 = hibernatePersonDAO.savePerson(person2);
		hibernatePatientDao.savePatient(new Patient(person2));
		Context.flushSession(); // needed by postgres

		// when
		List<String> attributes = Arrays.asList("gender", "birthdate", "givenName", "middleName", "familyName");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(2));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldNotReturnPatientsWithDuplicatedAllFieldsBesidesGender() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1.setGender("M");
		person1.setBirthdate(Date.valueOf("2021-06-26"));
		person1 = hibernatePersonDAO.savePerson(person1);
		hibernatePatientDao.savePatient(new Patient(person1));

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person2.setGender("F");
		person2.setBirthdate(Date.valueOf("2021-06-26"));
		person2 = hibernatePersonDAO.savePerson(person2);
		hibernatePatientDao.savePatient(new Patient(person2));

		// when
		List<String> attributes = Arrays.asList("gender", "birthdate", "givenName", "middleName", "familyName");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(0));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldReturnPatientsWithDuplicatedAllFieldsIncludingIdentifier() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1.setGender("M");
		person1.setBirthdate(Date.valueOf("2021-06-26"));
		person1 = hibernatePersonDAO.savePerson(person1);
		Patient patient1 = new Patient(person1);
		patient1.addIdentifier(new PatientIdentifier("101X", new PatientIdentifierType(1), null));
		hibernatePatientDao.savePatient(patient1);

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person2.setGender("M");
		person2.setBirthdate(Date.valueOf("2021-06-26"));
		person2 = hibernatePersonDAO.savePerson(person2);
		Patient patient2 = new Patient(person2);
		patient2.addIdentifier(new PatientIdentifier("101X", new PatientIdentifierType(1), null));
		hibernatePatientDao.savePatient(patient2);
		Context.flushSession(); // needed by postgres

		// when
		List<String> attributes = Arrays.asList("gender", "identifier", "birthdate", "givenName", "middleName",
		    "familyName");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(2));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldNotReturnVoidedPatientsWithDuplicatedAllFields() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1.setGender("M");
		person1.setBirthdate(Date.valueOf("2021-06-26"));
		person1 = hibernatePersonDAO.savePerson(person1);
		Patient patient1 = new Patient(person1);
		patient1.addIdentifier(new PatientIdentifier("101X", new PatientIdentifierType(1), null));
		patient1.setVoided(true);
		hibernatePatientDao.savePatient(patient1);

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person2.setGender("M");
		person2.setBirthdate(Date.valueOf("2021-06-26"));
		person2 = hibernatePersonDAO.savePerson(person2);
		Patient patient2 = new Patient(person2);
		patient2.addIdentifier(new PatientIdentifier("101X", new PatientIdentifierType(1), null));
		patient2.setVoided(true);
		hibernatePatientDao.savePatient(patient2);

		// flush DB session to persist voiding patients
		Context.flushSession();

		// when
		List<String> attributes = Arrays.asList("gender", "identifier", "birthdate", "givenName", "middleName",
		    "familyName");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(0));
	}

	@Test
	public void getDuplicatePatientsByAttributes_shouldReturnVoidedPatientsWithDuplicatedAllFieldsWithIncludeVoided() {
		// given
		Person person1 = new Person();
		person1.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person1.setGender("M");
		person1.setBirthdate(Date.valueOf("2021-06-26"));
		person1 = hibernatePersonDAO.savePerson(person1);
		Patient patient1 = new Patient(person1);
		patient1.addIdentifier(new PatientIdentifier("101X", new PatientIdentifierType(1), null));
		patient1.setVoided(true);
		hibernatePatientDao.savePatient(patient1);

		Person person2 = new Person();
		person2.addName(new PersonName("Ioan", "Theo", "Fletcher"));
		person2.setGender("M");
		person2.setBirthdate(Date.valueOf("2021-06-26"));
		person2 = hibernatePersonDAO.savePerson(person2);
		Patient patient2 = new Patient(person2);
		patient2.addIdentifier(new PatientIdentifier("101X", new PatientIdentifierType(1), null));
		patient2.setVoided(true);
		hibernatePatientDao.savePatient(patient2);

		// flush DB session to persist voiding patients
		Context.flushSession();

		// when
		List<String> attributes = Arrays.asList("gender", "identifier", "birthdate", "givenName", "middleName", "familyName",
		    "includeVoided");
		Collections.shuffle(attributes); // random order of attributes to make sure this test isn't flaky
		List<Patient> duplicatePatients = hibernatePatientDao.getDuplicatePatientsByAttributes(attributes);

		// then
		assertThat(duplicatePatients.size(), equalTo(2));
	}

	/**
	 * Asserts the shape of the cost rather than an absolute number, which would break on any change
	 * shifting the fixed overhead. Before the search projected the patient id instead of loading the
	 * identifier hits - whose {@link PatientIdentifier#getPatient()} is a default-eager
	 * <code>@ManyToOne</code> - the difference here was roughly one round trip per extra result.
	 */
	@Test
	public void getPatients_shouldNotIssueMoreDatabaseTripsAsTheIdentifierSearchPageGrows() {
		List<PatientIdentifierType> identifierTypes = singletonList(Context.getPatientService().getPatientIdentifierType(2));
		createIdentifierSearchFixture();

		// The first search of the process carries one-off warm-up, so prime it before
		// measuring.
		hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, identifierTypes, false, 0, SMALL_PAGE);

		int smallPageTrips = countDatabaseTrips(SMALL_PAGE,
		    page -> hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, identifierTypes, false, 0, page));
		int largePageTrips = countDatabaseTrips(LARGE_PAGE,
		    page -> hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, identifierTypes, false, 0, page));

		assertPageGrowthIsBounded("identifier search", smallPageTrips, largePageTrips);
	}

	/**
	 * The joined search behind the main patient search reaches the identifier sub-query too, so it
	 * carries the same guarantee as
	 * {@link #getPatients_shouldNotIssueMoreDatabaseTripsAsTheIdentifierSearchPageGrows}. Only the
	 * fixture's identifiers match the search token - its names deliberately do not - so the page can
	 * only fill from the identifier sub-query, and this cannot quietly end up measuring the name leg
	 * instead if relative scoring ever shifts.
	 */
	@Test
	public void getPatients_shouldNotIssueMoreDatabaseTripsAsTheJoinedSearchPageGrows() {
		createIdentifierSearchFixture();

		// The first search of the process carries one-off warm-up, so prime it before
		// measuring.
		hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, false, 0, SMALL_PAGE);

		int smallPageTrips = countDatabaseTrips(SMALL_PAGE,
		    page -> hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, false, 0, page));
		int largePageTrips = countDatabaseTrips(LARGE_PAGE,
		    page -> hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, false, 0, page));

		assertPageGrowthIsBounded("joined search", smallPageTrips, largePageTrips);
	}

	/**
	 * Because the search loads the patients itself rather than reaching them through a loaded hit, the
	 * results are the patients themselves and not proxies standing in for them. Reaching them through
	 * the hits requires suppressing that association's eager fetch, which leaves every result an
	 * initialized proxy whose {@code getClass()} is no longer {@link Patient} - a difference visible to
	 * callers that compare types or serialize what they get back.
	 */
	@Test
	public void getPatients_shouldReturnPatientsRatherThanProxies() {
		List<PatientIdentifierType> identifierTypes = singletonList(Context.getPatientService().getPatientIdentifierType(2));
		createIdentifierSearchFixture();

		Context.flushSession();
		Context.clearSession();

		List<Patient> patients = hibernatePatientDao.getPatients(SEARCH_FIXTURE_TOKEN, identifierTypes, false, 0,
		    SMALL_PAGE);

		assertEquals(SMALL_PAGE, patients.size());
		for (Patient patient : patients) {
			assertFalse(patient instanceof HibernateProxy,
			    "search results must be patients, not proxies standing in for them");
			assertEquals(Patient.class, patient.getClass());
		}
	}

	private void assertPageGrowthIsBounded(String searchName, int smallPageTrips, int largePageTrips) {
		assertTrue(largePageTrips <= smallPageTrips + PAGE_GROWTH_ALLOWANCE,
		    String.format(
		        "%s should cost a bounded number of database trips regardless of page size, "
		                + "but a page of %d cost %d trips against %d for a page of %d",
		        searchName, LARGE_PAGE, largePageTrips, smallPageTrips, SMALL_PAGE));
	}

	private int countDatabaseTrips(int pageSize, IntFunction<List<Patient>> search) {
		Context.flushSession();
		Context.clearSession();

		SessionFactory sessionFactory = (SessionFactory) applicationContext.getBean("sessionFactory");
		sessionFactory.getStatistics().clear();

		List<Patient> results = search.apply(pageSize);

		assertEquals(pageSize, results.size(), "fixture should be large enough to fill the requested page");

		return (int) sessionFactory.getStatistics().getPrepareStatementCount();
	}

	private void createIdentifierSearchFixture() {
		PatientIdentifierType identifierType = Context.getPatientService().getPatientIdentifierType(2);

		for (int i = 0; i < SEARCH_FIXTURE_SIZE; i++) {
			Patient patient = new Patient();
			// Deliberately unrelated to SEARCH_FIXTURE_TOKEN so only the identifiers match
			// the search.
			patient.addName(new PersonName("Ada", null, "Lovelace" + i));
			patient.setGender("F");

			PatientIdentifier identifier = new PatientIdentifier(SEARCH_FIXTURE_TOKEN + String.format("%04d", i),
			        identifierType, null);
			identifier.setPreferred(true);
			patient.addIdentifier(identifier);

			hibernatePatientDao.savePatient(patient);
		}

		Context.flushSession();
		Context.clearSession();
		updateSearchIndex();
	}

	/**
	 * @see HibernatePatientDAO#getPatients(String, boolean, Integer, Integer)
	 */
	@Test
	public void getPatients_shouldRankGivenNameMatchesAboveMiddleNameMatches() {
		executeDataSet(PATIENT_SEARCH_XML);
		updateSearchIndex();

		List<Patient> patients = hibernatePatientDao.getPatients("Zebulon", false, null, null);

		assertThat(patients.size(), is(2));
		assertThat(patients.get(0).getPatientId(), is(102));
		assertThat(patients.get(1).getPatientId(), is(101));
	}

	@Test
	public void getPatientsByAgeRange_shouldReturnMatchingPatients() {

		Patient patient1 = new Patient();
		patient1.addName(new PersonName("Test", null, "Young"));
		patient1.setGender("M");
		patient1.setBirthdate(Date.valueOf(LocalDate.now().minusYears(20)));
		patient1 = hibernatePatientDao.savePatient(patient1);

		Patient patient2 = new Patient();
		patient2.addName(new PersonName("Test", null, "Older"));
		patient2.setGender("M");
		patient2.setBirthdate(Date.valueOf(LocalDate.now().minusYears(40)));
		patient2 = hibernatePatientDao.savePatient(patient2);

		Context.flushSession();

		List<Patient> patients = hibernatePatientDao.getPatientsByAgeRange(18, 25);

		assertTrue(patients.contains(patient1));
		assertFalse(patients.contains(patient2));
	}

	@Test
	public void getPatientsByAgeRange_shouldIncludeAgeBoundaries() {

		int[] ages = { 17, 18, 25, 26 };

		for (int age : ages) {
			Patient patient = new Patient();
			patient.addName(new PersonName("Test", null, "Age" + age));
			patient.setGender("M");
			patient.setBirthdate(Date.valueOf(LocalDate.now().minusYears(age)));
			hibernatePatientDao.savePatient(patient);
		}

		Context.flushSession();

		List<Patient> patients = hibernatePatientDao.getPatientsByAgeRange(18, 25);

		assertTrue(patients.stream().anyMatch(p -> p.getAge() == 18));
		assertTrue(patients.stream().anyMatch(p -> p.getAge() == 25));
		assertFalse(patients.stream().anyMatch(p -> p.getAge() == 17));
		assertFalse(patients.stream().anyMatch(p -> p.getAge() == 26));
	}

	@Test
	public void getPatientsByAgeRange_shouldExcludeVoidedAndUnknownBirthdates() {

		Patient voidedPatient = new Patient();
		voidedPatient.addName(new PersonName("Test", null, "Voided"));
		voidedPatient.setGender("M");
		voidedPatient.setBirthdate(Date.valueOf(LocalDate.now().minusYears(20)));
		voidedPatient.setVoided(true);
		voidedPatient = hibernatePatientDao.savePatient(voidedPatient);

		Patient unknownPatient = new Patient();
		unknownPatient.addName(new PersonName("Test", null, "Unknown"));
		unknownPatient.setGender("M");
		unknownPatient = hibernatePatientDao.savePatient(unknownPatient);

		Context.flushSession();

		List<Patient> patients = hibernatePatientDao.getPatientsByAgeRange(18, 25);

		assertFalse(patients.contains(voidedPatient));
		assertFalse(patients.contains(unknownPatient));
	}

	@Test
	public void getPatientsByAgeRange_shouldRespectBirthdayBoundaries() {

		LocalDate today = LocalDate.now();

		Patient patient1 = new Patient();
		patient1.addName(new PersonName("Test", null, "BirthdayToday"));
		patient1.setGender("M");
		patient1.setBirthdate(Date.valueOf(today.minusYears(20)));
		patient1 = hibernatePatientDao.savePatient(patient1);

		Patient patient2 = new Patient();
		patient2.addName(new PersonName("Test", null, "BirthdayTomorrow"));
		patient2.setGender("M");
		patient2.setBirthdate(Date.valueOf(today.minusYears(20).plusDays(1)));
		patient2 = hibernatePatientDao.savePatient(patient2);

		Context.flushSession();

		List<Patient> patients = hibernatePatientDao.getPatientsByAgeRange(20, 20);

		assertTrue(patients.contains(patient1));
		assertFalse(patients.contains(patient2));
	}

	@Test
	public void getPatientsByAgeRange_shouldUseAgeAtDeath() {
		Patient patient = new Patient();
		patient.addName(new PersonName("Test", null, "Deceased"));
		patient.setGender("M");
		patient.setBirthdate(Date.valueOf("1980-06-15"));
		patient.setDeathDate(Date.valueOf("2000-06-15"));
		patient = hibernatePatientDao.savePatient(patient);

		Context.flushSession();

		assertEquals(20, patient.getAge());

		assertTrue(hibernatePatientDao.getPatientsByAgeRange(20, 20).contains(patient));

		assertFalse(hibernatePatientDao.getPatientsByAgeRange(21, 100).contains(patient));
	}

	@Test
	public void getPatientsByAgeRange_shouldRespectBirthdayAtDeath() {
		Patient patient = new Patient();
		patient.addName(new PersonName("Test", null, "DeceasedBeforeBirthday"));
		patient.setGender("M");
		patient.setBirthdate(Date.valueOf("1980-06-15"));
		patient.setDeathDate(Date.valueOf("2000-06-14"));
		patient = hibernatePatientDao.savePatient(patient);

		Context.flushSession();

		assertEquals(19, patient.getAge());

		assertTrue(hibernatePatientDao.getPatientsByAgeRange(19, 19).contains(patient));

		assertFalse(hibernatePatientDao.getPatientsByAgeRange(20, 20).contains(patient));
	}

	@Test
	public void getPatientsByAgeRange_shouldMatchPersonAgeForLeapDayBirthdays() {
		Patient patientDiedBeforeLeapBirthday = new Patient();
		patientDiedBeforeLeapBirthday.addName(new PersonName("Test", null, "LeapBirthdayBefore"));
		patientDiedBeforeLeapBirthday.setGender("M");
		patientDiedBeforeLeapBirthday.setBirthdate(Date.valueOf("2000-02-29"));
		patientDiedBeforeLeapBirthday.setDeathDate(Date.valueOf("2021-02-28"));
		patientDiedBeforeLeapBirthday = hibernatePatientDao.savePatient(patientDiedBeforeLeapBirthday);

		Patient patientDiedAfterLeapBirthday = new Patient();
		patientDiedAfterLeapBirthday.addName(new PersonName("Test", null, "LeapBirthdayAfter"));
		patientDiedAfterLeapBirthday.setGender("M");
		patientDiedAfterLeapBirthday.setBirthdate(Date.valueOf("2000-02-29"));
		patientDiedAfterLeapBirthday.setDeathDate(Date.valueOf("2021-03-01"));
		patientDiedAfterLeapBirthday = hibernatePatientDao.savePatient(patientDiedAfterLeapBirthday);

		Context.flushSession();

		assertEquals(20, patientDiedBeforeLeapBirthday.getAge());
		assertEquals(21, patientDiedAfterLeapBirthday.getAge());
		assertTrue(hibernatePatientDao.getPatientsByAgeRange(20, 20).contains(patientDiedBeforeLeapBirthday));
		assertFalse(hibernatePatientDao.getPatientsByAgeRange(20, 20).contains(patientDiedAfterLeapBirthday));
		assertTrue(hibernatePatientDao.getPatientsByAgeRange(21, 21).contains(patientDiedAfterLeapBirthday));
		assertFalse(hibernatePatientDao.getPatientsByAgeRange(21, 21).contains(patientDiedBeforeLeapBirthday));
	}

	@Test
	public void getPatientsByAgeRange_shouldPaginateResults() {
		for (int i = 0; i < 5; i++) {
			Patient patient = new Patient();
			patient.addName(new PersonName("Test", null, "Pagination" + i));
			patient.setGender("M");
			patient.setBirthdate(Date.valueOf(LocalDate.now().minusYears(20)));
			hibernatePatientDao.savePatient(patient);
		}

		Context.flushSession();

		List<Patient> all = hibernatePatientDao.getPatientsByAgeRange(20, 20);

		List<Patient> firstPage = hibernatePatientDao.getPatientsByAgeRange(20, 20, 0, 2);

		List<Patient> secondPage = hibernatePatientDao.getPatientsByAgeRange(20, 20, 2, 2);

		assertTrue(all.size() >= 5);
		assertEquals(2, firstPage.size());
		assertEquals(2, secondPage.size());

		assertEquals(all.subList(0, 2), firstPage);
		assertEquals(all.subList(2, 4), secondPage);

		assertTrue(Collections.disjoint(firstPage, secondPage));

		assertTrue(hibernatePatientDao.getPatientsByAgeRange(20, 20, all.size(), 2).isEmpty());
	}

}
