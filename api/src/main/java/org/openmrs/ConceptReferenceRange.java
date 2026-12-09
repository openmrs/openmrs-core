/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.envers.Audited;
import org.hibernate.search.mapper.pojo.mapping.definition.annotation.DocumentId;

/**
 * A concept reference range defines the acceptable numeric values/ranges of a
 * {@link ConceptNumeric} for specific factors such as age, gender, e.t.c.
 * <p>
 * The criteria is used to evaluate if certain attributes of a patient meet a certain factor range.
 * For example, if criteria is of factor age(say age between 1-5), then the ranges only apply for
 * this age group.
 * </p>
 *
 * @since 2.7.0
 */
@Audited
@Entity
@Table(name = "concept_reference_range")
@Cacheable
@Cache(usage = CacheConcurrencyStrategy.READ_WRITE)
public class ConceptReferenceRange extends BaseReferenceRange implements OpenmrsObject {

	private static final long serialVersionUID = 47329L;

	@DocumentId
	@Id
	@Column(name = "concept_reference_range_id")
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Integer conceptReferenceRangeId;

	@Column(name = "criteria", length = 65535)
	private String criteria;

	@Column(name = "priority")
	private Integer priority;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "concept_id", nullable = false)
	private ConceptNumeric conceptNumeric;

	public ConceptReferenceRange() {
	}

	/**
	 * Gets id of conceptReferenceRange
	 *
	 * @return Returns the ConceptReferenceRangeId.
	 */
	public Integer getConceptReferenceRangeId() {
		return conceptReferenceRangeId;
	}

	/**
	 * Sets conceptReferenceRangeId
	 *
	 * @param conceptReferenceRangeId The conceptReferenceRangeId to set.
	 */
	public void setConceptReferenceRangeId(Integer conceptReferenceRangeId) {
		this.conceptReferenceRangeId = conceptReferenceRangeId;
	}

	/**
	 * Gets the criteria of conceptReferenceRange
	 *
	 * @return criteria
	 */
	public String getCriteria() {
		return this.criteria;
	}

	/**
	 * Sets the criteria of conceptReferenceRange
	 *
	 * @param criteria the criteria to set
	 */
	public void setCriteria(String criteria) {
		this.criteria = criteria;
	}

	/**
	 * Gets the priority of this reference range.
	 * <p>
	 * When several ranges match a patient, only those with the highest priority are used, and ties
	 * between them are merged with the legacy "strictest bounds" logic. Ranges without a priority are
	 * ignored as soon as any matching range has one; if none does, all matching ranges are merged the
	 * legacy way. The winning range is used as is: a bound it leaves empty, such as hiCritical or
	 * hiAbsolute, is not taken from a lower-priority range.
	 *
	 * @return the priority, or null if not set
	 * @since 3.0.0
	 */
	public Integer getPriority() {
		return priority;
	}

	/**
	 * Sets the priority of this reference range.
	 *
	 * @param priority the priority to set
	 * @since 3.0.0
	 */
	public void setPriority(Integer priority) {
		this.priority = priority;
	}

	/**
	 * Gets conceptNumeric of conceptReferenceRange
	 *
	 * @return Returns the ConceptNumeric.
	 */
	public ConceptNumeric getConceptNumeric() {
		return conceptNumeric;
	}

	/**
	 * Sets conceptNumeric
	 *
	 * @param conceptNumeric concept to set.
	 */
	public void setConceptNumeric(ConceptNumeric conceptNumeric) {
		this.conceptNumeric = conceptNumeric;
	}

	/**
	 * @see org.openmrs.OpenmrsObject#getId()
	 */
	@Override
	public Integer getId() {
		return getConceptReferenceRangeId();
	}

	/**
	 * @see org.openmrs.OpenmrsObject#setId(java.lang.Integer)
	 */
	@Override
	public void setId(Integer id) {
		setConceptReferenceRangeId(id);
	}
}
