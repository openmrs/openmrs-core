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
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.openmrs.api.APIException;
import org.openmrs.api.context.Context;
import org.openmrs.scheduler.tasks.AbstractTask;
import org.openmrs.scheduler.tasks.HelloWorldTask;
import org.openmrs.util.PrivilegeConstants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

public class LegacyTaskTest {
	
	private final SchedulerService schedulerService = mock(SchedulerService.class);
	
	/**
	 * {@code last_execution_time} is the column administrators read to tell a task that is still running
	 * from one that has stopped. Nothing wrote it under the JobRunr scheduler.
	 */
	@Test
	public void execute_shouldRecordTheRunOnTheTaskDefinition() throws Exception {
		TaskDefinition task = task(HelloWorldTask.class);

		execute(task);

		verify(schedulerService).recordLastExecutionTime(eq(task.getUuid()), any(Date.class));
		// only that column is written, so a configuration change made since the task was registered, and
		// anything the run itself left unsaved, survive the recording
		verify(schedulerService, never()).saveTaskDefinition(any(TaskDefinition.class));
	}
	
	/**
	 * A task runs as whoever scheduled it, who need not be able to manage the scheduler.
	 */
	@Test
	public void execute_shouldRecordTheRunWithoutTheTasksOwnPrivileges() throws Exception {
		TaskDefinition task = task(HelloWorldTask.class);

		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(Context::getSchedulerService).thenReturn(schedulerService);
			
			new LegacyTask().execute(task, mock(TaskContext.class));
			
			context.verify(() -> Context.addProxyPrivilege(PrivilegeConstants.MANAGE_SCHEDULER));
			context.verify(() -> Context.removeProxyPrivilege(PrivilegeConstants.MANAGE_SCHEDULER));
		}
	}
	
	@Test
	public void execute_shouldRecordARunThatFailed() {
		TaskDefinition task = task(FailingTask.class);

		APIException failure = assertThrows(APIException.class, () -> execute(task));

		assertEquals("the task itself failed", failure.getMessage());
		verify(schedulerService).recordLastExecutionTime(eq(task.getUuid()), any(Date.class));
	}
	
	/**
	 * The recording runs in a finally, so anything it throws would swallow the reason the task failed.
	 */
	@Test
	public void execute_shouldNotMaskTheTasksOwnFailureWhenItCannotBeRecorded() {
		TaskDefinition task = task(FailingTask.class);
		
		APIException failure = assertThrows(APIException.class, () -> {
			try (MockedStatic<Context> context = mockStatic(Context.class)) {
				context.when(Context::getSchedulerService).thenReturn(schedulerService);
				context.when(() -> Context.addProxyPrivilege(anyString()))
				        .thenThrow(new APIException("A user context must first be passed to setUserContext()"));
				
				new LegacyTask().execute(task, mock(TaskContext.class));
			}
		});
		
		assertEquals("the task itself failed", failure.getMessage());
	}
	
	@Test
	public void execute_shouldNotFailATaskWhoseRunCouldNotBeRecorded() throws Exception {
		TaskDefinition task = task(HelloWorldTask.class);
		doThrow(new APIException("no scheduler")).when(schedulerService)
		        .recordLastExecutionTime(anyString(), any(Date.class));

		execute(task);
	}
	
	private void execute(TaskDefinition task) throws Exception {
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(Context::getSchedulerService).thenReturn(schedulerService);
			new LegacyTask().execute(task, mock(TaskContext.class));
		}
	}
	
	private TaskDefinition task(Class<? extends Task> taskClass) {
		TaskDefinition task = new TaskDefinition();
		task.setUuid(UUID.randomUUID().toString());
		task.setName(taskClass.getSimpleName());
		task.setTaskClass(taskClass.getName());
		return task;
	}
	
	public static class FailingTask extends AbstractTask {
		
		@Override
		public void execute() {
			throw new APIException("the task itself failed");
		}
	}
}
