/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.validator;

import java.util.Date;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.ConceptReferenceRange;
import org.openmrs.Encounter;
import org.openmrs.Location;
import org.openmrs.Obs;
import org.openmrs.ObsReferenceRange;
import org.openmrs.Person;
import org.openmrs.api.APIException;
import org.openmrs.api.ObsService;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveNonTransactionalTest;
import org.springframework.aop.MethodBeforeAdvice;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Saves observations while validation is disabled and, unless a test opens one, with no transaction
 * around the save, as in a web request.
 */
public class ObsReferenceRangeWithValidationDisabledTest extends BaseContextSensitiveNonTransactionalTest {

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private SessionFactory sessionFactory;

	@BeforeEach
	public void disableValidation() {
		ValidateUtil.disableValidationForThread();
	}

	@AfterEach
	public void restoreData() throws Exception {
		ValidateUtil.resumeValidationForThread();
		Context.clearSession();
		deleteAllData();
	}

	@Test
	public void validate_shouldSetTheReferenceRangeAndInterpretation() {
		Obs obs = numericObs(1600.0);

		ValidateUtil.validate(obs);

		assertEquals(1497.0, obs.getReferenceRange().getHiNormal());
		assertEquals(Obs.Interpretation.HIGH, obs.getInterpretation());
	}

	@Test
	public void validate_shouldSetTheReferenceRangeWhenValidationIsDisabledForAll() {
		ValidateUtil.resumeValidationForThread();
		ValidateUtil.setDisableValidation(true);
		try {
			Obs obs = numericObs(1600.0);

			ValidateUtil.validate(obs);

			assertEquals(1497.0, obs.getReferenceRange().getHiNormal());
		} finally {
			ValidateUtil.setDisableValidation(false);
		}
	}

	@Test
	public void validate_shouldInterpretAValueThatWasChangedSinceTheLastTime() {
		Obs obs = numericObs(600.0);
		ValidateUtil.validate(obs);
		assertEquals(Obs.Interpretation.NORMAL, obs.getInterpretation());
		obs.setValueNumeric(1600.0);

		ValidateUtil.validate(obs);

		assertEquals(Obs.Interpretation.HIGH, obs.getInterpretation());
	}

	@Test
	public void validate_shouldNotSetTheReferenceRangeOfAVoidedObs() {
		Obs obs = numericObs(1600.0);
		obs.setVoided(true);

		ValidateUtil.validate(obs);

		assertNull(obs.getReferenceRange());
		assertNull(obs.getInterpretation());
	}

	@Test
	public void validate_shouldAcceptAnObsThatWasNeverLoaded() {
		Obs obs = sessionFactory.getCurrentSession().getReference(Obs.class, 7);
		Context.clearSession();

		assertDoesNotThrow(() -> ValidateUtil.validate(obs));
	}

	@Test
	public void saveObs_shouldSetTheReferenceRangeAndInterpretation() {
		Obs obs = reload(Context.getObsService().saveObs(numericObs(1600.0), null));

		assertEquals(1497.0, obs.getReferenceRange().getHiNormal());
		assertEquals(Obs.Interpretation.HIGH, obs.getInterpretation());
	}

	@Test
	public void saveObs_shouldSetTheReferenceRangeOfAGroupMember() {
		Obs member = numericObs(600.0);
		Obs group = new Obs(member.getPerson(), Context.getConceptService().getConcept(23), member.getObsDatetime(),
		        member.getLocation());
		group.addGroupMember(member);

		Context.getObsService().saveObs(group, null);

		assertEquals(1497.0, reload(member).getReferenceRange().getHiNormal());
	}

	@Test
	public void saveObs_shouldInterpretTheNewValueOfAnEditedObs() {
		Obs obs = reload(Context.getObsService().saveObs(numericObs(600.0), null));
		assertEquals(Obs.Interpretation.NORMAL, obs.getInterpretation());
		obs.setValueNumeric(1600.0);

		obs = reload(Context.getObsService().saveObs(obs, "mistyped"));

		assertEquals(Obs.Interpretation.HIGH, obs.getInterpretation());
	}

	@Test
	public void saveObs_shouldSetTheReferenceRangeAndInterpretationOfACopyAnew() {
		saveRange(5497, "$patient.getGender() == 'M'", 777.0);
		Obs copy = copyForAMan(numericObs(600.0));
		copy.setValueNumeric(1000.0);

		copy = reload(Context.getObsService().saveObs(copy, null));

		assertEquals(777.0, copy.getReferenceRange().getHiNormal());
		assertEquals(Obs.Interpretation.HIGH, copy.getInterpretation());
	}

	@Test
	public void saveObs_shouldNotKeepTheReferenceRangeAndInterpretationOfACopyIfTheOtherPatientHasNone() {
		// concept 4089 itself has no limits
		saveRange(4089, "$patient.getGender() == 'F'", 20.0);

		Obs copy = reload(Context.getObsService().saveObs(copyForAMan(numericObs(4089, 25.0)), null));

		assertNull(copy.getReferenceRange());
		assertNull(copy.getInterpretation());
	}

