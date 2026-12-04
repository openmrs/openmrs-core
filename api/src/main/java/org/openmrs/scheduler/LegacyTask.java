/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.scheduler;

import java.util.Date;

import org.openmrs.api.context.Context;
import org.openmrs.api.context.UserContext;
import org.openmrs.util.OpenmrsClassLoader;
import org.openmrs.util.PrivilegeConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Used internally to run legacy tasks.
 * 
 * @since 2.9.0
 */
@Component
public class LegacyTask implements TaskHandler<TaskDefinition> {
	
	private static final Logger log = LoggerFactory.getLogger(LegacyTask.class);
	
	@Override
	public void execute(TaskDefinition taskData, TaskContext taskContext) throws Exception {
		Class<?> taskClass;
		try {
			taskClass = OpenmrsClassLoader.getInstance().loadClass(taskData.getTaskClass());
		} catch (ClassNotFoundException e) {
			throw new TaskException("Task class " + taskData.getTaskClass() + " not found", false);
		}
		Object instance = taskClass.getDeclaredConstructor().newInstance();

		if (instance instanceof Task) {
			Task task = (Task) instance;
			task.initialize(taskData);
			// A task that opens and closes its own session clears this thread's user context with it, because
			// closeSession() clears it whether or not the session it was paired with is the outermost one.
			// Hold on to the context rather than leaving recordExecution to whatever the task left behind.
			UserContext userContext = Context.isSessionOpen() ? Context.getUserContext() : null;
			try {
				task.execute();
			}
			finally {
				if (userContext != null) {
					Context.setUserContext(userContext);
				}
				recordExecution(taskData);
			}
		} else {
			throw new TaskException("Task class " + taskData.getTaskClass()
					+ " must implement Task", false);
		}
	}
	
	/**
	 * Records the run in {@code scheduler_task_config.last_execution_time}, as the timer-based scheduler
	 * did before 2.9.0. It is the column administrators read to tell a task that is running from one that
	 * has stopped, so it records every attempt, including a run that failed.
	 * <p>
	 * The definition is re-read rather than taken from the job payload, which was serialized when the task
	 * was registered and would write back whatever its configuration was at that point.
	 */
	@SuppressWarnings("deprecation")
	private static void recordExecution(TaskDefinition taskData) {
		// Everything here is inside the catch, the privilege calls included: this runs in a finally, where an
		// exception of its own would mask the task's.
		try {
			// The save below commits the session the task ran in, so drop whatever the task changed and did
			// not save itself: closing the session discarded it before 2.9.0, and bookkeeping must not be
			// what writes a half-finished change.
			Context.clearSession();
			// a task runs as whoever scheduled it, who need not be able to manage the scheduler
			Context.addProxyPrivilege(PrivilegeConstants.MANAGE_SCHEDULER);
			try {
				SchedulerService schedulerService = Context.getSchedulerService();
				// the only accessor that returns the definition rather than the JobRunr job
				TaskDefinition current = schedulerService.getTaskByUuid(taskData.getUuid());
				if (current == null) {
					log.debug("Task [{}] is gone; not recording its last execution time", taskData.getUuid());
					return;
				}
				current.setLastExecutionTime(new Date());
				schedulerService.saveTaskDefinition(current);
			}
			finally {
				Context.removeProxyPrivilege(PrivilegeConstants.MANAGE_SCHEDULER);
			}
		}
		catch (Exception e) {
			// never fail a task, or mask its own failure, over bookkeeping
			log.warn("Failed to record the last execution time of task {} [{}]", taskData.getName(),
			    taskData.getUuid(), e);
		}
	}
}
