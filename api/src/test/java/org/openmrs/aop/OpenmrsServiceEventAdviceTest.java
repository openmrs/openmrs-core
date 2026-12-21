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
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Location;
import org.openmrs.aop.event.SaveServiceEvent;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.ApplicationEventMulticaster;

public class OpenmrsServiceEventAdviceTest extends BaseContextSensitiveTest {
	
	@Autowired
	private ApplicationEventMulticaster eventMulticaster;
	
	private final List<SaveServiceEvent<?>> saveEvents = new ArrayList<>();
	
	private final ApplicationListener<ApplicationEvent> listener = event -> {
		if (event instanceof PayloadApplicationEvent
		        && ((PayloadApplicationEvent<?>) event).getPayload() instanceof SaveServiceEvent) {
			saveEvents.add((SaveServiceEvent<?>) ((PayloadApplicationEvent<?>) event).getPayload());
		}
	};
	
	@BeforeEach
	public void addListener() {
		eventMulticaster.addApplicationListener(listener);
	}
	
	@AfterEach
	public void removeListener() {
		eventMulticaster.removeApplicationListener(listener);
	}
	
	@Test
	public void shouldPublishOneSaveEventWhenAServiceSavesAnObject() {
		Location location = new Location();
		location.setName("Event test location");
		
		Context.getLocationService().saveLocation(location);
		
		assertEquals(1, saveEvents.size());
		assertSame(location, saveEvents.get(0).getEntity());
	}
}
