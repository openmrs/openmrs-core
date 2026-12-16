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
import org.springframework.aop.target.LazyInitTargetSource;
import org.springframework.aop.target.PrototypeTargetSource;
import org.springframework.aop.target.SingletonTargetSource;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.config.TypedStringValue;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.interceptor.TransactionalProxy;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

		assertTypesPredictedWithoutCreation(beanFactory, TestService.class, TestServiceImpl.class, TransactionalProxy.class);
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
		assertTypesPredictedWithoutCreation(beanFactory, TestService.class, TestServiceImpl.class,
		    NoInterfaceServiceImpl.class);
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
	public void proxiesWithSpringTargetSources_shouldBeMatchedByTheSuppliedTargetsInterfacesWithoutBeingCreated() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("impl", new RootBeanDefinition(TestServiceImpl.class));
		RootBeanDefinition prototypeImpl = new RootBeanDefinition(TestServiceImpl.class);
		prototypeImpl.setScope(RootBeanDefinition.SCOPE_PROTOTYPE);
		beanFactory.registerBeanDefinition("prototypeImpl", prototypeImpl);
		RootBeanDefinition factoryMethodImpl = new RootBeanDefinition(ProxyFactoryBeanObjectTypePostProcessorTest.class);
		factoryMethodImpl.setFactoryMethodName("createService");
		beanFactory.registerBeanDefinition("factoryMethodImpl", factoryMethodImpl);

		RootBeanDefinition hotSwappable = new RootBeanDefinition(HotSwappableTargetSource.class);
		hotSwappable.getConstructorArgumentValues().addGenericArgumentValue(new RuntimeBeanReference("impl"));
		beanFactory.registerBeanDefinition("hotSwappable", hotSwappable);
		registerFactoryBean(beanFactory, "hotSwappableService", new RuntimeBeanReference("hotSwappable"));

		RootBeanDefinition singleton = new RootBeanDefinition(SingletonTargetSource.class);
		singleton.getConstructorArgumentValues().addIndexedArgumentValue(0,
		    new BeanDefinitionHolder(new RootBeanDefinition(TestServiceImpl.class), "inner"));
		registerFactoryBean(beanFactory, "singletonService", new BeanDefinitionHolder(singleton, "singleton"));

		RootBeanDefinition prototype = new RootBeanDefinition(PrototypeTargetSource.class);
		prototype.getPropertyValues().add("targetBeanName", new TypedStringValue("prototypeImpl"));
		beanFactory.registerBeanDefinition("prototype", prototype);
		registerFactoryBean(beanFactory, "prototypeService", new RuntimeBeanReference("prototype"));

		// the declared target class is what Spring proxies, however the target bean is created
		RootBeanDefinition lazy = new RootBeanDefinition(LazyInitTargetSource.class);
		lazy.getPropertyValues().add("targetBeanName", new TypedStringValue("factoryMethodImpl")).add("targetClass",
		    new TypedStringValue(MultiServiceImpl.class.getName()));
		beanFactory.registerBeanDefinition("lazy", lazy);
		registerFactoryBean(beanFactory, "lazyService", new RuntimeBeanReference("lazy"));

		postProcess(beanFactory);

		assertEquals(Set.of("hotSwappableService", "singletonService", "prototypeService", "lazyService"),
		    namesForType(beanFactory, TransactionalProxy.class));
		// factoryMethodImpl itself only matches OtherService once it is created
		assertTrue(beanFactory.isTypeMatch("lazyService", OtherService.class));
		assertTypesPredictedWithoutCreation(beanFactory, TestService.class, TargetSource.class, TransactionalProxy.class);
		assertTrue(beanFactory.isTypeMatch("lazyService", OtherService.class));
	}

	@Test
	public void proxyWithCustomTargetSource_shouldBeLeftForSpringToType() {
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerBeanDefinition("targetSource", new RootBeanDefinition(TestServiceTargetSource.class));
		registerFactoryBean(beanFactory, "service", new RuntimeBeanReference("targetSource"));

		postProcess(beanFactory);

		assertNull(beanFactory.getBeanDefinition("service").getAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE));
		assertTypesMatchAfterCreation(beanFactory, TestService.class, TargetSource.class);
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
	 * Like {@link #assertTypesMatchAfterCreation}, but also asserts that matching the given types
	 * created no bean, i.e. that every match was predicted from the bean definitions alone.
	 */
	private static void assertTypesPredictedWithoutCreation(DefaultListableBeanFactory beanFactory, Class<?>... types) {
		assertTypesMatchAfterCreation(beanFactory, true, types);
	}

	/**
	 * Asserts that no bean has been created yet, then creates them all and asserts that every given
	 * type is matched by the same bean names as it was before. Matching may create beans.
	 */
	private static void assertTypesMatchAfterCreation(DefaultListableBeanFactory beanFactory, Class<?>... types) {
		assertTypesMatchAfterCreation(beanFactory, false, types);
	}

	private static void assertTypesMatchAfterCreation(DefaultListableBeanFactory beanFactory, boolean predicted,
	        Class<?>... types) {
		assertEquals(0, beanFactory.getSingletonCount());
		Function<Class<?>, Set<String>> lookup = type -> namesForType(beanFactory, type);
		var before = Arrays.stream(types).collect(Collectors.toMap(Function.identity(), lookup));
		if (predicted) {
			assertEquals(0, beanFactory.getSingletonCount(), "beans created while matching by type");
		}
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

	public static class TestServiceTargetSource implements TargetSource {

		@Override
		public Class<?> getTargetClass() {
			return TestServiceImpl.class;
		}

		@Override
		public Object getTarget() {
			return new TestServiceImpl();
		}
	}
}
