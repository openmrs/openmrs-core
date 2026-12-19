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

import java.util.Date;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.openmrs.Obs;
import org.openmrs.ObsReferenceRange;
import org.openmrs.api.context.Context;
import org.openmrs.api.db.DAOException;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class HibernateUtilTest extends BaseContextSensitiveTest {

	@Autowired
	private SessionFactory sessionFactory;

	@Test
	public void saveOrUpdate_shouldFailFastWhenPersistingTransientNonCascadedOneToOne() {
		Session session = sessionFactory.getCurrentSession();
		ObsReferenceRange range = new ObsReferenceRange();
		range.setObs(new Obs());

		DAOException ex = assertThrows(DAOException.class, () -> HibernateUtil.saveOrUpdate(session, range));
		assertTrue(ex.getMessage().contains("obs"));
		assertTrue(ex.getMessage().contains("Obs"));
	}

	@Test
	public void saveOrUpdate_shouldFailFastWhenMergingDetachedWithTransientNonCascadedOneToOne() {
		Session session = sessionFactory.getCurrentSession();
		Obs obs = new Obs();
		obs.setPerson(Context.getPersonService().getPerson(2));
		obs.setConcept(Context.getConceptService().getConcept(5089));
		obs.setObsDatetime(new Date());
		obs.setValueNumeric(70.0);
		Context.getObsService().saveObs(obs, null);
		session.flush();

		ObsReferenceRange range = obs.getReferenceRange();
		assertNotNull(range);
		session.evict(obs);
		session.evict(range);

		range.setObs(new Obs());

		DAOException ex = assertThrows(DAOException.class, () -> HibernateUtil.saveOrUpdate(session, range));
		assertTrue(ex.getMessage().contains("obs"));
		assertTrue(ex.getMessage().contains("Obs"));
	}
}
