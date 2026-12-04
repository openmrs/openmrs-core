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

import java.util.concurrent.atomic.AtomicBoolean;

import org.jobrunr.server.BackgroundJobServer;
import org.jobrunr.server.JobZooKeeper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobRunrServerLifecycleTest {

	private final BackgroundJobServer server = mock(BackgroundJobServer.class);

	private final JobRunrServerLifecycle lifecycle = new JobRunrServerLifecycle(server);

	@AfterEach
	public void clearDeferral() {
		new JobRunrServerLifecycle(mock(BackgroundJobServer.class)).openmrsStarted();
	}

	/**
	 * JobRunr's thread pool runs every job already queued when it is asked to stop, so the handler has to be
	 * able to tell that a shutdown has begun before the server is stopped, not merely once it has returned.
	 */
	@Test
	public void stop_shouldReportItselfStoppingBeforeTheServerIsStopped() {
		lifecycle.start();
		assertFalse(lifecycle.isStopping());
		AtomicBoolean stoppingWhenTheServerWasStopped = new AtomicBoolean();
		doAnswer(invocation -> {
			stoppingWhenTheServerWasStopped.set(lifecycle.isStopping());
			return null;
		}).when(server).stop();
		
		lifecycle.stop();
		
		assertTrue(stoppingWhenTheServerWasStopped.get(),
			"jobs queued when the pool shuts down would still have been started");
		assertTrue(lifecycle.isStopping());
	}

	/**
	 * JobRunr interrupts the workers that outlast its own wait and returns, so a job that misses the
	 * interrupt would still be working when the session factory closes next.
	 */
	@Test
	public void stop_shouldWaitForAJobThatIsStillRunning() {
		JobZooKeeper jobZooKeeper = mock(JobZooKeeper.class);
		when(server.getJobZooKeeper()).thenReturn(jobZooKeeper);
		when(jobZooKeeper.getOccupiedWorkerCount()).thenReturn(1, 1, 0);
		
		lifecycle.stop();
		
		verify(jobZooKeeper, atLeast(2)).getOccupiedWorkerCount();
	}

	@Test
	public void start_shouldAcceptWorkAgainAfterAStop() {
		lifecycle.start();
		lifecycle.stop();
		
		lifecycle.start();
		
		assertFalse(lifecycle.isStopping());
	}

	@Test
	public void start_shouldStartTheServerWhenNotDeferred() {
		lifecycle.start();

		verify(server).start();
		assertTrue(lifecycle.isRunning());
	}

	@Test
	public void start_shouldNotStartTheServerUntilOpenmrsHasStarted() {
		JobRunrServerLifecycle.deferStartUntilOpenmrsStarted();

		lifecycle.start();

		verify(server, never()).start();
		assertFalse(lifecycle.isRunning());

		lifecycle.openmrsStarted();

		verify(server).start();
		assertTrue(lifecycle.isRunning());
	}

	@Test
	public void openmrsStarted_shouldNotStartARunningServerAgain() {
		lifecycle.start();

		lifecycle.openmrsStarted();

		verify(server, times(1)).start();
	}

	@Test
	public void start_shouldStartServersOfLaterContextsOnceOpenmrsHasStarted() {
		JobRunrServerLifecycle.deferStartUntilOpenmrsStarted();
		lifecycle.openmrsStarted();
		BackgroundJobServer refreshedServer = mock(BackgroundJobServer.class);

		new JobRunrServerLifecycle(refreshedServer).start();

		verify(refreshedServer).start();
	}

	@Test
	public void stop_shouldStopTheServer() {
		lifecycle.start();

		lifecycle.stop();

		verify(server).stop();
		assertFalse(lifecycle.isRunning());
	}
}
