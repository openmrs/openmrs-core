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

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.jobrunr.jobs.Job;
import org.jobrunr.jobs.JobDetails;
import org.jobrunr.jobs.JobId;
import org.jobrunr.jobs.RecurringJob;
import org.jobrunr.jobs.states.EnqueuedState;
import org.jobrunr.jobs.states.StateName;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.jobrunr.scheduling.JobScheduler;
import org.jobrunr.scheduling.interval.Interval;
import org.jobrunr.server.BackgroundJobServer;
import org.jobrunr.storage.ConcurrentJobModificationException;
import org.jobrunr.storage.JobNotFoundException;
import org.jobrunr.storage.Page;
import org.jobrunr.storage.RecurringJobsResult;
import org.jobrunr.storage.StorageException;
import org.jobrunr.storage.StorageProvider;
import org.jobrunr.storage.navigation.PageRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.openmrs.api.context.Context;
import org.openmrs.scheduler.TaskDefinition;
import org.openmrs.scheduler.db.SchedulerDAO;

import com.mchange.v2.c3p0.PooledDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JobRunrSchedulerServiceTest {

	private final BackgroundJobServer server = mock(BackgroundJobServer.class);

	private final JobRunrServerLifecycle lifecycle = new JobRunrServerLifecycle(server);

	private final StorageProvider storageProvider = mock(StorageProvider.class);

	private final SchedulerDAO schedulerDAO = mock(SchedulerDAO.class);

	private final JobRequestScheduler jobRequestScheduler = mock(JobRequestScheduler.class);

	private final JobRunrSchedulerService schedulerService = new JobRunrSchedulerService(storageProvider,
	        jobRequestScheduler, mock(JobScheduler.class), schedulerDAO);

	@BeforeEach
	public void setJobRunrServerLifecycle() {
		schedulerService.setJobRunrServerLifecycle(lifecycle);
		// an unstubbed getJobs must return an empty page rather than null, which getTasks() cannot page over
		when(storageProvider.getJobs(any(StateName.class), any(PageRequest.class)))
		        .thenReturn(new Page<>(0, Collections.emptyList(), null, null, null));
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
	public void onStartup_shouldNotReplaceAStartupRunAnotherNodeHasQueued() {
		TaskDefinition task = startupTask();
		Job queued = job(StateName.ENQUEUED, 2);
		when(storageProvider.getJobById(UUID.fromString(task.getUuid()))).thenReturn(queued);

		schedulerService.onStartup();

		verify(storageProvider, never()).save(any(Job.class));
		verify(storageProvider, never()).deletePermanently(any(UUID.class));
	}

	@Test
	public void onStartup_shouldReplaceAFinishedStartupRunWithAVersionedUpdate() {
		TaskDefinition task = startupTask();
		UUID id = UUID.fromString(task.getUuid());
		Job finished = job(StateName.SUCCEEDED, 3);
		when(storageProvider.getJobById(id)).thenReturn(finished);

		schedulerService.onStartup();

		ArgumentCaptor<Job> saved = ArgumentCaptor.forClass(Job.class);
		verify(storageProvider).save(saved.capture());
		assertEquals(id, saved.getValue().getId());
		assertEquals(3, saved.getValue().getVersion());
		assertEquals(StateName.ENQUEUED, saved.getValue().getState());
		verify(storageProvider, never()).deletePermanently(any(UUID.class));
	}

	@Test
	public void onStartup_shouldLeaveTheStartupRunOfANodeThatWonTheRace() {
		TaskDefinition task = startupTask();
		UUID id = UUID.fromString(task.getUuid());
		Job finished = job(StateName.SUCCEEDED, 3);
		Job queuedByOtherNode = job(StateName.ENQUEUED, 4);
		when(queuedByOtherNode.getId()).thenReturn(id);
		ConcurrentJobModificationException conflict = new ConcurrentJobModificationException(queuedByOtherNode);
		when(storageProvider.getJobById(id)).thenReturn(finished, queuedByOtherNode);
		when(storageProvider.save(any(Job.class))).thenThrow(conflict);

		schedulerService.onStartup();

		verify(storageProvider, times(1)).save(any(Job.class));
		verify(storageProvider, times(2)).getJobById(id);
		verify(storageProvider, never()).deletePermanently(any(UUID.class));
	}

	@Test
	public void onStartup_shouldInsertTheStartupRunWhenNoneExists() {
		TaskDefinition task = startupTask();
		UUID id = UUID.fromString(task.getUuid());
		when(storageProvider.getJobById(id)).thenThrow(new JobNotFoundException(id));

		schedulerService.onStartup();

		ArgumentCaptor<Job> saved = ArgumentCaptor.forClass(Job.class);
		verify(storageProvider).save(saved.capture());
		assertEquals(0, saved.getValue().getVersion());
		assertEquals(StateName.ENQUEUED, saved.getValue().getState());
	}

	@Test
	public void scheduleRecurrently_shouldNotRecreateTheRecurringJobOfAStoppedTask() {
		TaskDefinition task = startupTask();
		task.setStartOnStartup(false);
		task.setStarted(false);
		task.setRepeatInterval(60L);
		when(schedulerDAO.getTaskByUuid(task.getUuid())).thenReturn(task);

		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			schedulerService.scheduleRecurrently(task.getUuid());
		}

		verify(storageProvider, never()).saveRecurringJob(any(RecurringJob.class));
	}

	@Test
	public void scheduleRecurrently_shouldRegisterTheConfiguredIntervalOfAStartedTask() {
		TaskDefinition task = startupTask();
		task.setStartOnStartup(false);
		task.setStarted(true);
		task.setRepeatInterval(60L);
		when(schedulerDAO.getTaskByUuid(task.getUuid())).thenReturn(task);

		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			schedulerService.scheduleRecurrently(task.getUuid());
		}

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider).saveRecurringJob(saved.capture());
		assertEquals("PT1M", saved.getValue().getScheduleExpression());
	}

	@Test
	public void onStartup_shouldReRegisterARecurringJobLeftWithAPlaceholderPeriod() {
		// a started task whose recurring job was written by an earlier 2.9.0 build with a ~1 day placeholder
		TaskDefinition task = recurringTask(60L);
		when(schedulerDAO.getTasks()).thenReturn(Collections.singletonList(task));
		RecurringJob placeholder = new RecurringJob(task.getUuid(), new JobDetails(new JobRequestAdapter(task, "daemon")),
		        new Interval(Duration.ofHours(25)), ZoneId.systemDefault(), RecurringJob.CreatedBy.API);
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult(Collections.singletonList(placeholder)));

		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.hasPrivilege(anyString())).thenReturn(true);

			schedulerService.onStartup();
		}

		verify(jobRequestScheduler).deleteRecurringJob(task.getUuid());
		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider).saveRecurringJob(saved.capture());
		assertEquals(task.getUuid(), saved.getValue().getId());
		assertEquals("PT1M", saved.getValue().getScheduleExpression());
	}

	@Test
	public void onStartup_shouldLeaveARecurringJobWithTheConfiguredPeriodAlone() {
		TaskDefinition task = recurringTask(60L);
		when(schedulerDAO.getTasks()).thenReturn(Collections.singletonList(task));
		RecurringJob current = new RecurringJob(task.getUuid(), new JobDetails(new JobRequestAdapter(task, "daemon")),
		        new Interval(Duration.ofSeconds(60)), ZoneId.systemDefault(), RecurringJob.CreatedBy.API);
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult(Collections.singletonList(current)));

		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			// lets a heal that fires by mistake reach delete() instead of failing on the
			// missing user context
			context.when(() -> Context.hasPrivilege(anyString())).thenReturn(true);
			schedulerService.onStartup();
		}
		verify(jobRequestScheduler, never()).deleteRecurringJob(anyString());
		verify(storageProvider, never()).saveRecurringJob(any(RecurringJob.class));
	}

	@Test
	public void onStartup_shouldRegisterTheRecurringJobAfterLosingTheInsertRaceOnANonEnglishDatabase() {
		TaskDefinition task = startupTask();
		task.setRepeatInterval(60L);
		UUID id = UUID.fromString(task.getUuid());
		Job insertedByOtherNode = job(StateName.ENQUEUED, 1);
		when(storageProvider.getJobById(id)).thenThrow(new JobNotFoundException(id)).thenReturn(insertedByOtherNode);
		// a non-English MySQL reports the duplicate key as a plain StorageException
		when(storageProvider.save(any(Job.class))).thenThrow(new StorageException("Doppelter Eintrag"));
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult());

		schedulerService.onStartup();

		verify(storageProvider).saveRecurringJob(any(RecurringJob.class));
	}

	@Test
	public void onStartup_shouldRegisterTasksListedAfterOneThatFailsToRegister() {
		// JobRunr rejects intervals under 5s; the failure must not stop the tasks after it
		TaskDefinition invalid = recurringTask(1L);
		TaskDefinition valid = recurringTask(60L);
		when(schedulerDAO.getTasks()).thenReturn(Arrays.asList(invalid, valid));
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult());

		schedulerService.onStartup();

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider).saveRecurringJob(saved.capture());
		assertEquals(valid.getUuid(), saved.getValue().getId());
		assertEquals("PT1M", saved.getValue().getScheduleExpression());
	}

	@Test
	public void scheduleTask_shouldFirstRunARecurringTaskAtAFutureStartTime() throws Exception {
		Instant startTime = Instant.now().plus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
		TaskDefinition task = recurringTask(3600L);
		task.setStartTime(Date.from(startTime));

		schedulerService.scheduleTask(task);

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider).saveRecurringJob(saved.capture());
		// JobRunr's first interval run is createdAt + interval, so the anchor is one interval before start_time
		assertEquals(startTime.minusSeconds(3600), saved.getValue().getCreatedAt());
		assertEquals(startTime, saved.getValue().getNextRun(Instant.now()));
	}

	@Test
	public void scheduleTask_shouldChangeTheAnchorWhenOnlyTheIntervalChanges() throws Exception {
		Instant startTime = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
		TaskDefinition task = recurringTask(3600L);
		task.setStartTime(Date.from(startTime));
		schedulerService.scheduleTask(task);
		task.setRepeatInterval(7200L);
		schedulerService.scheduleTask(task);

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider, times(2)).saveRecurringJob(saved.capture());
		List<RecurringJob> registrations = saved.getAllValues();
		assertEquals("PT2H", registrations.get(1).getScheduleExpression());
		assertNotEquals(registrations.get(0).getCreatedAt(), registrations.get(1).getCreatedAt());
	}

	@Test
	public void onShutdown_shouldReleaseTheSchedulerConnectionPool() throws Exception {
		PooledDataSource pool = mock(PooledDataSource.class);
		schedulerService.setSchedulerDataSource(pool);

		schedulerService.onShutdown();

		// the webapp never closes its application context, so no bean destroy method would
		verify(pool).close(false);
	}

	@Test
	public void onStartup_shouldGiveTheStartupRunAHistoryOfItsOwn() {
		TaskDefinition task = startupTask();
		Job previous = job(StateName.FAILED, 4);
		when(previous.getJobStates()).thenReturn(new ArrayList<>(Arrays.asList(new EnqueuedState(), new EnqueuedState())));
		when(storageProvider.getJobById(UUID.fromString(task.getUuid()))).thenReturn(previous);
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult());

		schedulerService.onStartup();

		ArgumentCaptor<Job> saved = ArgumentCaptor.forClass(Job.class);
		verify(storageProvider).save(saved.capture());
		// carried over, RetryFilter would count earlier boots' failures against this run's retries
		assertEquals(1, saved.getValue().getJobStates().size());
	}

	@Test
	public void onStartup_shouldNotRegisterARepeatIntervalBeyondTheSupportedRange() {
		// 1999999999s is ~63 years. JobRunr multiplies the interval by the number of intervals since the
		// anchor in a long of nanoseconds, and the poll that overflows is the one serving every recurring job
		TaskDefinition task = recurringTask(1999999999L);
		when(schedulerDAO.getTasks()).thenReturn(Collections.singletonList(task));
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult());

		schedulerService.onStartup();

		verify(storageProvider, never()).saveRecurringJob(any(RecurringJob.class));
	}

	@Test
	public void rescheduleTask_shouldMoveTheAnchorOfAnUnchangedSchedule() throws Exception {
		TaskDefinition task = recurringTask(3600L);
		task.setStartTime(Date.from(Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS)));
		UUID id = UUID.fromString(task.getUuid());
		when(storageProvider.getJobById(id)).thenThrow(new JobNotFoundException(id));
		when(storageProvider.getJobById(any(JobId.class))).thenThrow(new JobNotFoundException(id));
		ArgumentCaptor<RecurringJob> registered = ArgumentCaptor.forClass(RecurringJob.class);
		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.hasPrivilege(anyString())).thenReturn(true);
			schedulerService.scheduleTask(task);
			verify(storageProvider).saveRecurringJob(registered.capture());
			// the registration JobRunr is running, which the reschedule replaces
			when(storageProvider.getRecurringJobs()).thenReturn(recurringJobs(registered.getValue()));

			schedulerService.rescheduleTask(task);
		}

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider, times(2)).saveRecurringJob(saved.capture());
		List<RecurringJob> registrations = saved.getAllValues();
		// JobRunr's master reloads only when the sum of createdAt changes; same anchor, same old schedule
		assertTrue(registrations.get(1).getCreatedAt().isAfter(registrations.get(0).getCreatedAt()),
		    "the reschedule reused the anchor of the registration it replaced");
		assertEquals("PT1H", registrations.get(1).getScheduleExpression());
	}

	/**
	 * A start time centuries in the past is reachable by accident, because the legacy scheduler form
	 * parses a two-digit year as that year. JobRunr counts the intervals since the anchor in
	 * nanoseconds, which overflow about 292 years out and then fail the poll that serves every
	 * recurring job.
	 */
	@Test
	public void scheduleTask_shouldNotAnchorARecurringTaskCenturiesInThePast() throws Exception {
		TaskDefinition task = recurringTask(3600L);
		Instant startTime = Instant.parse("1700-01-01T02:00:00Z");
		task.setStartTime(Date.from(startTime));

		schedulerService.scheduleTask(task);

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider).saveRecurringJob(saved.capture());
		Instant anchor = saved.getValue().getCreatedAt();
		// moved forward by whole intervals, so the phase of the configured start time survives
		assertEquals(0, Duration.between(startTime, anchor).getSeconds() % 3600);
		assertTrue(anchor.isAfter(Instant.now().minus(1, ChronoUnit.DAYS)), "anchor was left at " + anchor);
		// and the arithmetic JobRunr does on every poll now works
		assertTrue(saved.getValue().getNextRun(Instant.now()).isAfter(Instant.now()));
	}

	/**
	 * The overflow above is reached by the age of the anchor, not by the interval, so a start time just
	 * inside the limit must keep its anchor and its first run.
	 */
	@Test
	public void scheduleTask_shouldKeepAnAnchorYoungerThanACentury() throws Exception {
		TaskDefinition task = recurringTask(3600L);
		Instant startTime = Instant.now().minus(3650, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
		task.setStartTime(Date.from(startTime));

		schedulerService.scheduleTask(task);

		ArgumentCaptor<RecurringJob> saved = ArgumentCaptor.forClass(RecurringJob.class);
		verify(storageProvider).saveRecurringJob(saved.capture());
		assertEquals(startTime.minusSeconds(3600), saved.getValue().getCreatedAt());
	}

	/**
	 * An interval the scheduler cannot register has to leave the task on whatever schedule it is
	 * running on. Deleting that registration and then failing to replace it would stop the task for
	 * good, and no later boot would put it back.
	 */
	@Test
	public void onStartup_shouldNotDeleteTheRegistrationOfATaskWhoseIntervalCannotBeRegistered() {
		TaskDefinition task = recurringTask(1L);
		when(schedulerDAO.getTasks()).thenReturn(Collections.singletonList(task));
		// what an earlier 2.9.0 build wrote for it: a placeholder period JobRunr was willing to accept
		RecurringJob placeholder = new RecurringJob(task.getUuid(), new JobDetails(new JobRequestAdapter(task, "daemon")),
		        new Interval(Duration.ofHours(25)), ZoneId.systemDefault(), RecurringJob.CreatedBy.API);
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult(Collections.singletonList(placeholder)));

		try (MockedStatic<Context> context = mockStatic(Context.class)) {
			context.when(() -> Context.hasPrivilege(anyString())).thenReturn(true);

			schedulerService.onStartup();
		}

		verify(jobRequestScheduler, never()).deleteRecurringJob(anyString());
		verify(storageProvider, never()).saveRecurringJob(any(RecurringJob.class));
	}

	/**
	 * The boot run and the recurring schedule are separate registrations, so a storage failure writing
	 * one must not cost the other: without its schedule the task would not run again until the next
	 * restart.
	 */
	@Test
	public void onStartup_shouldRegisterTheScheduleWhenTheStartupRunCannotBeWritten() {
		TaskDefinition task = startupTask();
		task.setRepeatInterval(60L);
		when(storageProvider.getJobById(UUID.fromString(task.getUuid())))
		        .thenThrow(new StorageException("the database went away"));
		when(storageProvider.getRecurringJobs()).thenReturn(new RecurringJobsResult());

		schedulerService.onStartup();

		verify(storageProvider).saveRecurringJob(any(RecurringJob.class));
	}

	/**
	 * JobRunr writes a recurring job with a read followed by an insert, so two replicas registering the
	 * same task at the same time collide on its primary key. The other node wrote the same
	 * registration, so that is not a failure to report as one.
	 */
	@Test
	public void scheduleTask_shouldAcceptARecurringRegistrationAnotherNodeWroteConcurrently() throws Exception {
		TaskDefinition task = recurringTask(60L);
		RecurringJob writtenByOtherNode = new RecurringJob(task.getUuid(),
		        new JobDetails(new JobRequestAdapter(task, "daemon")), new Interval(Duration.ofSeconds(60)),
		        ZoneId.systemDefault(), RecurringJob.CreatedBy.API);
		when(storageProvider.saveRecurringJob(any(RecurringJob.class))).thenThrow(new StorageException("Duplicate entry"));
		when(storageProvider.getRecurringJobs())
		        .thenReturn(new RecurringJobsResult(Collections.singletonList(writtenByOtherNode)));

		schedulerService.scheduleTask(task);

		// reached only if the registration was not reported as a failure
		verify(schedulerDAO).createTask(task);
	}

	private RecurringJobsResult recurringJobs(RecurringJob... jobs) {
		return new RecurringJobsResult(Arrays.asList(jobs));
	}

	private TaskDefinition recurringTask(long repeatIntervalSeconds) {
		TaskDefinition task = new TaskDefinition();
		task.setUuid(UUID.randomUUID().toString());
		task.setName("Recurring task " + repeatIntervalSeconds + "s");
		task.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		task.setStartOnStartup(false);
		task.setStarted(true);
		task.setRepeatInterval(repeatIntervalSeconds);
		return task;
	}

	private TaskDefinition startupTask() {
		TaskDefinition task = new TaskDefinition();
		task.setUuid(UUID.randomUUID().toString());
		task.setName("Startup task");
		task.setTaskClass("org.openmrs.scheduler.tasks.HelloWorldTask");
		task.setStartOnStartup(true);
		task.setStarted(false);
		task.setRepeatInterval(0L);
		when(schedulerDAO.getTasks()).thenReturn(Collections.singletonList(task));
		return task;
	}

	private Job job(StateName state, int version) {
		Job job = mock(Job.class);
		when(job.getState()).thenReturn(state);
		when(job.getVersion()).thenReturn(version);
		when(job.getJobStates()).thenReturn(new ArrayList<>());
		return job;
	}
}
