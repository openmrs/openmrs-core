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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.TargetSource;
import org.springframework.aop.framework.AbstractSingletonProxyFactoryBean;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.target.AbstractBeanFactoryBasedTargetSource;
import org.springframework.aop.target.EmptyTargetSource;
import org.springframework.aop.target.HotSwappableTargetSource;
import org.springframework.aop.target.SingletonTargetSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.ConstructorArgumentValues;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.config.TypedStringValue;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.interceptor.TransactionalProxy;
import org.springframework.util.ClassUtils;

/**
 * Declares the object type of every {@link AbstractSingletonProxyFactoryBean} definition, such as a
 * module service defined with a {@link TransactionProxyFactoryBean}, so that Spring can match it by
 * type without creating it.
 * <p>
 * Without the declared type, the first lookup by type made while the core advisors are being
 * created fully creates such a factory bean together with its target, and with it every core
 * service the target references. Those core services are then proxied before the advisors exist and
 * run without authorization, required data handling, transactions or caching.
 * <p>
 * A {@link TargetSource} target is typed by the target it supplies, which can only be read from the
 * definitions of Spring's own target sources: a {@link SingletonTargetSource} or
 * {@link HotSwappableTargetSource} given its target as a constructor argument, or an
 * {@link AbstractBeanFactoryBasedTargetSource} given a {@code targetClass} or
 * {@code targetBeanName}.
 * <p>
 * Definitions that already declare their object type or set {@code proxyInterfaces}, and those
 * whose target is a factory bean, any other {@link TargetSource} or created by a factory method,
 * are left for Spring to type, which it does by creating them.
 *
 * @since 3.0.0
 */
public class ProxyFactoryBeanObjectTypePostProcessor implements BeanFactoryPostProcessor {

