/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.scheduler.jobrunr;

import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import org.jobrunr.jobs.Job;
import org.jobrunr.jobs.JobId;
import org.jobrunr.jobs.lambdas.JobRequest;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.jobrunr.scheduling.JobScheduler;
import org.jobrunr.server.BackgroundJobServer;
import org.jobrunr.storage.StorageProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openmrs.scheduler.RecurringTaskDetails;
import org.openmrs.scheduler.TaskDefinition;
import org.openmrs.scheduler.db.SchedulerDAO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobRunrSchedulerServiceTest {

	private final BackgroundJobServer server = mock(BackgroundJobServer.class);

	private final JobRunrServerLifecycle lifecycle = new JobRunrServerLifecycle(server);

	private final JobRunrSchedulerService schedulerService = new JobRunrSchedulerService(mock(StorageProvider.class),
	        mock(JobRequestScheduler.class), mock(JobScheduler.class), mock(SchedulerDAO.class));

	@BeforeEach
	public void setJobRunrServerLifecycle() {
		schedulerService.setJobRunrServerLifecycle(lifecycle);
	}

	@AfterEach
	public void clearDeferral() {
		new JobRunrServerLifecycle(mock(BackgroundJobServer.class)).openmrsStarted();
	}

	@Test
	public void onStartup_shouldStartAJobServerWhoseStartWasDeferred() {
		JobRunrServerLifecycle.deferStartUntilOpenmrsStarted();
		lifecycle.start();

		schedulerService.onStartup();

		verify(server).start();
	}

	@Test
	public void onShutdown_shouldStopTheJobServer() {
		lifecycle.start();

		schedulerService.onShutdown();

		verify(server).stop();
		assertFalse(lifecycle.isRunning());
	}

	@Test
	public void onStartup_shouldUseDaemonWhenTaskCreatorIsNull() {

		StorageProvider storageProvider = mock(StorageProvider.class);
		JobRequestScheduler jobRequestScheduler = mock(JobRequestScheduler.class);
		JobScheduler jobScheduler = mock(JobScheduler.class);
		SchedulerDAO schedulerDAO = mock(SchedulerDAO.class);

		JobRunrSchedulerService service = spy(
		    new JobRunrSchedulerService(storageProvider, jobRequestScheduler, jobScheduler, schedulerDAO));

		service.setJobRunrServerLifecycle(lifecycle);

		String uuid = UUID.randomUUID().toString();
		JobId jobId = JobId.parse(uuid);

		TaskDefinition task = mock(TaskDefinition.class);

		when(task.getStartOnStartup()).thenReturn(true);
		when(task.getUuid()).thenReturn(uuid);
		when(task.getName()).thenReturn("Test task");
		when(task.getCreator()).thenReturn(null);

		when(schedulerDAO.getTasks()).thenReturn(Collections.singletonList(task));

		when(jobRequestScheduler.enqueue(eq(UUID.fromString(uuid)), any(JobRequest.class))).thenReturn(jobId);

		when(storageProvider.getJobById(jobId)).thenReturn(mock(Job.class));

		doReturn(Optional.of(mock(RecurringTaskDetails.class))).when(service).getRecurringTask(uuid);

		service.onStartup();

		ArgumentCaptor<JobRequest> captor = ArgumentCaptor.forClass(JobRequest.class);

		verify(jobRequestScheduler).enqueue(eq(UUID.fromString(uuid)), captor.capture());

		JobRequestAdapter adapter = (JobRequestAdapter) captor.getValue();

		assertEquals("daemon", adapter.getUserSystemId());
	}
}
