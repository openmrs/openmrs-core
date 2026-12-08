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

import org.junit.jupiter.api.Test;
import org.openmrs.api.ValidationException;
import org.openmrs.scheduler.SchedulerService;
import org.openmrs.scheduler.TaskDefinition;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.validation.BindException;
import org.springframework.validation.Errors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests methods on the {@link TaskDefinitionValidator} class.
 */
public class TaskDefinitionValidatorTest extends BaseContextSensitiveTest {

	/**
	 * @see TaskDefinitionValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfRepeatIntervalIsShorterThanTheSupportedMinimum() {
		TaskDefinition def = task(SchedulerService.MIN_REPEAT_INTERVAL_SECONDS - 1);

		Errors errors = new BindException(def, "def");
		new TaskDefinitionValidator().validate(def, errors);

		assertTrue(errors.hasFieldErrors("repeatInterval"));
	}

	/**
	 * @see TaskDefinitionValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfRepeatIntervalIsLongerThanTheSupportedMaximum() {
		// the value from the defect report, about 63 years
		TaskDefinition def = task(1999999999L);

		Errors errors = new BindException(def, "def");
		new TaskDefinitionValidator().validate(def, errors);

		assertTrue(errors.hasFieldErrors("repeatInterval"));
	}

	/**
	 * @see TaskDefinitionValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldPassValidationForTheSupportedRepeatIntervalBounds() {
		for (long interval : new long[] { SchedulerService.MIN_REPEAT_INTERVAL_SECONDS,
		        SchedulerService.MAX_REPEAT_INTERVAL_SECONDS }) {
			TaskDefinition def = task(interval);

			Errors errors = new BindException(def, "def");
			new TaskDefinitionValidator().validate(def, errors);

			assertFalse(errors.hasFieldErrors("repeatInterval"), "rejected an interval of " + interval + "s");
		}
	}

	/**
	 * Zero means "run once", which the scheduler supports and the range check must not reject.
	 *
	 * @see TaskDefinitionValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldPassValidationForATaskThatDoesNotRepeat() {
		TaskDefinition def = task(0L);

		Errors errors = new BindException(def, "def");
		new TaskDefinitionValidator().validate(def, errors);

		assertFalse(errors.hasFieldErrors("repeatInterval"));
	}

	/**
	 * The point of the separate validator: every validator registered for the type runs on save, so an
	 * interval the scheduler cannot register is refused there even though the legacy UI's form validator
	 * no longer checks it.
	 */
	@Test
	public void validate_shouldBeRunByValidateUtilSoAnUnusableIntervalCannotBeSaved() {
		TaskDefinition def = task(1L);

		ValidationException failure = assertThrows(ValidationException.class, () -> ValidateUtil.validate(def));

		assertTrue(failure.getMessage().contains("repeatInterval"), failure.getMessage());
	}

	/**
	 * @see TaskDefinitionValidator#supports(Class)
	 */
	@Test
	public void supports_shouldSupportTaskDefinitionOnly() {
		assertTrue(new TaskDefinitionValidator().supports(TaskDefinition.class));
		assertFalse(new TaskDefinitionValidator().supports(Object.class));
	}

	private TaskDefinition task(long repeatIntervalSeconds) {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		def.setRepeatInterval(repeatIntervalSeconds);
		return def;
	}
}
