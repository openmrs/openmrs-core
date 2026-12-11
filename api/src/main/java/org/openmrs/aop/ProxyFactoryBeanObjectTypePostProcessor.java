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
import org.springframework.aop.target.EmptyTargetSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.config.TypedStringValue;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.interceptor.TransactionalProxy;
import org.springframework.util.ClassUtils;

/**
 * Declares the object type of every {@link AbstractSingletonProxyFactoryBean} definition, such as a
 * service defined with a {@link org.springframework.transaction.interceptor.TransactionProxyFactoryBean},
 * so that Spring can match it by type without creating it.
 * <p>
 * Without the declared type, every lookup by type made before such a factory bean exists has to
 * create it, together with its target and every bean the target references, just to learn what it
 * produces. With many services declared this way, as modules do, that makes autowiring by type slow
 * and creates beans earlier than their definitions would suggest.
 * <p>
 * Only definitions whose proxy type follows from the definitions alone are declared: an interface
 * proxy of a target given as a plain bean. Definitions that already declare their object type, set
 * {@code proxyInterfaces}, proxy the target class, or whose target is a factory bean, a
 * {@link TargetSource}, or created by a factory method are left for Spring to type, which it does by
 * creating them.
 *
 * @since 2.9.0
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
			if (properties.contains("proxyInterfaces") || isTrue(properties.get("proxyTargetClass"))
			        || isTrue(properties.get("optimize"))) {
				continue;
			}
			try {
				Class<?> targetClass = getTargetClass(beanFactory, properties.get("target"), classLoader);
				Class<?> proxyClass = targetClass == null ? null
				        : getInterfaceProxyClass(targetClass,
				            TransactionProxyFactoryBean.class.isAssignableFrom(factoryBeanClass), classLoader);
				if (proxyClass != null) {
					definition.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, proxyClass);
				}
			}
			catch (RuntimeException | LinkageError e) {
				log.debug("Could not determine the object type of {}, Spring will determine it", beanName, e);
			}
		}
	}

	private Class<?> getTargetClass(ConfigurableListableBeanFactory beanFactory, Object target, ClassLoader classLoader) {
		Class<?> targetClass = null;
		if (target instanceof RuntimeBeanReference) {
			String targetName = ((RuntimeBeanReference) target).getBeanName();
			// a factory method's declared return type may be narrower than the object it returns
			if (!beanFactory.isFactoryBean(targetName)
			        && beanFactory.getMergedBeanDefinition(targetName).getFactoryMethodName() == null) {
				targetClass = beanFactory.getType(targetName, false);
			}
		} else {
			BeanDefinition inner = null;
			if (target instanceof BeanDefinitionHolder) {
				inner = ((BeanDefinitionHolder) target).getBeanDefinition();
			} else if (target instanceof BeanDefinition) {
				inner = (BeanDefinition) target;
			}
			if (inner != null && inner.getBeanClassName() != null && inner.getFactoryMethodName() == null
			        && ClassUtils.isPresent(inner.getBeanClassName(), classLoader)) {
				targetClass = ClassUtils.resolveClassName(inner.getBeanClassName(), classLoader);
			}
		}
		// the proxy of a TargetSource proxies whatever it supplies, which only an instance can tell
		if (targetClass == null || FactoryBean.class.isAssignableFrom(targetClass)
		        || TargetSource.class.isAssignableFrom(targetClass)) {
			return null;
		}
		return targetClass;
	}

	private boolean isTrue(Object value) {
		Object raw = value instanceof TypedStringValue ? ((TypedStringValue) value).getValue() : value;
		return raw != null && Boolean.parseBoolean(raw.toString());
	}

	/**
	 * Mirrors {@link AbstractSingletonProxyFactoryBean#afterPropertiesSet()}, which proxies the
	 * target's interfaces, and {@link TransactionProxyFactoryBean}, which adds
	 * {@link TransactionalProxy}. The proxy is built around an empty target, which gives the same JDK
	 * proxy class without creating any bean. Returns null for a target without interfaces, which
	 * Spring proxies by class instead.
	 */
	private Class<?> getInterfaceProxyClass(Class<?> targetClass, boolean transactional, ClassLoader classLoader) {
		Class<?>[] interfaces = ClassUtils.getAllInterfacesForClass(targetClass, classLoader);
		if (interfaces.length == 0) {
			return null;
		}
		ProxyFactory proxyFactory = new ProxyFactory(interfaces);
		if (transactional) {
			proxyFactory.addInterface(TransactionalProxy.class);
		}
		proxyFactory.setTargetSource(EmptyTargetSource.forClass(targetClass));
		return proxyFactory.getProxy(classLoader).getClass();
	}
}
