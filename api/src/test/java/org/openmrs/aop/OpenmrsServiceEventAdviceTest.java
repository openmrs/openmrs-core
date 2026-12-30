/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.aop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.openmrs.Location;
import org.openmrs.User;
import org.openmrs.Visit;
import org.openmrs.aop.event.PurgeServiceEvent;
import org.openmrs.aop.event.RetireServiceEvent;
import org.openmrs.aop.event.SaveServiceEvent;
import org.openmrs.aop.event.UnretireServiceEvent;
import org.openmrs.aop.event.UnvoidServiceEvent;
import org.openmrs.aop.event.VoidServiceEvent;
import org.openmrs.api.context.Context;
import org.openmrs.event.EntityEvent;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@RecordApplicationEvents
public class OpenmrsServiceEventAdviceTest extends BaseContextSensitiveTest {
	
	@Autowired
	private ApplicationEventMulticaster eventMulticaster;
	
	@Autowired
	private SessionFactory sessionFactory;
	
	@Autowired
	private ApplicationEvents events;
	
	@Test
	public void shouldPublishOneSaveEventWhenAServiceSavesAnObject() {
		Location location = new Location();
		location.setName("Event test location");
		
		Context.getLocationService().saveLocation(location);
		
		assertPublishedOnce(SaveServiceEvent.class, location);
	}
	
	@Test
	public void shouldPublishOneEventForEachOtherOperation() {
		Location location = new Location();
		location.setName("Event test location");
		Context.getLocationService().saveLocation(location);
		Context.getLocationService().retireLocation(location, "test");
		Context.getLocationService().unretireLocation(location);
		Context.getLocationService().purgeLocation(location);
		Visit visit = Context.getVisitService().getVisit(1);
		Context.getVisitService().voidVisit(visit, "test");
		Context.getVisitService().unvoidVisit(visit);
		User user = new User(Context.getPersonService().getPerson(2));
		user.setUsername("event-test");
		Context.getUserService().createUser(user, "Openmr5xy");
		
		assertPublishedOnce(RetireServiceEvent.class, location);
		assertPublishedOnce(UnretireServiceEvent.class, location);
		assertPublishedOnce(PurgeServiceEvent.class, location);
		assertPublishedOnce(VoidServiceEvent.class, visit);
		assertPublishedOnce(UnvoidServiceEvent.class, visit);
		assertPublishedOnce(SaveServiceEvent.class, user);
	}
	
	private void assertPublishedOnce(Class<?> eventType, Object entity) {
		assertEquals(1, events.stream(eventType).filter(event -> ((EntityEvent<?>) event).getEntity() == entity).count(),
		    eventType.getSimpleName());
	}
	
	@Test
	public void shouldPublishTheSaveEventInTheTransactionThatCommitsTheSave() {
		TestTransaction.end();
		Location location = new Location();
		location.setName("Event test location");
		TransactionSynchronization afterCommitCallback = mock(TransactionSynchronization.class);
		doAnswer(invocation -> {
			// A new session reads from the database, not from the saving session's cache
			try (Session session = sessionFactory.openSession()) {
				Object committedLocation = session.createQuery("from Location where uuid = :uuid")
				        .setParameter("uuid", location.getUuid()).uniqueResult();
				assertNotNull(committedLocation, "location committed when the after-commit callback runs");
			}
			return null;
		}).when(afterCommitCallback).afterCommit();
		ApplicationListener<ApplicationEvent> listener = event -> {
			if (event instanceof PayloadApplicationEvent
			        && ((PayloadApplicationEvent<?>) event).getPayload() instanceof SaveServiceEvent
			        && ((SaveServiceEvent<?>) ((PayloadApplicationEvent<?>) event).getPayload()).getEntity() == location) {
				TransactionSynchronizationManager.registerSynchronization(afterCommitCallback);
			}
		};
		eventMulticaster.addApplicationListener(listener);
		try {
			Context.getLocationService().saveLocation(location);
			
			verify(afterCommitCallback).afterCommit();
		}
		finally {
			eventMulticaster.removeApplicationListener(listener);
			if (Context.getLocationService().getLocationByUuid(location.getUuid()) != null) {
				Context.getLocationService().purgeLocation(location);
			}
		}
	}
}
