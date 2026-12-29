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

import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Objects;

import org.openmrs.Encounter;
import org.openmrs.Patient;
import org.openmrs.Visit;
import org.openmrs.annotation.Handler;
import org.openmrs.api.context.Context;
import org.openmrs.parameter.VisitSearchCriteria;
import org.openmrs.parameter.VisitSearchCriteriaBuilder;
import org.openmrs.util.OpenmrsConstants;
import org.openmrs.util.OpenmrsUtil;
import org.springframework.validation.Errors;
import org.springframework.validation.ValidationUtils;
import org.springframework.validation.Validator;

/**
 * Validator for the {@link Visit} class.
 *
 * @since 1.9
 */
@Handler(supports = { Visit.class }, order = 50)
public class VisitValidator extends BaseCustomizableValidator implements Validator {

	private static final double ESTIMATED_BIRTHDATE_ERROR_MARGIN = -0.5;

	private static final int ESTIMATED_BIRTHDATE_ERROR_MARGIN_MINIMUM_YEARS = -1;

	/**
	 * @see org.springframework.validation.Validator#supports(java.lang.Class)
	 */
	@Override
	public boolean supports(Class<?> clazz) {
		return Visit.class.isAssignableFrom(clazz);
	}

	/**
	 * <p>
	 * <strong>Should</strong> accept a visit that has the right number of attribute occurrences<br/>
	 * <strong>Should</strong> reject a visit if it has fewer than min occurs of an attribute<br/>
	 * <strong>Should</strong> reject a visit if it has more than max occurs of an attribute<br/>
	 * <strong>Should</strong> fail if patient is not set<br/>
	 * <strong>Should</strong> fail if visit type is not set<br/>
	 * <strong>Should</strong> fail if startDatetime is not set<br/>
	 * <strong>Should</strong> fail if the endDatetime is before the startDatetime<br/>
	 * <strong>Should</strong> fail if the startDatetime is after any encounter<br/>
	 * <strong>Should</strong> fail if the stopDatetime is before any encounter<br/>
	 * <strong>Should</strong> fail if an attribute is bad<br/>
	 * <strong>Should</strong> reject a visit if startDateTime is equal to startDateTime of another
	 * visit of the same patient<br/>
	 * <strong>Should</strong> reject a visit if startDateTime falls into another visit of the same
	 * patient<br/>
	 * <strong>Should</strong> reject a visit if stopDateTime falls into another visit of the same
	 * patient<br/>
	 * <strong>Should</strong> reject a visit if it contains another visit of the same patient<br/>
	 * <strong>Should</strong> accept a visit if startDateTime is equal to startDateTime of another
	 * voided visit of the same patient<br/>
	 * <strong>Should</strong> accept a visit if startDateTime falls into another voided visit of the
	 * same patient<br/>
	 * <strong>Should</strong> accept a visit if stopDateTime falls into another voided visit of the
	 * same patient<br/>
	 * <strong>Should</strong> accept a visit if it contains another voided visit of the same
	 * patient<br/>
	 * <strong>Should</strong> not reject on visit overlap when ending the loaded visit<br/>
	 * <strong>Should</strong> reject on visit overlap when ending the loaded visit with start
	 * changed<br/>
	 * <strong>Should</strong> pass validation if field lengths are correct<br/>
	 * <strong>Should</strong> fail validation if field lengths are not correct
	 *
	 * @see org.springframework.validation.Validator#validate(java.lang.Object,
	 *      org.springframework.validation.Errors)
	 */
	@Override
	public void validate(Object target, Errors errors) {
		Visit visit = (Visit) target;

		// We skip checking if this visit overlaps with another visit when a save only ends an active visit
		// (see onlyChangeIsEndingActiveVisit below). We need the visit as stored in the database to know if
		// we're only ending an active visit because this object may have been modified in memory and not yet
		// written to the database. We read it early here because the validator's other queries could make
		// Hibernate write this visit's pending changes first. And we only read it when the overlap check would
		// use it, because otherwise the read is wasted work on every visit save, and it requires the Get
		// Visits privilege.
		Visit savedVisit = null;
		if (visit.getId() != null && visit.getStopDatetime() != null && disallowOverlappingVisits()) {
			savedVisit = Context.getVisitService().getSavedVisit(visit);
		}

		ValidationUtils.rejectIfEmpty(errors, "patient", "Visit.error.patient.required");
		ValidationUtils.rejectIfEmpty(errors, "visitType", "Visit.error.visitType.required");
		ValidationUtils.rejectIfEmpty(errors, "startDatetime", "Visit.error.startDate.required");
		if (visit.getStartDatetime() != null
		        && OpenmrsUtil.compareWithNullAsLatest(visit.getStartDatetime(), visit.getStopDatetime()) > 0) {
			errors.rejectValue("stopDatetime", "Visit.error.endDateBeforeStartDate");
		}

		//If this is not a new visit, validate based on its existing encounters.
		if (visit.getId() != null) {
			Date startDateTime = visit.getStartDatetime();
			Date stopDateTime = visit.getStopDatetime();

			List<Encounter> encounters = Context.getEncounterService().getEncountersByVisit(visit, false);
			for (Encounter encounter : encounters) {
				if (encounter.getEncounterDatetime().before(startDateTime)) {
					errors.rejectValue("startDatetime", "Visit.encountersCannotBeBeforeStartDate",
					    "This visit has encounters whose dates cannot be before the start date of the visit.");
					break;
				} else if (stopDateTime != null && encounter.getEncounterDatetime().after(stopDateTime)) {
					errors.rejectValue("stopDatetime", "Visit.encountersCannotBeAfterStopDate",
					    "This visit has encounters whose dates cannot be after the stop date of the visit.");
					break;
				}
			}
		}

		ValidateUtil.validateFieldLengths(errors, target.getClass(), "voidReason");

		// check attributes
		super.validateAttributes(visit, errors, Context.getVisitService().getAllVisitAttributeTypes());

		// Skipping validation if the patient is not set or not yet persisted
		boolean nonExistingPatient = visit.getPatient() == null || visit.getPatient().getId() == null;

		// Skipping the overlap check when a save only ends an active visit, so that a visit which already
		// overlaps another one can still be ended (TRUNK-6278). Ending an active visit only shortens it, so
		// it cannot start overlapping another visit of the same patient. That holds only while the save
		// changes nothing else that the overlap check uses:
		// - the patient: the visit has never been checked against another patient's visits
		// - the start: a different start can cover time the visit did not cover before
		// - the voided flag: while a visit is voided, other visits' overlap checks ignore it, so its
		//   overlaps were never refused, and unvoiding it brings them back
		// If the overlap check starts using another field, require that field to be unchanged here too.
		boolean onlyChangeIsEndingActiveVisit = false;
		if (savedVisit != null) {
			boolean wasActive = savedVisit.getStopDatetime() == null;
			boolean isBeingEnded = visit.getStopDatetime() != null;
			boolean patientIsUnchanged = savedVisit.getPatient() != null && visit.getPatient() != null
			        && Objects.equals(savedVisit.getPatient().getPatientId(), visit.getPatient().getPatientId());
			boolean startIsUnchanged = savedVisit.getStartDatetime() != null && visit.getStartDatetime() != null
			        && OpenmrsUtil.compare(savedVisit.getStartDatetime(), visit.getStartDatetime()) == 0;
			boolean wasNotVoided = !Boolean.TRUE.equals(savedVisit.getVoided());
			onlyChangeIsEndingActiveVisit = wasActive && isBeingEnded && patientIsUnchanged && startIsUnchanged
			        && wasNotVoided;
		}

		// check for overlapping visits
		if (!nonExistingPatient && disallowOverlappingVisits() && !onlyChangeIsEndingActiveVisit) {
			VisitSearchCriteria visitSearchCriteria = new VisitSearchCriteriaBuilder().patient(visit.getPatient())
			        .maxStartDatetime(visit.getStopDatetime()).minEndDatetime(visit.getStartDatetime()).includeVoided(false)
			        .includeInactive(true).build();

			List<Visit> overLappingVisits = Context.getVisitService().getVisits(visitSearchCriteria);

			boolean overlappingSameVisit = overLappingVisits.size() == 1
			        && overLappingVisits.get(0).getId().equals(visit.getId());

			if (!overlappingSameVisit && !overLappingVisits.isEmpty()) {
				errors.rejectValue("startDatetime", "Visit.visitCannotOverlapAnotherVisitOfTheSamePatient",
				    "This visit overlaps with another visit of the same patient.");
			}
		}

		validateVisitStartedBeforePatientBirthdate(visit, errors);
	}