	@Test
	public void saveObs_shouldNotKeepTheReferenceRangeOfACopyWhenARuleCannotBeEvaluated() {
		Obs stored = Context.getObsService().saveObs(numericObs(600.0), null);
		saveRange(5497, "$patient.getNoSuchThing() == 1", 777.0);
		Obs copy = Obs.newInstance(reload(stored));
		assertNotNull(copy.getReferenceRange());

		copy = reload(Context.getObsService().saveObs(copy, null));

		assertNull(copy.getReferenceRange());
		assertNull(copy.getInterpretation());
	}

	@Test
	public void saveObs_shouldLeaveAnObsAloneThatTheCallerInterpreted() {
		Obs obs = numericObs(600.0);
		obs.setInterpretation(Obs.Interpretation.CRITICALLY_HIGH);

		obs = reload(Context.getObsService().saveObs(obs, null));

		assertEquals(Obs.Interpretation.CRITICALLY_HIGH, obs.getInterpretation());
		assertNull(obs.getReferenceRange());
	}

	@Test
	public void saveObs_shouldLeaveAnObsAloneThatHasNoNumber() {
		Obs obs = numericObs(19, 0.4);
		obs.setValueNumeric(null);
		obs.setValueText("<0.5");
		obs.setInterpretation(Obs.Interpretation.ABNORMAL);
		ObsReferenceRange range = new ObsReferenceRange();
		range.setLowNormal(0.5);
		range.setObs(obs);
		obs.setReferenceRange(range);

		obs = reload(Context.getObsService().saveObs(obs, null));

		assertEquals(0.5, obs.getReferenceRange().getLowNormal());
		assertEquals(Obs.Interpretation.ABNORMAL, obs.getInterpretation());
	}

	@Test
	public void validate_shouldNotInterpretAValueOutsideTheAbsoluteLimitsAsNormal() {
		saveRange(5497, "$patient.getGender() == 'F'", null, 100.0, 1000.0);

		assertNull(interpretationOf(1000.1));
		assertEquals(Obs.Interpretation.NORMAL, interpretationOf(1000.0));
		assertEquals(Obs.Interpretation.NORMAL, interpretationOf(100.0));
		assertNull(interpretationOf(99.9));
	}

	@Test
	public void validate_shouldNotInterpretAValueBelowTheOnlyAbsoluteLimitAsNormal() {
		saveRange(5497, "$patient.getGender() == 'F'", null, 100.0, null);

		assertNull(interpretationOf(99.9));
	}

	@Test
	public void validate_shouldInterpretAHighValueOutsideTheAbsoluteLimits() {
		saveRange(5497, "$patient.getGender() == 'F'", 800.0, 100.0, 1000.0);

		assertEquals(Obs.Interpretation.HIGH, interpretationOf(1600.0));
	}

	@Test
	public void saveObs_shouldRefuseAnObsOfAPersonWhoIsNotSavedWithAnException() {
		Obs obs = numericObs(600.0);
		obs.setPerson(new Person());

		Throwable refusal = assertThrows(Throwable.class, () -> Context.getObsService().saveObs(obs, null));

		assertInstanceOf(Exception.class, refusal);
	}

	@Test
	public void saveEncounter_shouldSaveTheCallersOtherChangesWhenARuleCannotBeEvaluated() {
		saveRange(5497, "$patient.getNoSuchThing() == 1", 777.0);
		Encounter encounter = Context.getEncounterService().getEncounter(3);
		Obs obs = numericObs(600.0);
		encounter.addObs(obs);
		encounter.setLocation(new Location(2));

		Context.getEncounterService().saveEncounter(encounter);

		obs = reload(obs);
		assertNull(obs.getReferenceRange());
		assertEquals(2, obs.getEncounter().getLocation().getLocationId());
	}

	@Test
	public void saveObs_shouldKeepTheReferenceRangeOfAnEditedGroupMemberWhenARuleCannotBeEvaluated() {
		saveRange(5497, "$patient.getGender() == 'F'", 1497.0, null, 2500.0);
		Obs member = numericObs(1600.0);
		Obs group = new Obs(member.getPerson(), Context.getConceptService().getConcept(23), member.getObsDatetime(),
		        member.getLocation());
		group.addGroupMember(member);
		group = reload(Context.getObsService().saveObs(group, null));
		saveRange(5497, "$patient.getNoSuchThing() == 1", 777.0);
		group = reload(group);
		group.setComment("edited");

		group = reload(Context.getObsService().saveObs(group, "a comment"));

		member = group.getGroupMembers().iterator().next();
		assertEquals(1497.0, member.getReferenceRange().getHiNormal());
		assertEquals(Obs.Interpretation.HIGH, member.getInterpretation());
		group.setComment("edited again");
		member.setValueNumeric(600.0);

		group = reload(Context.getObsService().saveObs(group, "mistyped"));

		member = group.getGroupMembers().iterator().next();
		assertEquals(Obs.Interpretation.NORMAL, member.getInterpretation());
	}

