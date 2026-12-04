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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Date;
import java.util.List;

import javax.persistence.OptimisticLockException;

import org.hibernate.SessionFactory;
import org.hibernate.StaleStateException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.openmrs.CodedOrFreeText;
import org.openmrs.Concept;
import org.openmrs.ConceptName;
import org.openmrs.Condition;
import org.openmrs.ConditionClinicalStatus;
import org.openmrs.ConditionVerificationStatus;
import org.openmrs.Patient;
import org.openmrs.api.db.ConditionDAO;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;

public class HibernateConditionDAOTest extends BaseContextSensitiveTest {
	
	private static final String CONDITIONS_XML = "org/openmrs/api/db/hibernate/include/HibernateConditionDAOTestDataSet.xml";
	
	
	@Autowired
	ConditionDAO dao;
	
	@Autowired
	SessionFactory sessionFactory;
	
	
	@BeforeEach
	public void setUp() {
		executeDataSet(CONDITIONS_XML);
	}
	
	@Test
	public void shouldSaveCondition() {
		CodedOrFreeText codedOrFreeText = new CodedOrFreeText(new Concept(4),
			new ConceptName(5089), "non coded");
		ConditionClinicalStatus clinicalStatus = ConditionClinicalStatus.ACTIVE;
		ConditionVerificationStatus verificationStatus = ConditionVerificationStatus.CONFIRMED;
		Patient patient = new Patient(2);
		Date onsetDate = new Date();
		Date endDate = new Date();
		Condition previousVersion = dao.getConditionByUuid("2cc6880e-2c46-15e4-9038-a6c5e4d22fb7");
		String additionalDetail = "additionalDetail";
		int conditionId = 20;
		Condition condition = new Condition();
		condition.setConditionId(conditionId);
		condition.setCondition(codedOrFreeText);
		condition.setClinicalStatus(clinicalStatus);
		condition.setVerificationStatus(verificationStatus);
		condition.setPreviousVersion(previousVersion);
		condition.setAdditionalDetail(additionalDetail);
		condition.setOnsetDate(onsetDate);
		condition.setEndDate(endDate);
		condition.setPatient(patient);
		
		dao.saveCondition(condition);
		
		Condition savedCondition = dao.getCondition(conditionId);

		assertEquals(additionalDetail, savedCondition.getAdditionalDetail());
		assertEquals(conditionId, (int) savedCondition.getConditionId());
		assertEquals(onsetDate, savedCondition.getOnsetDate());
		assertEquals(endDate, savedCondition.getEndDate());
		assertEquals(clinicalStatus, savedCondition.getClinicalStatus());
		assertEquals(verificationStatus, savedCondition.getVerificationStatus());
		assertEquals(previousVersion, savedCondition.getPreviousVersion());
		assertEquals(patient, savedCondition.getPatient());
	}
	
	@Test
	public void shouldGetConditionByUuid() {
		String uuid = "2cc6880e-2c46-15e4-9038-a6c5e4d22fb7";
		ConditionClinicalStatus expectedClinicalStatus = ConditionClinicalStatus.INACTIVE;
		ConditionVerificationStatus expectedVerificationStatus = ConditionVerificationStatus.PROVISIONAL;
		
		Condition condition = dao.getConditionByUuid(uuid);
		assertEquals(condition.getClinicalStatus(), expectedClinicalStatus);
		assertEquals(condition.getVerificationStatus(), expectedVerificationStatus);
		assertEquals(1, (int) condition.getId());
		assertEquals("2017-01-15 00:00:00.0", condition.getEndDate().toString());
		assertEquals(1, (int) condition.getCreator().getId());
	}
	
	@Test
	public void shouldGetCondition() {
		int id = 1;
		ConditionClinicalStatus expectedClinicalStatus = ConditionClinicalStatus.INACTIVE;
		ConditionVerificationStatus expectedVerificationStatus = ConditionVerificationStatus.PROVISIONAL;
		
		Condition condition = dao.getCondition(id);
		
		assertEquals(expectedClinicalStatus, condition.getClinicalStatus());
		assertEquals(expectedVerificationStatus, condition.getVerificationStatus());
		assertEquals(1, (int) condition.getId());
		assertEquals("2017-01-15 00:00:00.0", condition.getEndDate().toString());
		assertEquals(1, (int) condition.getCreator().getId());
	}
	
