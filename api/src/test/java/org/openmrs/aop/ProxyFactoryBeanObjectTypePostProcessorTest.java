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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.CohortService;
import org.openmrs.api.ConceptService;
import org.openmrs.api.ConditionService;
import org.openmrs.api.DatatypeService;
import org.openmrs.api.DiagnosisService;
import org.openmrs.api.EncounterService;
import org.openmrs.api.FormService;
import org.openmrs.api.LocationService;
import org.openmrs.api.MedicationDispenseService;
import org.openmrs.api.ObsService;
import org.openmrs.api.OrderService;
import org.openmrs.api.OrderSetService;
import org.openmrs.api.PatientService;
import org.openmrs.api.PersonService;
import org.openmrs.api.ProgramWorkflowService;
import org.openmrs.api.ProviderService;
import org.openmrs.api.SerializationService;
import org.openmrs.api.UserService;
import org.openmrs.api.VisitService;
import org.openmrs.hl7.HL7Service;
import org.openmrs.messagesource.MessageSourceService;
import org.openmrs.notification.AlertService;
import org.openmrs.notification.MessageService;
import org.openmrs.scheduler.SchedulerService;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.aop.target.HotSwappableTargetSource;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.interceptor.TransactionalProxy;

public class ProxyFactoryBeanObjectTypePostProcessorTest extends BaseContextSensitiveTest {

	@Autowired
	private ConfigurableApplicationContext applicationContext;