	@Test
	public void saveObs_shouldNotFlushAnotherEditedObsWhileARuleSearchesTheObservations() {
		saveRange(5497, "$fn.getLatestObs('c607c80f-1ea9-4da3-bb88-6276ce8868dd', $patient) != null", 777.0);

		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			Context.getObsService().getObs(7).setValueNumeric(51.0);

			Obs obs = Context.getObsService().saveObs(numericObs(600.0), null);

			assertEquals(777.0, obs.getReferenceRange().getHiNormal());
			status.setRollbackOnly();
		});
	}

	@Test
	public void saveEncounter_shouldSaveAnEditedObsAndANewNumericOne() {
		Encounter encounter = Context.getEncounterService().getEncounter(3);
		Obs edited = Context.getObsService().getObs(7);
		edited.setValueNumeric(51.0);
		Obs added = numericObs(600.0);
		encounter.addObs(added);

		Context.getEncounterService().saveEncounter(encounter);

		assertEquals(1497.0, reload(added).getReferenceRange().getHiNormal());
		assertTrue(Context.getObsService().getObs(7).getVoided());
	}

	@Test
	public void saveEncounter_shouldNotReviseAnObsThatWasNotEdited() {
		saveRange(5497, "$patient.getGender() == 'F'", null, null, 1000.0);
		Encounter encounter = Context.getEncounterService().getEncounter(3);
		Obs obs = numericObs(1600.0);
		encounter.addObs(obs);
		Context.getEncounterService().saveEncounter(encounter);

		Context.getEncounterService().saveEncounter(reload(obs).getEncounter());

		assertFalse(reload(obs).getVoided());
	}

	@Test
	public void saveEncounter_shouldNotReviseAnObsThatIsStoredWithoutAReferenceRange() {
		Context.getEncounterService().saveEncounter(Context.getEncounterService().getEncounter(3));

		Obs obs = reload(new Obs(7));
		assertFalse(obs.getVoided());
		assertNull(obs.getReferenceRange());
	}

	@Test
	public void saveObs_shouldNotDropTheCallersOtherChangesUnnoticedWhenAServiceCallOfARuleFails() {
		saveRange(5497, "$fn.getLatestObs('c607c80f-1ea9-4da3-bb88-6276ce8868dd', $patient) != null", 777.0);
		Obs obs = numericObs(600.0);
		MethodBeforeAdvice failure = (method, arguments, target) -> {
			if (method.getName().equals("getObservations")) {
				throw new APIException("the search failed");
			}
		};
		Context.addAdvice(ObsService.class, failure);
		try {
			assertThrows(UnexpectedRollbackException.class, () -> Context.getObsService().saveObs(obs, null));
		} finally {
			Context.removeAdvice(ObsService.class, failure);
		}
	}

	private Obs.Interpretation interpretationOf(double value) {
		Obs obs = numericObs(value);
		ValidateUtil.validate(obs);
		return obs.getInterpretation();
	}

	private Obs numericObs(double value) {
		return numericObs(5497, value);
	}

	private Obs numericObs(Integer conceptId, double value) {
		Obs obs = new Obs(Context.getPatientService().getPatient(7), Context.getConceptService().getConcept(conceptId),
		        new Date(), Context.getLocationService().getLocation(1));
		obs.setValueNumeric(value);
		return obs;
	}

	private Obs copyForAMan(Obs obs) {
		Obs stored = reload(Context.getObsService().saveObs(obs, null));
		assertNotNull(stored.getInterpretation());
		Obs copy = Obs.newInstance(stored);
		copy.setPreviousVersion(stored);
		copy.setPerson(Context.getPatientService().getPatient(2));
		return copy;
	}

	private void saveRange(Integer conceptId, String criteria, Double hiNormal) {
		saveRange(conceptId, criteria, hiNormal, null, null);
	}

	private void saveRange(Integer conceptId, String criteria, Double hiNormal, Double lowAbsolute, Double hiAbsolute) {
		ConceptReferenceRange range = new ConceptReferenceRange();
		range.setConceptNumeric(Context.getConceptService().getConceptNumeric(conceptId));
		range.setCriteria(criteria);
		range.setHiNormal(hiNormal);
		range.setLowAbsolute(lowAbsolute);
		range.setHiAbsolute(hiAbsolute);
		Context.getConceptService().saveConceptReferenceRange(range);
		Context.clearSession();
	}

	private Obs reload(Obs obs) {
		Context.clearSession();
		return Context.getObsService().getObs(obs.getObsId());
	}
}