	@Test
	public void shouldGetAllConditions() {
		Patient patient = new Patient(2);
		List<Condition> conditions = dao.getAllConditions(patient);
		assertEquals(3, conditions.size());
		patient = new Patient(8);
		conditions = dao.getAllConditions(patient);
		assertEquals(7, conditions.size());
	}
	
	@Test
	public void shouldGetActiveConditions() {
		Patient patient = new Patient(2);
		List<Condition> active = dao.getActiveConditions(patient);
		assertEquals(1, active.size());
		patient = new Patient(8);
		active = dao.getActiveConditions(patient);
		assertEquals(3, active.size());
	}
	
	@Test
	public void shouldDeleteCondition() {
		String uuid = "2cc6880e-2c46-15e4-9038-a6c5e4d22fb7";
		Condition condition = dao.getConditionByUuid(uuid);

		assertNotNull(condition);

		dao.deleteCondition(condition);

		assertNull(dao.getConditionByUuid(uuid));
	}
	
	@Test
	public void shouldStartAtVersionZeroAndRaiseTheVersionOnEachUpdate() {
		Condition condition = dao.getConditionByUuid("2cc6880e-2c46-15e4-9038-a6c5e4d22fb7");
		assertEquals(0, (int) condition.getVersion());
		
		condition.setClinicalStatus(ConditionClinicalStatus.ACTIVE);
		dao.saveCondition(condition);
		sessionFactory.getCurrentSession().flush();
		assertEquals(1, (int) condition.getVersion());
		
		condition.setClinicalStatus(ConditionClinicalStatus.INACTIVE);
		dao.saveCondition(condition);
		sessionFactory.getCurrentSession().flush();
		assertEquals(2, (int) condition.getVersion());
	}
	
	@Test
	public void shouldRefuseAnUpdateMadeFromAStaleCopy() {
		Condition condition = dao.getConditionByUuid("2cc6880e-2c46-15e4-9038-a6c5e4d22fb7");
		condition.setClinicalStatus(ConditionClinicalStatus.ACTIVE);
		dao.saveCondition(condition);
		sessionFactory.getCurrentSession().flush();
		assertEquals(1, (int) condition.getVersion());
		
		// a copy read before that update: detached, still at version 0
		sessionFactory.getCurrentSession().evict(condition);
		condition.setVersion(0);
		condition.setClinicalStatus(ConditionClinicalStatus.INACTIVE);
		dao.saveCondition(condition);
		
		Exception e = assertThrows(Exception.class, () -> sessionFactory.getCurrentSession().flush());
		boolean optimisticLockFailure = false;
		for (Throwable t = e; t != null; t = t.getCause()) {
			optimisticLockFailure |= t instanceof StaleStateException || t instanceof OptimisticLockException;
		}
		assertTrue(optimisticLockFailure, "expected an optimistic-lock failure, got " + e);
	}
	
	@Test
	@Disabled("Fails today: Hibernate raises the version in memory and writes nothing. Passes with the commented-out "
	        + "differsFromLoadedState check in ChainingInterceptor.onFlushDirty (O3-6114 proof of concept)")
	public void shouldKeepTheVersionInStepWithTheDatabaseWhenOnlyTheCreatorChanges() {
		Condition condition = dao.getConditionByUuid("2cc6880e-2c46-15e4-9038-a6c5e4d22fb7");
		condition.setClinicalStatus(ConditionClinicalStatus.ACTIVE);
		dao.saveCondition(condition);
		sessionFactory.getCurrentSession().flush();
		
		// creator is never written by an UPDATE; within the same second dateChanged does not change either
		condition.setCreator(null);
		dao.saveCondition(condition);
		sessionFactory.getCurrentSession().flush();
		
		Number stored = (Number) sessionFactory.getCurrentSession()
		        .createNativeQuery("select version from conditions where uuid = :uuid")
		        .setParameter("uuid", condition.getUuid()).uniqueResult();
		assertEquals(stored.intValue(), (int) condition.getVersion());
	}
}
