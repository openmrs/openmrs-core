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

import java.util.Arrays;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.aop.TargetSource;
import org.springframework.aop.target.HotSwappableTargetSource;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.interceptor.TransactionalProxy;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Each test checks the by-type lookups after the post processor runs, before any bean is created,
 * against the same lookups once Spring has created every bean.
 */
public class ProxyFactoryBeanObjectTypePostProcessorTest {

	@Test
	public void interfaceProxies_shouldBeMatchedByTheirProxyTypeBeforeTheyAreCreated() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("impl"));
		registerFactoryBean(beanFactory, "innerService",
		    new BeanDefinitionHolder(new RootBeanDefinition(TestServiceImpl.class), "inner"));

		postProcess(beanFactory);

		assertTypesMatchAfterCreation(beanFactory, TestService.class, TestServiceImpl.class, TransactionalProxy.class);
		assertEquals(Set.of("impl", "service", "innerService"), namesForType(beanFactory, TestService.class));
		assertEquals(Set.of("service", "innerService"), namesForType(beanFactory, TransactionalProxy.class));
	}

	@Test
	public void classProxies_shouldBeMatchedByTheirTargetClassBeforeTheyAreCreated() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		beanFactory.registerBeanDefinition("noInterfaceImpl", new RootBeanDefinition(NoInterfaceServiceImpl.class));
		registerFactoryBean(beanFactory, "optimizedService", new RuntimeBeanReference("impl")).getPropertyValues()
		        .add("optimize", "true");
		registerFactoryBean(beanFactory, "classService", new RuntimeBeanReference("impl")).getPropertyValues()
		        .add("proxyTargetClass", "true");
		registerFactoryBean(beanFactory, "noInterfaceService", new RuntimeBeanReference("noInterfaceImpl"));

		postProcess(beanFactory);

		// Spring only decides how to proxy these when it creates them, so only their target class is declared and
		// Spring's marker interfaces, such as TransactionalProxy, match once they are created
		assertTypesMatchAfterCreation(beanFactory, TestService.class, TestServiceImpl.class, NoInterfaceServiceImpl.class);
	}

	@Test
	public void proxyWithFactoryMethodTarget_shouldBeMatchedByAllInterfacesOfTheCreatedTarget() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		RootBeanDefinition target = new RootBeanDefinition(ProxyFactoryBeanObjectTypePostProcessorTest.class);
		target.setFactoryMethodName("createService");
		beanFactory.registerBeanDefinition("impl", target);
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("impl"));

		postProcess(beanFactory);

		// the target itself is typed by the factory method's declared return type until it is created
		assertTrue(beanFactory.isTypeMatch("service", OtherService.class));
	}

	@Test
	public void proxyWithTargetSourceTarget_shouldBeMatchedByTheSuppliedTargetsInterfaces() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		RootBeanDefinition targetSource = new RootBeanDefinition(HotSwappableTargetSource.class);
		targetSource.getConstructorArgumentValues().addGenericArgumentValue(new RuntimeBeanReference("impl"));
		beanFactory.registerBeanDefinition("targetSource", targetSource);
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("targetSource"));

		postProcess(beanFactory);

		assertTypesMatchAfterCreation(beanFactory, TestService.class, TargetSource.class);
		assertEquals(Set.of("impl", "service"), namesForType(beanFactory, TestService.class));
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

	/**
	 * Asserts that no bean has been created yet, then creates them all and asserts that every given
	 * type is matched by the same bean names as it was before.
	 */
	private static void assertTypesMatchAfterCreation(DefaultListableBeanFactory beanFactory, Class<?>... types) {
		assertEquals(0, beanFactory.getSingletonCount());
		Function<Class<?>, Set<String>> lookup = type -> namesForType(beanFactory, type);
		var before = Arrays.stream(types).collect(Collectors.toMap(Function.identity(), lookup));
		beanFactory.preInstantiateSingletons();
		assertAll(Arrays.stream(types)
		        .map(type -> (Executable) () -> assertEquals(lookup.apply(type), before.get(type), type.getSimpleName())));
	}

	private static Set<String> namesForType(DefaultListableBeanFactory beanFactory, Class<?> type) {
		return Set.of(beanFactory.getBeanNamesForType(type));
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