	/*
	 * Convenience method to make the code more readable.
	 */
	private boolean disallowOverlappingVisits() {
		return !allowOverlappingVisits();
	}

	private boolean allowOverlappingVisits() {
		return Boolean.parseBoolean(Context.getAdministrationService()
		        .getGlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_ALLOW_OVERLAPPING_VISITS, "true"));
	}

	private void validateVisitStartedBeforePatientBirthdate(Visit visit, Errors errors) {
		if (visit.getPatient() == null || visit.getPatient().getBirthdate() == null || visit.getStartDatetime() == null) {
			return;
		}

		if (visit.getStartDatetime().before(getPatientBirthdateAdjustedIfEstimated(visit.getPatient()))) {
			errors.rejectValue("startDatetime", "Visit.startDateCannotFallBeforeTheBirthDateOfTheSamePatient",
			    "This visit has a start date that falls before the birthdate of the same patient.");
		}
	}

	private Date getPatientBirthdateAdjustedIfEstimated(Patient patient) {
		Date birthday = patient.getBirthdate();

		if (patient.getBirthdateEstimated()) {
			Calendar cal = Calendar.getInstance();
			cal.setTime(birthday);
			cal.add(Calendar.YEAR, calculateGracePeriodInYears(patient.getAge()));
			birthday = cal.getTime();
		}

		return birthday;
	}

	private int calculateGracePeriodInYears(int age) {
		return Math.min(ESTIMATED_BIRTHDATE_ERROR_MARGIN_MINIMUM_YEARS,
		    (int) Math.ceil(age * ESTIMATED_BIRTHDATE_ERROR_MARGIN));
	}
}
