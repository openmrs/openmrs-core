/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.cache;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import org.infinispan.manager.EmbeddedCacheManager;
import org.infinispan.spring.embedded.provider.SpringEmbeddedCacheManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.openmrs.AllergyProperties;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.ConceptService;
import org.openmrs.api.SerializationService;
import org.openmrs.api.db.AdministrationDAO;
import org.openmrs.api.impl.AdministrationServiceImpl;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.xml.XmlBeanDefinitionReader;
import org.springframework.context.annotation.AnnotationConfigUtils;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;

/**
 * A module start refreshes the API context, which can create {@code adminService} before anything
 * else that needs it. Creating it creates the {@link GlobalPropertyCache}, and nothing created along
 * the way may look up an {@link AdministrationService} by type: while {@code adminService} is in
 * creation, Spring cannot tell its type, and once the bean factory's configuration is frozen it caches
 * a result without it, so later lookups by type, such as {@link AllergyProperties}', fail.
 * <p>
 * The beans involved are defined as {@code applicationContext-service.xml} defines them; the services
 * are declared like the API's, with stand-ins for what the test does not need.
 */
public class GlobalPropertyCacheWiringTest {

	private static DefaultListableBeanFactory production;

	@BeforeAll
	public static void loadProductionDefinitions() {
		production = new DefaultListableBeanFactory();
		new XmlBeanDefinitionReader(production).loadBeanDefinitions("classpath:applicationContext-service.xml");
	}

	@Test
	public void refresh_shouldWireAdminServiceByTypeWhenAdminServiceIsCreatedFirst() throws Exception {
		try (GenericApplicationContext context = new GenericApplicationContext()) {
			AnnotationConfigUtils.registerAnnotationConfigProcessors(context);

			// registered first, so the refresh creates it before anything else
			context.registerBeanDefinition("adminService", serviceProxy("adminServiceTarget"));
			context.registerBeanDefinition("adminServiceTarget",
			    BeanDefinitionBuilder.genericBeanDefinition(AdministrationServiceImpl.class)
			            .addPropertyReference("globalPropertyCache", "globalPropertyCache").getBeanDefinition());
			copyFromProduction(context, "globalPropertyCache");

			context.registerBeanDefinition("serializationService", serviceProxy("serializationServiceTarget"));
			// a stand-in, as SerializationServiceImpl keeps its serializers in a static map other tests share; like
			// the real one, it has the serializer created first
			context.registerBean("serializationServiceTarget", SerializationService.class,
			    () -> mock(SerializationService.class), bd -> bd.setDependsOn("simpleXStreamSerializer"));
			copyFromProduction(context, "simpleXStreamSerializer");

			copyFromProduction(context, "allergyProperties");
			context.registerBean("conceptService", ConceptService.class, () -> mock(ConceptService.class));

			context.registerBean("apiCacheManager", SpringEmbeddedCacheManager.class, () -> {
				SpringEmbeddedCacheManager cacheManager = mock(SpringEmbeddedCacheManager.class);
				when(cacheManager.getNativeCacheManager()).thenReturn(mock(EmbeddedCacheManager.class));
				return cacheManager;
			});
			context.registerBean("adminDAO", AdministrationDAO.class, () -> mock(AdministrationDAO.class));
			context.registerBean("transactionManager", PlatformTransactionManager.class,
			    () -> mock(PlatformTransactionManager.class));
			context.registerBean("transactionAttributeSource", AnnotationTransactionAttributeSource.class);

			context.refresh();

			Field field = AllergyProperties.class.getDeclaredField("administrationService");
			field.setAccessible(true);
			Object administrationService = field.get(context.getBean(AllergyProperties.class));
			assertTrue(AopUtils.isAopProxy(administrationService), administrationService.getClass().getName());
		}
	}

	private static BeanDefinition serviceProxy(String target) {
		return BeanDefinitionBuilder.genericBeanDefinition(TransactionProxyFactoryBean.class)
		        .addPropertyReference("transactionManager", "transactionManager").addPropertyReference("target", target)
		        .addPropertyReference("transactionAttributeSource", "transactionAttributeSource").getBeanDefinition();
	}

	private static void copyFromProduction(GenericApplicationContext context, String beanName) {
		context.registerBeanDefinition(beanName, production.getBeanDefinition(beanName));
	}
}
