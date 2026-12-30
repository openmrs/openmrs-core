/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db.hibernate;

import java.util.Properties;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.api.cache.CacheConfig;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class HibernateSessionFactoryBeanTest {

	private static final String JGROUPS_CFG = "hibernate.cache.infinispan.jgroups_cfg";

	private String previous;

	@BeforeEach
	void rememberProperty() {
		previous = System.getProperty(JGROUPS_CFG);
		System.clearProperty(JGROUPS_CFG);
	}

	@AfterEach
	void restoreProperty() {
		if (previous == null) {
			System.clearProperty(JGROUPS_CFG);
		} else {
			System.setProperty(JGROUPS_CFG, previous);
		}
	}

	private HibernateSessionFactoryBean sessionFactoryBean(String cacheType, String cacheStack) {
		HibernateSessionFactoryBean bean = new HibernateSessionFactoryBean();
		ReflectionTestUtils.setField(bean, "cacheConfig", new CacheConfig());
		ReflectionTestUtils.setField(bean, "cacheType", cacheType);
		ReflectionTestUtils.setField(bean, "cacheStack", cacheStack);
		return bean;
	}

	@Test
	public void configureSecondLevelCacheJGroupsStack_shouldPublishTheStackAsASystemPropertyWhenClustered() {
		HibernateSessionFactoryBean bean = sessionFactoryBean("cluster", "kubernetes");
		Properties props = new Properties();

		bean.configureSecondLevelCacheJGroupsStack(props);

		String expected = new CacheConfig().getJChannelConfig("kubernetes");
		assertEquals(expected, props.getProperty(JGROUPS_CFG),
		    "the resolved stack must still be set as a Hibernate property");
		assertEquals(expected, System.getProperty(JGROUPS_CFG),
		    "clustered must publish the stack as a system property so Infinispan's placeholder resolves it");
	}

	@Test
	public void configureSecondLevelCacheJGroupsStack_shouldNotSetTheSystemPropertyWhenNotClustered() {
		HibernateSessionFactoryBean bean = sessionFactoryBean("local", "");
		Properties props = new Properties();

		bean.configureSecondLevelCacheJGroupsStack(props);

		assertNull(System.getProperty(JGROUPS_CFG), "local mode must not touch the global jgroups_cfg system property");
	}

	@Test
	public void configureSecondLevelCacheJGroupsStack_shouldNotOverrideAnOperatorSuppliedStackWhenClustered() {
		System.setProperty(JGROUPS_CFG, "/etc/openmrs/jgroups-encrypted.xml");
		HibernateSessionFactoryBean bean = sessionFactoryBean("cluster", "kubernetes");

		bean.configureSecondLevelCacheJGroupsStack(new Properties());

		assertEquals("/etc/openmrs/jgroups-encrypted.xml", System.getProperty(JGROUPS_CFG),
		    "a stack pinned with -D must be preserved, not replaced by the bundled one");
	}
}
