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
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import org.apache.commons.collections.CollectionUtils;
import org.hibernate.FlushMode;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.openmrs.Concept;
import org.openmrs.Location;
import org.openmrs.Patient;
import org.openmrs.Visit;
import org.openmrs.VisitAttribute;
import org.openmrs.VisitAttributeType;
import org.openmrs.VisitType;
import org.openmrs.api.db.DAOException;
import org.openmrs.api.db.VisitDAO;
import org.openmrs.parameter.VisitSearchCriteria;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Hibernate specific visit related functions This class should not be used directly. All calls
 * should go through the {@link org.openmrs.api.VisitService} methods.
 *
 * @since 1.9
 */
@Repository("visitDAO")
public class HibernateVisitDAO implements VisitDAO {

	private final SessionFactory sessionFactory;

	@Autowired
	public HibernateVisitDAO(SessionFactory sessionFactory) {
		this.sessionFactory = sessionFactory;
	}

	private Session getCurrentSession() {
		return sessionFactory.getCurrentSession();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getAllVisitTypes()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<VisitType> getAllVisitTypes() {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<VisitType> cq = cb.createQuery(VisitType.class);
		cq.from(VisitType.class);

		return session.createQuery(cq).getResultList();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getAllVisitTypes(boolean)
	 */
	@Override
	public List<VisitType> getAllVisitTypes(boolean includeRetired) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<VisitType> cq = cb.createQuery(VisitType.class);
		Root<VisitType> root = cq.from(VisitType.class);

		if (!includeRetired) {
			cq.where(cb.equal(root.get("retired"), includeRetired));
		}

		return session.createQuery(cq).getResultList();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitType(java.lang.Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public VisitType getVisitType(Integer visitTypeId) {
		return sessionFactory.getCurrentSession().get(VisitType.class, visitTypeId);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitTypeByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public VisitType getVisitTypeByUuid(String uuid) {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, VisitType.class, uuid);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitTypes(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<VisitType> getVisitTypes(String fuzzySearchPhrase) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<VisitType> cq = cb.createQuery(VisitType.class);
		Root<VisitType> root = cq.from(VisitType.class);

		cq.where(cb.like(cb.lower(root.get("name")), MatchMode.ANYWHERE.toLowerCasePattern(fuzzySearchPhrase)));
		cq.orderBy(cb.asc(root.get("name")));

		return session.createQuery(cq).getResultList();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#saveVisitType(org.openmrs.VisitType)
	 */
	@Override
	@Transactional
	public VisitType saveVisitType(VisitType visitType) {
		return HibernateUtil.saveOrUpdate(sessionFactory.getCurrentSession(), visitType);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#purgeVisitType(org.openmrs.VisitType)
	 */
	@Override
	@Transactional
	public void purgeVisitType(VisitType visitType) {
		sessionFactory.getCurrentSession().remove(visitType);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisit(java.lang.Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public Visit getVisit(Integer visitId) throws DAOException {
		return getCurrentSession().get(Visit.class, visitId);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public Visit getVisitByUuid(String uuid) throws DAOException {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, Visit.class, uuid);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#saveVisit(org.openmrs.Visit)
	 */
	@Override
	@Transactional
	public Visit saveVisit(Visit visit) throws DAOException {
		return HibernateUtil.saveOrUpdate(getCurrentSession(), visit);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#deleteVisit(org.openmrs.Visit)
	 */
	@Override
	@Transactional
	public void deleteVisit(Visit visit) throws DAOException {
		getCurrentSession().remove(visit);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisits(java.util.Collection, java.util.Collection,
	 *      java.util.Collection, java.util.Collection, java.util.Date, java.util.Date, java.util.Date,
	 *      java.util.Date, java.util.Map, boolean, boolean)
	 */
	@Override
	@Transactional(readOnly = true)
	public List<Visit> getVisits(Collection<VisitType> visitTypes, Collection<Patient> patients,
	        Collection<Location> locations, Collection<Concept> indications, Date minStartDatetime, Date maxStartDatetime,
	        Date minEndDatetime, Date maxEndDatetime, final Map<VisitAttributeType, String> serializedAttributeValues,
	        boolean includeInactive, boolean includeVoided) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<Visit> cq = cb.createQuery(Visit.class);
		Root<Visit> root = cq.from(Visit.class);

		List<Predicate> predicates = new ArrayList<>();

		if (visitTypes != null && !visitTypes.isEmpty()) {
			predicates.add(root.get("visitType").in(visitTypes));
		}
		if (patients != null && !patients.isEmpty()) {
			predicates.add(root.get("patient").in(patients));
		}
		if (locations != null && !locations.isEmpty()) {
			predicates.add(root.get("location").in(locations));
		}
		if (indications != null && !indications.isEmpty()) {
			predicates.add(root.get("indication").in(indications));
		}
		if (minStartDatetime != null) {
			predicates.add(cb.greaterThanOrEqualTo(root.get("startDatetime"), minStartDatetime));
		}
		if (maxStartDatetime != null) {
			predicates.add(cb.lessThanOrEqualTo(root.get("startDatetime"), maxStartDatetime));
		}

		// active visits have null end date, so it doesn't make sense to search against it if include inactive is set to false
		if (!includeInactive) {
			// the user only asked for currently active visits, so stop time needs to be null or after right now
			predicates.add(cb.or(cb.isNull(root.get("stopDatetime")), cb.greaterThan(root.get("stopDatetime"), new Date())));
		} else {
			if (minEndDatetime != null) {
				predicates.add(cb.or(cb.isNull(root.get("stopDatetime")),
				    cb.greaterThanOrEqualTo(root.get("stopDatetime"), minEndDatetime)));
			}
			if (maxEndDatetime != null) {
				predicates.add(cb.lessThanOrEqualTo(root.get("stopDatetime"), maxEndDatetime));
			}
		}

		if (!includeVoided) {
			predicates.add(cb.isFalse(root.get("voided")));
		}

		cq.where(predicates.toArray(new Predicate[] {})).orderBy(cb.desc(root.get("startDatetime")),
		    cb.desc(root.get("visitId")));

		List<Visit> visits = session.createQuery(cq).getResultList();

		if (serializedAttributeValues != null) {
			CollectionUtils.filter(visits,
			    new AttributeMatcherPredicate<Visit, VisitAttributeType>(serializedAttributeValues));
		}

		return visits;
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisits(org.openmrs.parameter.VisitSearchCriteria)
	 */
	@Override
	public List<Visit> getVisits(VisitSearchCriteria criteria) throws DAOException {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<Visit> cq = cb.createQuery(Visit.class);
		Root<Visit> root = cq.from(Visit.class);

		// visitId breaks ties between visits with the same start, so pages never overlap or skip a visit
		cq.where(getVisitPredicates(cb, cq, root, criteria)).orderBy(cb.desc(root.get("startDatetime")),
		    cb.desc(root.get("visitId")));

		TypedQuery<Visit> query = session.createQuery(cq);

		Integer startIndex = criteria.getStartIndex();
		if (startIndex != null && startIndex > 0) {
			query.setFirstResult(startIndex);
		}

		Integer maxResults = criteria.getMaxResults();
		if (maxResults != null && maxResults > 0) {
			query.setMaxResults(maxResults);
		}

		return query.getResultList();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitCount(org.openmrs.parameter.VisitSearchCriteria)
	 */
	@Override
	public Long getVisitCount(VisitSearchCriteria criteria) throws DAOException {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<Long> cq = cb.createQuery(Long.class);
		Root<Visit> root = cq.from(Visit.class);

		cq.select(cb.count(root)).where(getVisitPredicates(cb, cq, root, criteria));

		return session.createQuery(cq).getSingleResult();
	}

	/**
	 * Translates everything in the criteria except its paging into predicates on a Visit root, so a
	 * page and the count of all pages always agree on which visits match.
	 * <p>
	 * A visit matches the serialized attribute values if it has a non-voided attribute matching
	 * <em>any</em> of them; an empty map therefore matches no visits.
	 */
	private Predicate[] getVisitPredicates(CriteriaBuilder cb, CriteriaQuery<?> cq, Root<Visit> root,
	        VisitSearchCriteria criteria) {
		List<Predicate> predicates = new ArrayList<>();

		if (criteria.getVisitTypes() != null && !criteria.getVisitTypes().isEmpty()) {
			predicates.add(root.get("visitType").in(criteria.getVisitTypes()));
		}
		if (criteria.getPatients() != null && !criteria.getPatients().isEmpty()) {
			predicates.add(root.get("patient").in(criteria.getPatients()));
		}
		if (criteria.getLocations() != null && !criteria.getLocations().isEmpty()) {
			predicates.add(root.get("location").in(criteria.getLocations()));
		}
		if (criteria.getIndications() != null && !criteria.getIndications().isEmpty()) {
			predicates.add(root.get("indication").in(criteria.getIndications()));
		}
		if (criteria.getMinStartDatetime() != null) {
			predicates.add(cb.greaterThanOrEqualTo(root.get("startDatetime"), criteria.getMinStartDatetime()));
		}
		if (criteria.getMaxStartDatetime() != null) {
			predicates.add(cb.lessThanOrEqualTo(root.get("startDatetime"), criteria.getMaxStartDatetime()));
		}

		if (!criteria.isIncludeInactive()) {
			predicates.add(cb.or(cb.isNull(root.get("stopDatetime")), cb.greaterThan(root.get("stopDatetime"), new Date())));
		} else {
			if (criteria.getMinEndDatetime() != null) {
				predicates.add(cb.or(cb.isNull(root.get("stopDatetime")),
				    cb.greaterThanOrEqualTo(root.get("stopDatetime"), criteria.getMinEndDatetime())));
			}
			if (criteria.getMaxEndDatetime() != null) {
				predicates.add(cb.lessThanOrEqualTo(root.get("stopDatetime"), criteria.getMaxEndDatetime()));
			}
		}

		if (!criteria.isIncludeVoided()) {
			predicates.add(cb.isFalse(root.get("voided")));
		}

		Map<VisitAttributeType, String> serializedAttributeValues = criteria.getSerializedAttributeValues();
		if (serializedAttributeValues != null) {
			Subquery<Integer> subquery = cq.subquery(Integer.class);
			Root<VisitAttribute> attribute = subquery.from(VisitAttribute.class);

			List<Predicate> anyValueMatches = new ArrayList<>();
			for (Map.Entry<VisitAttributeType, String> entry : serializedAttributeValues.entrySet()) {
				anyValueMatches.add(cb.and(cb.equal(attribute.get("attributeType"), entry.getKey()),
				    cb.equal(attribute.get("valueReference"), entry.getValue())));
			}

			subquery.select(attribute.get("owner").get("visitId")).where(cb.isFalse(attribute.get("voided")),
			    cb.or(anyValueMatches.toArray(new Predicate[0])));
			predicates.add(root.get("visitId").in(subquery));
		}

		return predicates.toArray(new Predicate[0]);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getAllVisitAttributeTypes()
	 */
	@Override
	@Transactional(readOnly = true)
	public List<VisitAttributeType> getAllVisitAttributeTypes() {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<VisitAttributeType> cq = cb.createQuery(VisitAttributeType.class);
		cq.from(VisitAttributeType.class);

		return session.createQuery(cq).getResultList();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitAttributeType(java.lang.Integer)
	 */
	@Override
	@Transactional(readOnly = true)
	public VisitAttributeType getVisitAttributeType(Integer id) {
		return getCurrentSession().get(VisitAttributeType.class, id);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitAttributeTypeByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public VisitAttributeType getVisitAttributeTypeByUuid(String uuid) {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, VisitAttributeType.class, uuid);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#saveVisitAttributeType(org.openmrs.VisitAttributeType)
	 */
	@Override
	@Transactional
	public VisitAttributeType saveVisitAttributeType(VisitAttributeType visitAttributeType) {
		return HibernateUtil.saveOrUpdate(getCurrentSession(), visitAttributeType);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#deleteVisitAttributeType(org.openmrs.VisitAttributeType)
	 */
	@Override
	@Transactional
	public void deleteVisitAttributeType(VisitAttributeType visitAttributeType) {
		getCurrentSession().remove(visitAttributeType);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getVisitAttributeByUuid(java.lang.String)
	 */
	@Override
	@Transactional(readOnly = true)
	public VisitAttribute getVisitAttributeByUuid(String uuid) {
		return HibernateUtil.getUniqueEntityByUUID(sessionFactory, VisitAttribute.class, uuid);
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getNextVisit(Visit, Collection, Date)
	 */
	@Override
	public Visit getNextVisit(Visit previousVisit, Collection<VisitType> visitTypes, Date maximumStartDate) {
		Session session = sessionFactory.getCurrentSession();
		CriteriaBuilder cb = session.getCriteriaBuilder();
		CriteriaQuery<Visit> cq = cb.createQuery(Visit.class);
		Root<Visit> root = cq.from(Visit.class);

		List<Predicate> predicates = new ArrayList<>();

		predicates.add(cb.isFalse(root.get("voided")));
		predicates.add(cb.greaterThan(root.get("visitId"), (previousVisit != null) ? previousVisit.getVisitId() : 0));
		predicates.add(cb.isNull(root.get("stopDatetime")));

		if (maximumStartDate != null) {
			predicates.add(cb.lessThanOrEqualTo(root.get("startDatetime"), maximumStartDate));
		}

		if (CollectionUtils.isNotEmpty(visitTypes)) {
			predicates.add(root.get("visitType").in(visitTypes));
		}

		cq.where(predicates.toArray(new Predicate[] {})).orderBy(cb.asc(root.get("visitId")));

		return session.createQuery(cq).setMaxResults(1).uniqueResult();
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getSavedStartDatetime(Visit)
	 */
	@Override
	@Transactional(readOnly = true)
	public Date getSavedStartDatetime(Visit visit) {
		return getSavedDatetime(visit, "startDatetime");
	}

	/**
	 * @see org.openmrs.api.db.VisitDAO#getSavedStopDatetime(Visit)
	 */
	@Override
	@Transactional(readOnly = true)
	public Date getSavedStopDatetime(Visit visit) {
		return getSavedDatetime(visit, "stopDatetime");
	}

	private Date getSavedDatetime(Visit visit, String attribute) {
		if (visit.getVisitId() == null) {
			return null;
		}

		Session session = getCurrentSession();
		// In FlushMode.AUTO, Hibernate writes pending changes to the database before running a query
		// they could affect. If the Visit has unflushed changes, this query would then read those
		// changes back instead of the stored value. Switching to MANUAL for the query leaves them
		// pending, so the query returns what the database held before them.
		FlushMode previousFlushMode = session.getHibernateFlushMode();
		session.setHibernateFlushMode(FlushMode.MANUAL);
		try {
			CriteriaBuilder cb = session.getCriteriaBuilder();
			CriteriaQuery<Date> cq = cb.createQuery(Date.class);
			Root<Visit> root = cq.from(Visit.class);
			// Select only the attribute, never the Visit entity. Selecting the entity would return the
			// instance already in the session, including its unsaved edits.
			cq.select(root.get(attribute));
			cq.where(cb.equal(root.get("visitId"), visit.getVisitId()));

			return JpaUtils.getSingleResultOrNull(session.createQuery(cq));
		} finally {
			session.setHibernateFlushMode(previousFlushMode);
		}
	}

}
