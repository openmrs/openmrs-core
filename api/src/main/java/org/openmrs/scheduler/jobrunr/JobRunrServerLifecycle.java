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

import org.jobrunr.server.BackgroundJobServer;
import org.jobrunr.server.JobZooKeeper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Ties the JobRunr {@link BackgroundJobServer} to the lifecycle of the application context that
 * created it, so jobs are only processed while that context is fully refreshed and not yet closing.
 * <p>
 * While OpenMRS starts up, the application context is refreshed before modules are started, and
 * again once they are, so a job processed at the end of the first refresh fails on a module's task
 * class that is not loaded yet. Startup code that refreshes contexts before starting modules calls
 * {@link #deferStartUntilOpenmrsStarted()} first, and the server then starts only once
 * {@link #openmrsStarted()} reports that OpenMRS has finished starting.
 *
 * @since 2.9.0
 */
public class JobRunrServerLifecycle implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(JobRunrServerLifecycle.class);
	
	/**
	 * How long to wait for jobs that outlast the wait JobRunr itself gives them, before letting OpenMRS
	 * carry on shutting down. Short enough to stay inside a typical 30 second termination grace period.
	 */
	private static final long DRAIN_TIMEOUT_MS = 10000;
	
	private static volatile boolean startDeferred = false;

	private final BackgroundJobServer backgroundJobServer;

	private volatile boolean running;
	
	private volatile boolean stopping;

	public JobRunrServerLifecycle(BackgroundJobServer backgroundJobServer) {
		this.backgroundJobServer = backgroundJobServer;
	}

	/**
	 * Keeps background job servers from starting with their application context until
	 * {@link #openmrsStarted()} is called.
	 */
	public static void deferStartUntilOpenmrsStarted() {
		startDeferred = true;
	}

	/**
	 * Starts the background job server if its start was deferred until OpenMRS has started.
	 */
	public synchronized void openmrsStarted() {
		startDeferred = false;
		if (!running) {
			start();
		}
	}

	@Override
	public synchronized void start() {
		if (startDeferred) {
			return;
		}
		stopping = false;
		backgroundJobServer.start();
		running = true;
	}

	/**
	 * Stops the background job server, waiting for the jobs it is running.
	 * <p>
	 * {@link #isStopping()} answers true from the moment this is called, because JobRunr asks its thread
	 * pool to shut down, which still runs everything already queued, and OpenMRS stops its modules and
	 * closes its session factory straight after {@code onShutdown()} returns. A job that has not started
	 * yet must not start now.
	 */
	@Override
	public synchronized void stop() {
		stopping = true;
		running = false;
		backgroundJobServer.stop();
		awaitRunningJobs();
	}

	/**
	 * Waits for the jobs still running once JobRunr has stopped.
	 * <p>
	 * JobRunr waits ten seconds for its workers, interrupts whatever is left and returns, so a job that
	 * does not notice the interrupt would still be working when OpenMRS closes its session factory, and
	 * would fail on it. Waiting a little longer lets such a job finish against a live context.
	 */
	private void awaitRunningJobs() {
		JobZooKeeper jobZooKeeper = backgroundJobServer.getJobZooKeeper();
		if (jobZooKeeper == null) {
			return;
		}
		long deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS;
		while (jobZooKeeper.getOccupiedWorkerCount() > 0 && System.currentTimeMillis() < deadline) {
			try {
				Thread.sleep(200);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return;
			}
		}
		int stillRunning = jobZooKeeper.getOccupiedWorkerCount();
		if (stillRunning > 0) {
			log.warn("{} scheduled task(s) are still running {}s after the scheduler was stopped. They will fail "
				+ "if they use the database after this point, because it is shut down next.", stillRunning,
				DRAIN_TIMEOUT_MS / 1000);
		}
	}

	/**
	 * @return true once {@link #stop()} has been called on this server
	 */
	public boolean isStopping() {
		return stopping;
	}

	@Override
	public boolean isRunning() {
		return running;
	}
}
