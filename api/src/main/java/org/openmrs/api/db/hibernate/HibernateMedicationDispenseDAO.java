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

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import org.hibernate.FlushMode;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.query.NativeQuery;
import org.openmrs.DrugOrder;
import org.openmrs.MedicationDispense;
import org.openmrs.api.db.MedicationDispenseDAO;
import org.openmrs.parameter.MedicationDispenseCriteria;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * Hibernate implementation of the MedicationDispenseDAO
 *
 * @since 2.6.0
 * @see MedicationDispenseDAO
 */
@Repository("medicationDispenseDAO")
public class HibernateMedicationDispenseDAO implements MedicationDispenseDAO {

	private final SessionFactory sessionFactory;

	@Autowired
	public HibernateMedicationDispenseDAO(SessionFactory sessionFactory) {
		this.sessionFactory = sessionFactory;
	}

	@Override
	public MedicationDispense getMedicationDispense(Integer medicationDispenseId) {
		return sessionFactory.getCurrentSession().get(MedicationDispense.class, medicationDispenseId);
	}

	@Override
	public MedicationDispense getMedicationDispenseByUuid(String uuid) {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, MedicationDispense.class, uuid);
	}

	@Override
	public List<MedicationDispense> getMedicationDispenseByCriteria(MedicationDispenseCriteria criteria) {
		CriteriaBuilder criteriaBuilder = sessionFactory.getCurrentSession().getCriteriaBuilder();
		CriteriaQuery<MedicationDispense> criteriaQuery = criteriaBuilder.createQuery(MedicationDispense.class);
		Root<MedicationDispense> md = criteriaQuery.from(MedicationDispense.class);
		List<Predicate> predicates = new ArrayList<>();
		if (criteria.getPatient() != null) {
			predicates.add(criteriaBuilder.equal(md.get("patient"), criteria.getPatient()));
		}
		if (criteria.getEncounter() != null) {
			predicates.add(criteriaBuilder.equal(md.get("encounter"), criteria.getEncounter()));
		}
		if (criteria.getDrugOrder() != null) {
			predicates.add(criteriaBuilder.equal(md.get("drugOrder"), criteria.getDrugOrder()));
		}
		if (!criteria.isIncludeVoided()) {
			predicates.add(criteriaBuilder.equal(md.get("voided"), false));
		}
		if (predicates.size() > 0) {
			criteriaQuery.where(predicates.toArray(new Predicate[] {}));
		}
		criteriaQuery.orderBy(criteriaBuilder.asc(md.get("medicationDispenseId")));
		return sessionFactory.getCurrentSession().createQuery(criteriaQuery).list();
	}

	@Override
	public MedicationDispense saveMedicationDispense(MedicationDispense medicationDispense) {
		return HibernateUtil.saveOrUpdate(sessionFactory.getCurrentSession(), medicationDispense);
	}

	@Override
	public boolean isSavedAsActiveDispenseOf(MedicationDispense medicationDispense, DrugOrder drugOrder) {
		if (medicationDispense.getMedicationDispenseId() == null || drugOrder.getOrderId() == null) {
			return false;
		}
		// avoid premature flushes when this internal method is called from inside a service method
		Session session = sessionFactory.getCurrentSession();
		FlushMode flushMode = session.getHibernateFlushMode();
		session.setHibernateFlushMode(FlushMode.MANUAL);
		try {
			NativeQuery<Long> sql = session.createNativeQuery(
			    "select count(*) from medication_dispense "
			            + "where medication_dispense_id = :id and drug_order_id = :orderId and voided = :voided",
			    Long.class);
			sql.setParameter("id", medicationDispense.getMedicationDispenseId());
			sql.setParameter("orderId", drugOrder.getOrderId());
			sql.setParameter("voided", false);
			return sql.uniqueResult() > 0;
		} finally {
			session.setHibernateFlushMode(flushMode);
		}
	}

	@Override
	public void deleteMedicationDispense(MedicationDispense medicationDispense) {
		sessionFactory.getCurrentSession().remove(medicationDispense);
	}
}
