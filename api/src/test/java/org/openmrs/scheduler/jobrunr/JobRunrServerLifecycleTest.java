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
import java.util.List;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.jobrunr.jobs.Job;
import org.jobrunr.server.BackgroundJobServer;
import org.jobrunr.server.JobZooKeeper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.mockito.ArgumentCaptor;
import org.openmrs.logging.MemoryAppender;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobRunrServerLifecycleTest {

	private final BackgroundJobServer server = mock(BackgroundJobServer.class);

	private final JobRunrServerLifecycle lifecycle = new JobRunrServerLifecycle(server);

	private MemoryAppender memoryAppender;

	private Logger logger;

	private Level originalLevel;

	private boolean originalAdditive;

	@BeforeEach
	public void captureWarnings(TestInfo testInfo) {
		// MemoryAppender keys its buffer on the appender name, so each test needs its own
		memoryAppender = MemoryAppender.newBuilder().setName("JobRunrServerLifecycleTest-" + testInfo.getDisplayName())
		        .setLayout(PatternLayout.newBuilder().withPattern("%m").build()).build();
		memoryAppender.start();

		logger = (Logger) LogManager.getLogger(JobRunrServerLifecycle.class);
		originalLevel = logger.getLevel();
		originalAdditive = logger.isAdditive();
		// NB This needs to come before the setLevel() call
		logger.setAdditive(false);
		logger.setLevel(Level.WARN);
		logger.addAppender(memoryAppender);
	}

	@AfterEach
	public void tearDown() {
		new JobRunrServerLifecycle(mock(BackgroundJobServer.class)).openmrsStarted();
		logger.removeAppender(memoryAppender);
		logger.setLevel(originalLevel);
		logger.setAdditive(originalAdditive);
		((Logger) LogManager.getRootLogger()).getContext().updateLoggers();
		memoryAppender.stop();
		memoryAppender = null;
		logger = null;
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

		// exactly three: the third answer is what ends the wait, and the warning reads the jobs, not the
		// count, so a loop that never stopped on the count would call this until the deadline instead
		verify(jobZooKeeper, times(3)).getOccupiedWorkerCount();
	}

	/**
	 * JobRunr's own stop can take twenty seconds, so a deadline taken once it returns would let the whole
	 * stop run past a 30 second termination grace period.
	 */
	@Test
	public void stop_shouldCountJobRunrsOwnStopAgainstTheDeadline() {
		long[] jobRunrStopCalledAt = new long[1];
		doAnswer(invocation -> {
			jobRunrStopCalledAt[0] = System.currentTimeMillis();
			Thread.sleep(50);
			return null;
		}).when(server).stop();
		JobRunrServerLifecycle spiedLifecycle = spy(lifecycle);
		ArgumentCaptor<Long> deadline = ArgumentCaptor.forClass(Long.class);

		spiedLifecycle.stop();

		verify(spiedLifecycle).awaitRunningJobs(deadline.capture());
		assertThat(deadline.getValue() - JobRunrServerLifecycle.SHUTDOWN_TIMEOUT_MS,
		    lessThanOrEqualTo(jobRunrStopCalledAt[0]));
	}

	/**
	 * Such a task outlives the context and fails on it, so the log has to say which one it was rather than
	 * how many there were.
	 * <p>
	 * Drives the wait directly with a deadline that has already passed, because going through
	 * {@link JobRunrServerLifecycle#stop()} would mean waiting out the real one.
	 */
	@Test
	public void awaitRunningJobs_shouldNameTheTasksThatOutlastTheDeadline() {
		JobZooKeeper jobZooKeeper = mock(JobZooKeeper.class);
		when(server.getJobZooKeeper()).thenReturn(jobZooKeeper);
		when(jobZooKeeper.getOccupiedWorkerCount()).thenReturn(1);
		Job job = mock(Job.class);
		when(job.getJobName()).thenReturn("Process HL7 Task");
		when(jobZooKeeper.getJobsInProgress()).thenReturn(Collections.singleton(job));

		lifecycle.awaitRunningJobs(System.currentTimeMillis() - 1);

		assertThat(warnings(), hasItem(containsString("Process HL7 Task")));
	}

	/**
	 * @return the warnings this lifecycle logged during the test
	 */
	private List<String> warnings() {
		return memoryAppender.getLogLines();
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
