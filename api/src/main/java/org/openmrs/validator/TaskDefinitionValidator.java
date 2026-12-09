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

import org.openmrs.annotation.Handler;
import org.openmrs.scheduler.SchedulerService;
import org.openmrs.scheduler.TaskDefinition;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;

/**
 * Checks a {@link TaskDefinition} against what the scheduler is able to register, so an unusable
 * schedule is refused on save rather than saved and then found unschedulable at the next startup.
 * <p>
 * Deliberately separate from {@link SchedulerFormValidator}: the legacy UI's scheduler form registers
 * that one as its own validator and Spring runs it on binding, while the form's repeat interval is
 * still the number the administrator typed and has not yet been multiplied by the unit beside it. A
 * task entered as "1 days" would be rejected there for an interval of 1 second. Every validator
 * registered for {@code TaskDefinition} runs on save, where the value is in seconds, so this one does
 * its checking there and the form keeps working.
 *
 * @since 2.9.0
 */
@Handler(supports = { TaskDefinition.class }, order = 50)
public class TaskDefinitionValidator implements Validator {

	@Override
	public boolean supports(Class<?> c) {
		return TaskDefinition.class.equals(c);
	}

	/**
	 * @see org.springframework.validation.Validator#validate(java.lang.Object,
	 *      org.springframework.validation.Errors)
	 * <strong>Should</strong> fail validation if the repeat interval is shorter than the scheduler supports
	 * <strong>Should</strong> fail validation if the repeat interval is longer than the scheduler supports
	 * <strong>Should</strong> pass validation if the task does not repeat
	 */
	@Override
	public void validate(Object obj, Errors errors) {
		if (!(obj instanceof TaskDefinition)) {
			return;
		}

		// zero means the task runs once, which needs no interval at all
		Long repeatInterval = ((TaskDefinition) obj).getRepeatInterval();
		if (repeatInterval != null && repeatInterval > 0
		        && (repeatInterval < SchedulerService.MIN_REPEAT_INTERVAL_SECONDS
		                || repeatInterval > SchedulerService.MAX_REPEAT_INTERVAL_SECONDS)) {
			errors.rejectValue("repeatInterval", "Scheduler.taskForm.repeatIntervalOutOfRange",
			    new Object[] { repeatInterval, SchedulerService.MIN_REPEAT_INTERVAL_SECONDS,
			            SchedulerService.MAX_REPEAT_INTERVAL_SECONDS },
			    "Repeat interval must be between " + SchedulerService.MIN_REPEAT_INTERVAL_SECONDS + " and "
			            + SchedulerService.MAX_REPEAT_INTERVAL_SECONDS + " seconds");
		}
	}
}
