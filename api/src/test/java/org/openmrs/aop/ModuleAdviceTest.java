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

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Visit;
import org.openmrs.annotation.Authorized;
import org.openmrs.aop.event.SaveServiceEvent;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.OpenmrsService;
import org.openmrs.api.ValidationException;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ServiceContext;
import org.openmrs.api.impl.BaseOpenmrsService;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class ModuleAdviceTest extends BaseContextSensitiveTest {

	/**
	 * Thrown by an advice to end the call before it reaches the service implementation. A test that
	 * gets this exception knows that the advice ran.
	 */
	private static class StoppedByAdviceException extends RuntimeException {

		private static final long serialVersionUID = 1L;
	}

	/** A service declared the way modules declare theirs. */
	public interface ExampleModuleService extends OpenmrsService {

		@Authorized(PrivilegeConstants.EDIT_VISITS)
		Visit saveVisit(Visit visit);
	}

	public static class ExampleModuleServiceImpl extends BaseOpenmrsService implements ExampleModuleService {

		@Override
		@Transactional
		public Visit saveVisit(Visit visit) {
			return visit;
		}
	}

	@Autowired
	private ApplicationEventMulticaster eventMulticaster;

	private final List<Runnable> cleanups = new ArrayList<>();

	/** Declares the same beans as a module's moduleApplicationContext.xml does. */
	@BeforeEach
	public void declareExampleModuleService() {
		DefaultListableBeanFactory beanFactory = (DefaultListableBeanFactory) applicationContext
		        .getAutowireCapableBeanFactory();
		beanFactory.registerBeanDefinition("exampleModuleServiceTarget",
		    BeanDefinitionBuilder.genericBeanDefinition(ExampleModuleServiceImpl.class).getBeanDefinition());
		beanFactory.registerBeanDefinition("exampleModuleService",
		    BeanDefinitionBuilder.genericBeanDefinition(TransactionProxyFactoryBean.class)
		            .addPropertyReference("transactionManager", "transactionManager")
		            .addPropertyReference("target", "exampleModuleServiceTarget")
		            .addPropertyReference("preInterceptors", "serviceInterceptors")
		            .addPropertyReference("transactionAttributeSource", "transactionAttributeSource").getBeanDefinition());
		cleanups.add(() -> {
			beanFactory.removeBeanDefinition("exampleModuleService");
			beanFactory.removeBeanDefinition("exampleModuleServiceTarget");
		});
		ServiceContext.getInstance().setService(ExampleModuleService.class, beanFactory.getBean("exampleModuleService"));
	}

	@AfterEach
	public void cleanUp() {
		cleanups.forEach(Runnable::run);
	}

	private void addAdvice(MethodInterceptor advice) {
		Context.addAdvice(ExampleModuleService.class, advice);
		cleanups.add(() -> Context.removeAdvice(ExampleModuleService.class, advice));
	}

	/** Adds an advice that fails the test if it runs. */
	private void addFailingAdvice() {
		addAdvice(invocation -> fail("The advice ran"));
	}

	private static ExampleModuleService service() {
		return Context.getService(ExampleModuleService.class);
	}

	@Test
	public void shouldNotRunAdviceForACallTheUserIsNotAuthorizedToMake() {
		addFailingAdvice();
		Visit visit = Context.getVisitService().getVisit(1);
		ExampleModuleService service = service();
		Context.logout();

		assertThrows(APIAuthenticationException.class, () -> service.saveVisit(visit));
	}

	@Test
	public void shouldNotRunAdviceForAnObjectThatFailsValidation() {
		addFailingAdvice();
		Visit visit = Context.getVisitService().getVisit(1);
		// VisitValidator rejects a visit that stops before it starts
		visit.setStopDatetime(new Date(visit.getStartDatetime().getTime() - 1000));

		assertThrows(ValidationException.class, () -> service().saveVisit(visit));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldRunAdviceInTheTransactionTheServiceBegins() {
		// No test transaction, so any transaction active in the advice is the one the service began
		Context.openSessionWithCurrentUser();
		cleanups.add(Context::closeSessionWithCurrentUser);
		addAdvice(invocation -> {
			assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
			throw new StoppedByAdviceException();
		});

		assertThrows(StoppedByAdviceException.class, () -> service().saveVisit(null));
	}

	@Test
	public void shouldPublishOneSaveEventWhenTheServiceSavesAnObject() {
		List<Object> savedEntities = new ArrayList<>();
		ApplicationListener<ApplicationEvent> listener = event -> {
			if (event instanceof PayloadApplicationEvent<?> payloadEvent
			        && payloadEvent.getPayload() instanceof SaveServiceEvent<?> saveEvent) {
				savedEntities.add(saveEvent.getEntity());
			}
		};
		eventMulticaster.addApplicationListener(listener);
		cleanups.add(() -> eventMulticaster.removeApplicationListener(listener));
		Visit visit = Context.getVisitService().getVisit(1);

		service().saveVisit(visit);

		assertEquals(1, savedEntities.size());
		assertSame(visit, savedEntities.get(0));
	}
}
