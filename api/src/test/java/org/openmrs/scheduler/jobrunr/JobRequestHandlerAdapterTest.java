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

import org.jobrunr.JobRunrException;
import org.jobrunr.server.BackgroundJobServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openmrs.scheduler.TaskData;
import org.openmrs.scheduler.TaskHandler;
import org.springframework.context.ApplicationContext;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.instanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class JobRequestHandlerAdapterTest {
	
	private final BackgroundJobServer server = mock(BackgroundJobServer.class);
	
	private final JobRunrServerLifecycle lifecycle = new JobRunrServerLifecycle(server);
	
	private final ApplicationContext applicationContext = mock(ApplicationContext.class);
	
	private final JobRequestHandlerAdapter adapter = new JobRequestHandlerAdapter();
	
	private final JobRequestAdapter jobRequest = new JobRequestAdapter(mock(TaskData.class), "admin");
	
	public JobRequestHandlerAdapterTest() {
		adapter.setApplicationContext(applicationContext);
		adapter.setJobRunrServerLifecycle(lifecycle);
	}
	
	@AfterEach
	public void clearDeferral() {
		new JobRunrServerLifecycle(mock(BackgroundJobServer.class)).openmrsStarted();
	}
	
	/**
	 * JobRunr's thread pool runs every job already queued when it is asked to stop, and OpenMRS closes its
	 * session factory right after. Such a job must not start: before this it failed on a closed
	 * EntityManagerFactory, which is also counted as a job failure.
	 */
	@Test
	public void run_shouldNotStartAJobOnceTheServerIsStopping() {
		lifecycle.start();
		lifecycle.stop();
		
		JobRunrException thrown = assertThrows(JobRunrException.class, () -> adapter.run(jobRequest));
		
		// the cause is what makes JobRunr record its own "server has stopped" message and retry the job
		assertThat(thrown.getCause(), instanceOf(InterruptedException.class));
		verifyNoInteractions(applicationContext);
	}
	
	@Test
	public void run_shouldRunAJobWhileTheServerIsRunning() {
		lifecycle.start();
		when(applicationContext.getBeansOfType(TaskHandler.class)).thenReturn(Collections.emptyMap());
		
		// reaches the handler lookup, rather than being turned away by the shutdown gate
		assertThrows(IllegalStateException.class, () -> adapter.run(jobRequest));
		
		verify(applicationContext).getBeansOfType(TaskHandler.class);
	}
	
	@Test
	public void run_shouldRunAJobWhenNoServerLifecycleIsKnown() {
		adapter.setJobRunrServerLifecycle(null);
		when(applicationContext.getBeansOfType(TaskHandler.class)).thenReturn(Collections.emptyMap());
		
		assertThrows(IllegalStateException.class, () -> adapter.run(jobRequest));
	}
}