	@Test
	public void proxyFactoryBean_shouldBeMatchedByItsProxyTypeBeforeItIsCreated() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("impl"));
		registerFactoryBean(beanFactory, "innerService",
		    new BeanDefinitionHolder(new RootBeanDefinition(TestServiceImpl.class), "inner"));

		postProcess(beanFactory);

		Set<String> byInterface = namesForType(beanFactory, TestService.class);
		Set<String> byClass = namesForType(beanFactory, TestServiceImpl.class);
		Set<String> byTransactionalProxy = namesForType(beanFactory, TransactionalProxy.class);
		assertEquals(0, beanFactory.getSingletonCount());
		assertEquals(setOf("impl", "service", "innerService"), byInterface);
		// the proxies only implement the target's interfaces
		assertEquals(setOf("impl"), byClass);
		assertEquals(setOf("service", "innerService"), byTransactionalProxy);

		beanFactory.preInstantiateSingletons();
		assertEquals(byInterface, namesForType(beanFactory, TestService.class));
		assertEquals(byClass, namesForType(beanFactory, TestServiceImpl.class));
		assertEquals(byTransactionalProxy, namesForType(beanFactory, TransactionalProxy.class));
	}

	@Test
	public void classProxies_shouldBeLeftForSpringToType() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		beanFactory.registerBeanDefinition("noInterfaceImpl", new RootBeanDefinition(NoInterfaceServiceImpl.class));
		registerFactoryBean(beanFactory, "optimizedService", new RuntimeBeanReference("impl")).getPropertyValues()
		        .add("optimize", "true");
		registerFactoryBean(beanFactory, "classService", new RuntimeBeanReference("impl")).getPropertyValues()
		        .add("proxyTargetClass", "true");
		registerFactoryBean(beanFactory, "noInterfaceService", new RuntimeBeanReference("noInterfaceImpl"));

		postProcess(beanFactory);

		assertNoDeclaredType(beanFactory, "optimizedService", "classService", "noInterfaceService");
		assertEquals(setOf("impl", "optimizedService", "classService"),
		    namesForType(beanFactory, TestServiceImpl.class));
		assertEquals(setOf("noInterfaceImpl", "noInterfaceService"),
		    namesForType(beanFactory, NoInterfaceServiceImpl.class));
	}

	@Test
	public void proxyFactoryBeanWithFactoryBeanTarget_shouldStillBeMatchedByItsInterface() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("impl"));
		registerFactoryBean(beanFactory, "wrappingService", new RuntimeBeanReference("service"));

		postProcess(beanFactory);

		// its type is left to Spring, which creates it to find out
		assertNoDeclaredType(beanFactory, "wrappingService");
		assertEquals(setOf("impl", "service", "wrappingService"), namesForType(beanFactory, TestService.class));
	}

	@Test
	public void proxyFactoryBeanWithFactoryMethodTarget_shouldBeMatchedByAllInterfacesOfTheCreatedTarget() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		RootBeanDefinition target = new RootBeanDefinition(ProxyFactoryBeanObjectTypePostProcessorTest.class);
		target.setFactoryMethodName("createService");
		beanFactory.registerBeanDefinition("impl", target);
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("impl"));

		postProcess(beanFactory);

		assertNoDeclaredType(beanFactory, "service");
		assertTrue(namesForType(beanFactory, OtherService.class).contains("service"));
	}

	@Test
	public void proxyFactoryBeanWithTargetSourceTarget_shouldBeMatchedByTheSuppliedTargetsInterfaces() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		RootBeanDefinition targetSource = new RootBeanDefinition(HotSwappableTargetSource.class);
		targetSource.getConstructorArgumentValues().addGenericArgumentValue(new RuntimeBeanReference("impl"));
		beanFactory.registerBeanDefinition("targetSource", targetSource);
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("targetSource"));

		postProcess(beanFactory);

		assertNoDeclaredType(beanFactory, "service");
		assertEquals(setOf("impl", "service"), namesForType(beanFactory, TestService.class));
	}

	@Test
	public void coreServices_shouldDeclareTheirObjectType() {
		ConfigurableListableBeanFactory beanFactory = applicationContext.getBeanFactory();
		assertAll(coreServices().entrySet().stream().map(service -> (Executable) () -> {
			Object declared = beanFactory.getBeanDefinition(service.getValue())
			        .getAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE);
			assertNotNull(declared, service.getValue());
			Class<?> declaredType = (Class<?>) declared;
			assertTrue(service.getKey().isAssignableFrom(declaredType), service.getValue());
			assertTrue(TransactionalProxy.class.isAssignableFrom(declaredType), service.getValue());
		}));
	}

	@Test
	public void coreServiceInterfaces_shouldResolveByTypeToTheirProxy() {
		assertAll(coreServices().entrySet().stream().map(service -> (Executable) () -> assertSame(
		    applicationContext.getBean(service.getValue()), applicationContext.getBean(service.getKey()),
		    service.getValue())));
	}

	private static Map<Class<?>, String> coreServices() {
		Map<Class<?>, String> services = new LinkedHashMap<>();
		services.put(PatientService.class, "patientService");
		services.put(PersonService.class, "personService");
		services.put(ConceptService.class, "conceptService");
		services.put(UserService.class, "userService");
		services.put(ObsService.class, "obsService");
		services.put(EncounterService.class, "encounterService");
		services.put(LocationService.class, "locationService");
		services.put(OrderService.class, "orderService");
		services.put(ConditionService.class, "conditionService");
		services.put(DiagnosisService.class, "diagnosisService");
		services.put(MedicationDispenseService.class, "medicationDispenseService");
		services.put(OrderSetService.class, "orderSetService");
		services.put(FormService.class, "formService");
		services.put(AdministrationService.class, "adminService");
		services.put(DatatypeService.class, "datatypeService");
		services.put(ProgramWorkflowService.class, "programWorkflowService");
		services.put(MessageService.class, "messageService");
		services.put(CohortService.class, "cohortService");
		services.put(AlertService.class, "alertService");
		services.put(SerializationService.class, "serializationService");
		services.put(HL7Service.class, "hL7Service");
		services.put(MessageSourceService.class, "messageSourceService");
		services.put(VisitService.class, "visitService");
		services.put(ProviderService.class, "providerService");
		services.put(SchedulerService.class, "schedulerService");
		return services;
	}

	private static RootBeanDefinition registerFactoryBean(DefaultListableBeanFactory beanFactory, String name,
	        Object target) {
		RootBeanDefinition definition = new RootBeanDefinition(TransactionProxyFactoryBean.class);
		definition.getPropertyValues().add("target", target).add("transactionAttributeSource",
		    new AnnotationTransactionAttributeSource());
		beanFactory.registerBeanDefinition(name, definition);
		return definition;
	}

	private static void postProcess(DefaultListableBeanFactory beanFactory) {
		new ProxyFactoryBeanObjectTypePostProcessor().postProcessBeanFactory(beanFactory);
		// the application context does the same after running its post processors
		beanFactory.clearMetadataCache();
	}

	private static void assertNoDeclaredType(DefaultListableBeanFactory beanFactory, String... names) {
		assertAll(Arrays.stream(names).map(name -> (Executable) () -> assertNull(
		    beanFactory.getBeanDefinition(name).getAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE), name)));
	}

	private static Set<String> namesForType(DefaultListableBeanFactory beanFactory, Class<?> type) {
		return setOf(beanFactory.getBeanNamesForType(type));
	}

	private static Set<String> setOf(String... names) {
		return new HashSet<>(Arrays.asList(names));
	}

	public static TestService createService() {
		return new MultiServiceImpl();
	}

	public interface TestService {}

	public interface OtherService {}

	public static class TestServiceImpl implements TestService {}

	public static class MultiServiceImpl implements TestService, OtherService {}

	public static class NoInterfaceServiceImpl {}
}