	private static final Logger log = LoggerFactory.getLogger(ProxyFactoryBeanObjectTypePostProcessor.class);

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		ClassLoader classLoader = beanFactory.getBeanClassLoader();
		for (String beanName : beanFactory.getBeanDefinitionNames()) {
			BeanDefinition definition = beanFactory.getBeanDefinition(beanName);
			if (definition.getAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE) != null) {
				continue;
			}
			BeanDefinition merged = beanFactory.getMergedBeanDefinition(beanName);
			String className = merged.getBeanClassName();
			if (merged.isAbstract() || className == null || !ClassUtils.isPresent(className, classLoader)) {
				continue;
			}
			Class<?> factoryBeanClass = ClassUtils.resolveClassName(className, classLoader);
			if (!AbstractSingletonProxyFactoryBean.class.isAssignableFrom(factoryBeanClass)) {
				continue;
			}
			MutablePropertyValues properties = merged.getPropertyValues();
			if (properties.contains("proxyInterfaces")) {
				continue;
			}
			try {
				Class<?> targetClass = getTargetClass(beanFactory, properties.get("target"), classLoader);
				if (targetClass != null) {
					boolean proxyTargetClass = isTrue(properties.get("proxyTargetClass"))
					        || isTrue(properties.get("optimize"));
					definition.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, getProxyClass(targetClass, proxyTargetClass,
					    TransactionProxyFactoryBean.class.isAssignableFrom(factoryBeanClass), classLoader));
				}
			} catch (RuntimeException | LinkageError e) {
				log.debug("Could not determine the object type of {}, Spring will determine it", beanName, e);
			}
		}
	}

	private Class<?> getTargetClass(ConfigurableListableBeanFactory beanFactory, Object target, ClassLoader classLoader) {
		Class<?> targetClass = null;
		BeanDefinition targetDefinition = null;
		if (target instanceof RuntimeBeanReference reference) {
			String targetName = reference.getBeanName();
			// a factory method's declared return type may be narrower than the object it returns
			if (!beanFactory.isFactoryBean(targetName)
			        && beanFactory.getMergedBeanDefinition(targetName).getFactoryMethodName() == null) {
				targetDefinition = beanFactory.getMergedBeanDefinition(targetName);
				targetClass = beanFactory.getType(targetName, false);
			}
		} else {
			BeanDefinition inner = target instanceof BeanDefinitionHolder holder ? holder.getBeanDefinition()
			        : target instanceof BeanDefinition definition ? definition : null;
			if (inner != null && inner.getBeanClassName() != null && inner.getFactoryMethodName() == null
			        && ClassUtils.isPresent(inner.getBeanClassName(), classLoader)) {
				targetDefinition = inner;
				targetClass = ClassUtils.resolveClassName(inner.getBeanClassName(), classLoader);
			}
		}
		if (targetClass == null || FactoryBean.class.isAssignableFrom(targetClass)) {
			return null;
		}
		if (TargetSource.class.isAssignableFrom(targetClass)) {
			return getTargetSourceTargetClass(beanFactory, targetDefinition, targetClass, classLoader);
		}
		return targetClass;
	}

	/**
	 * Returns the class of the target a {@link TargetSource} definition supplies, or null when only an
	 * instance of it can tell.
	 */
	private Class<?> getTargetSourceTargetClass(ConfigurableListableBeanFactory beanFactory, BeanDefinition definition,
	        Class<?> targetSourceClass, ClassLoader classLoader) {
		if (targetSourceClass == SingletonTargetSource.class || targetSourceClass == HotSwappableTargetSource.class) {
			ConstructorArgumentValues arguments = definition.getConstructorArgumentValues();
			if (arguments.getArgumentCount() != 1) {
				return null;
			}
			ConstructorArgumentValues.ValueHolder argument = arguments.getIndexedArgumentValue(0, null);
			if (argument == null) {
				argument = arguments.getGenericArgumentValues().get(0);
			}
			return getTargetClass(beanFactory, argument.getValue(), classLoader);
		}
		// subclasses that override getTargetClass() may supply something else
		if (AbstractBeanFactoryBasedTargetSource.class.isAssignableFrom(targetSourceClass)
		        && ClassUtils.getMethod(targetSourceClass, "getTargetClass")
		                .getDeclaringClass() == AbstractBeanFactoryBasedTargetSource.class) {
			MutablePropertyValues properties = definition.getPropertyValues();
			Object declaredClass = getStringValue(properties.get("targetClass"));
			if (declaredClass instanceof Class<?> type) {
				return type;
			}
			if (declaredClass instanceof String name) {
				return ClassUtils.resolveClassName(name, classLoader);
			}
			if (getStringValue(properties.get("targetBeanName")) instanceof String targetBeanName) {
				return getTargetClass(beanFactory, new RuntimeBeanReference(targetBeanName), classLoader);
			}
		}
		return null;
	}

	private Object getStringValue(Object value) {
		return value instanceof TypedStringValue typed ? typed.getValue() : value;
	}

	private boolean isTrue(Object value) {
		Object raw = getStringValue(value);
		return raw != null && Boolean.parseBoolean(raw.toString());
	}

	/**
	 * Mirrors {@link AbstractSingletonProxyFactoryBean#afterPropertiesSet()}: the target's interfaces
	 * are proxied unless the target class is proxied or it has no interfaces. Like
	 * {@code proxyTargetClass}, {@code optimize} makes Spring proxy the target class, see
	 * {@link org.springframework.aop.framework.DefaultAopProxyFactory}. A
	 * {@link TransactionProxyFactoryBean} also adds {@link TransactionalProxy} to an interface proxy.
	 */
	private Class<?> getProxyClass(Class<?> targetClass, boolean proxyTargetClass, boolean transactional,
	        ClassLoader classLoader) {
		Class<?>[] interfaces = ClassUtils.getAllInterfacesForClass(targetClass, classLoader);
		if (proxyTargetClass || interfaces.length == 0) {
			return targetClass;
		}
		ProxyFactory proxyFactory = new ProxyFactory(interfaces);
		if (transactional) {
			proxyFactory.addInterface(TransactionalProxy.class);
		}
		proxyFactory.setTargetSource(EmptyTargetSource.forClass(targetClass));
		return proxyFactory.getProxyClass(classLoader);
	}
}
