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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.openmrs.scheduler.SchedulerService;
import org.openmrs.scheduler.TaskDefinition;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.validation.BindException;
import org.springframework.validation.Errors;

/**
 * Tests methods on the {@link SchedulerFormValidator} class.
 */
public class SchedulerFormValidatorTest extends BaseContextSensitiveTest {
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfNameIsNullOrEmptyOrWhitespace() {
		TaskDefinition def = new TaskDefinition();
		def.setName(null);
		def.setRepeatInterval(3600000L);
		def.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("name"));
		
		def.setName("");
		errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("name"));
		
		def.setName(" ");
		errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("name"));
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfTaskClassIsEmptyOrWhitespace() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("taskClass"));
		
		def.setTaskClass(" ");
		errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("taskClass"));
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfRepeatIntervalIsNullOrEmptyOrWhitespace() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		def.setRepeatInterval(null);
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("repeatInterval"));
		
		def.setTaskClass(" ");
		errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		assertTrue(errors.hasFieldErrors("repeatInterval"));
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfClassIsNotInstanceOfTask() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("org.openmrs.Obs");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertTrue(errors.hasFieldErrors("taskClass"));
		assertEquals("Scheduler.taskForm.classDoesNotImplementTask", errors.getFieldError("taskClass").getCode());
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfClassIsNotAccessible() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("???"); //TODO: Find a way to trigger an IllegalAccessException
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertTrue(errors.hasFieldErrors("taskClass"));
		assertEquals("Scheduler.taskForm.classNotFoundException", errors.getFieldError("taskClass").getCode());
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfClassCannotBeInstantiated() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("org.openmrs.BaseOpenmrsData");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertTrue(errors.hasFieldErrors("taskClass"));
		assertEquals("Scheduler.taskForm.instantiationException", errors.getFieldError("taskClass").getCode());
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfClassNotFound() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("org.openmrs.ScaryRobot");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertTrue(errors.hasFieldErrors("taskClass"));
		assertEquals("Scheduler.taskForm.classNotFoundException", errors.getFieldError("taskClass").getCode());
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldPassValidationIfAllRequiredFieldsHaveProperValues() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertFalse(errors.hasErrors());
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldPassValidationIfFieldLengthsAreCorrect() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setRepeatInterval(3600000L);
		def.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		def.setDescription("description");
		def.setStartTimePattern("startTimePattern");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertFalse(errors.hasErrors());
	}
	
	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfFieldLengthsAreNotCorrect() {
		TaskDefinition def = new TaskDefinition();
		def
		        .setName("too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text");
		def.setRepeatInterval(3600000L);
		def
		        .setTaskClass("too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text");
		def
		        .setDescription("too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text");
		def
		        .setStartTimePattern("too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text too long text");
		
		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);
		
		assertTrue(errors.hasFieldErrors("name"));
		assertTrue(errors.hasFieldErrors("taskClass"));
		assertTrue(errors.hasFieldErrors("description"));
		assertTrue(errors.hasFieldErrors("startTimePattern"));
	}

	/**
	 * An interval the scheduler cannot register must be refused where it is entered, not saved and then
	 * found unschedulable at the next startup.
	 *
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfRepeatIntervalIsShorterThanTheSupportedMinimum() {
		TaskDefinition def = validTask();
		def.setRepeatInterval(SchedulerService.MIN_REPEAT_INTERVAL_SECONDS - 1);

		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);

		assertTrue(errors.hasFieldErrors("repeatInterval"));
	}

	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldFailValidationIfRepeatIntervalIsLongerThanTheSupportedMaximum() {
		TaskDefinition def = validTask();
		// the value from the defect report, about 63 years
		def.setRepeatInterval(1999999999L);

		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);

		assertTrue(errors.hasFieldErrors("repeatInterval"));
	}

	/**
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldPassValidationForTheSupportedRepeatIntervalBounds() {
		for (long interval : new long[] { SchedulerService.MIN_REPEAT_INTERVAL_SECONDS,
		        SchedulerService.MAX_REPEAT_INTERVAL_SECONDS }) {
			TaskDefinition def = validTask();
			def.setRepeatInterval(interval);

			Errors errors = new BindException(def, "def");
			new SchedulerFormValidator().validate(def, errors);

			assertFalse(errors.hasFieldErrors("repeatInterval"), "rejected an interval of " + interval + "s");
		}
	}

	/**
	 * Zero means "run once", which the scheduler supports and the range check must not reject.
	 *
	 * @see SchedulerFormValidator#validate(Object,Errors)
	 */
	@Test
	public void validate_shouldPassValidationForATaskThatDoesNotRepeat() {
		TaskDefinition def = validTask();
		def.setRepeatInterval(0L);

		Errors errors = new BindException(def, "def");
		new SchedulerFormValidator().validate(def, errors);

		assertFalse(errors.hasFieldErrors("repeatInterval"));
	}

	private TaskDefinition validTask() {
		TaskDefinition def = new TaskDefinition();
		def.setName("Chores");
		def.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		return def;
	}
}
