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

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.aopalliance.aop.Advice;
import org.aopalliance.intercept.MethodInterceptor;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openmrs.Patient;
import org.openmrs.Visit;
import org.openmrs.annotation.Authorized;
import org.openmrs.aop.event.SaveServiceEvent;
import org.openmrs.api.APIAuthenticationException;
import org.openmrs.api.OpenmrsService;
import org.openmrs.api.ServiceNotFoundException;
import org.openmrs.api.ValidationException;
import org.openmrs.api.VisitService;
import org.openmrs.api.context.Context;
import org.openmrs.api.context.ServiceContext;
import org.openmrs.api.impl.BaseOpenmrsService;
import org.openmrs.api.impl.VisitServiceImpl;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.util.PrivilegeConstants;
import org.springframework.aop.Advisor;
import org.springframework.aop.MethodBeforeAdvice;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.ApplicationEventMulticaster;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
	private PlatformTransactionManager transactionManager;

	@Autowired
	private SessionFactory sessionFactory;

	@Autowired
	@Qualifier("visitService")
	private VisitService injectedVisitService;

	@Autowired
	private ApplicationEventMulticaster eventMulticaster;

	private final List<Runnable> cleanups = new ArrayList<>();

	@AfterEach
	public void cleanUp() {
		cleanups.forEach(Runnable::run);
	}

	/*
	 * Opens a Hibernate session for tests marked with @Transactional(propagation = NOT_SUPPORTED),
	 * which may otherwise have none.
	 */
	private void openSession() {
		Context.openSessionWithCurrentUser();
		cleanups.add(Context::closeSessionWithCurrentUser);
	}

	/*
	 * Tests without a transaction commit their changes, so this resets the database to the standard
	 * test data.
	 */
	private void restoreData() throws SQLException {
		deleteAllData();
		baseSetupWithStandardDataAndAuthentication();
	}

	private void addAdvice(Class<?> service, Advice advice) {
		Context.addAdvice(service, advice);
		cleanups.add(() -> Context.removeAdvice(service, advice));
	}

	private void addAdvisor(Class<?> service, Advisor advisor) {
		Context.addAdvisor(service, advisor);
		cleanups.add(() -> Context.removeAdvisor(service, advisor));
	}

	/** Adds an advice to VisitService that acts on saveVisit only. */
	private void addSaveVisitAdvice(MethodInterceptor saveVisitAdvice) {
		addAdvice(VisitService.class, onlyFor("saveVisit", saveVisitAdvice));
	}

	private static MethodInterceptor onlyFor(String methodName, MethodInterceptor advice) {
		return invocation -> methodName.equals(invocation.getMethod().getName()) ? advice.invoke(invocation)
		        : invocation.proceed();
	}

	/** Adds an advice to saveVisit that fails the test if it runs. */
	private void addFailingAdvice() {
		addSaveVisitAdvice(invocation -> fail("The advice ran"));
	}

	/**
	 * Adds an advice that asserts that a transaction is active and then stops the call, so nothing is
	 * saved.
	 */
	private void addTransactionCheckingAdvice() {
		addSaveVisitAdvice(invocation -> {
			assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
			throw new StoppedByAdviceException();
		});
	}

	/**
	 * Adds advice that wraps saveVisit in its own transaction, as a module does when its changes must
	 * be saved or rolled back together with the visit.
	 */
	private void addTransactionalAdvice() {
		addSaveVisitAdvice(invocation -> new TransactionTemplate(transactionManager).execute(status -> {
			try {
				return invocation.proceed();
			} catch (RuntimeException e) {
				throw e;
			} catch (Throwable e) {
				throw new IllegalStateException(e);
			}
		}));
	}

	/** Returns visit 1 with its stop before its start, so it fails validation. */
	private Visit invalidVisit() {
		Visit visit = Context.getVisitService().getVisit(1);
		visit.setStopDatetime(new Date(visit.getStartDatetime().getTime() - 1000));
		return visit;
	}

	@Test
	public void shouldNotRunAdviceForACallTheUserIsNotAuthorizedToMake() {
		addFailingAdvice();
		Visit visit = Context.getVisitService().getVisit(1);
		Context.logout();

		assertThrows(APIAuthenticationException.class, () -> Context.getVisitService().saveVisit(visit));
	}

	@Test
	public void shouldNotRunAdviceForAnObjectThatFailsValidation() {
		addFailingAdvice();
		Visit visit = invalidVisit();

		assertThrows(ValidationException.class, () -> Context.getVisitService().saveVisit(visit));
	}

	@Test
	public void shouldSetRequiredDataBeforeAdviceRuns() {
		Visit visit = new Visit(Context.getPatientService().getPatient(2), Context.getVisitService().getVisitType(1),
		        new Date());
		Context.getVisitService().saveVisit(visit);
		addAdvice(VisitService.class, onlyFor("voidVisit", invocation -> {
			// voidedBy is required data, so it is still null if this advice runs too early
			assertEquals(Context.getAuthenticatedUser(), visit.getVoidedBy());
			throw new StoppedByAdviceException();
		}));

		assertThrows(StoppedByAdviceException.class, () -> Context.getVisitService().voidVisit(visit, "test"));
	}

	@Test
	public void shouldGiveAdviceTheServiceImplementationAsItsTarget() {
		addAdvice(VisitService.class, (MethodBeforeAdvice) (method, args, target) -> {
			assertThat(target, instanceOf(VisitServiceImpl.class));
			throw new StoppedByAdviceException();
		});

		assertThrows(StoppedByAdviceException.class, () -> Context.getVisitService().getVisit(1));
	}

	@Test
	public void shouldMatchAnAdvisorToAnnotationsOnTheServiceImplementation() {
		// @Transactional is on VisitServiceImpl's methods, not on VisitService's, so this advisor only
		// matches if Spring gives it the implementation class.
		MethodInterceptor advice = invocation -> {
			throw new StoppedByAdviceException();
		};
		addAdvisor(VisitService.class,
		    new DefaultPointcutAdvisor(AnnotationMatchingPointcut.forMethodAnnotation(Transactional.class), advice));

		assertThrows(StoppedByAdviceException.class, () -> Context.getVisitService().getVisit(1));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldRunAdviceInTheTransactionTheServiceBegins() {
		// No test transaction, so any transaction active in the advice is the one the service began
		openSession();
		addTransactionCheckingAdvice();
		Visit visit = Context.getVisitService().getVisit(1);

		assertThrows(StoppedByAdviceException.class, () -> Context.getVisitService().saveVisit(visit));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldRunAdviceInTheTransactionTheServiceBeginsWhenTheServiceIsInjected() {
		// No test transaction, so any transaction active in the advice is the one the service began
		openSession();
		addTransactionCheckingAdvice();
		Visit visit = injectedVisitService.getVisit(1);

		assertThrows(StoppedByAdviceException.class, () -> injectedVisitService.saveVisit(visit));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldRunAdviceOnEveryServiceInTheTransactionTheServiceBegins() {
		// No test transaction, so any transaction active in the advice is the one the service began
		openSession();
		// Finds the services instead of listing them, so that it also covers services added later.
		Set<String> checked = new TreeSet<>();
		Set<String> outsideTransaction = new TreeSet<>();
		for (Class<?> service : registeredServices()) {
			Optional<Method> method = methodThatBeginsATransaction(service);
			if (!method.isPresent()) {
				continue;
			}
			addAdvice(service, onlyFor(method.get().getName(), invocation -> {
				checked.add(service.getSimpleName());
				if (!TransactionSynchronizationManager.isActualTransactionActive()) {
					outsideTransaction.add(service.getSimpleName());
				}
				throw new StoppedByAdviceException();
			}));

			Object[] args = Stream.of(method.get().getParameterTypes()).map(ModuleAdviceTest::emptyValue).toArray();
			assertThrows(StoppedByAdviceException.class,
			    () -> ReflectionUtils.invokeMethod(method.get(), Context.getService(service), args), method.toString());
		}

		assertThat("services checked: " + checked, checked.size(), greaterThan(20));
		assertThat("services whose advice runs outside their transaction", outsideTransaction, is(empty()));
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldRunAdviceOnAModuleServiceInTheTransactionTheServiceBegins() {
		// No test transaction, so any transaction active in the advice is the one the service began
		openSession();
		ServiceContext.getInstance().setService(ExampleModuleService.class, declareExampleModuleService());
		addAdvice(ExampleModuleService.class, (MethodInterceptor) invocation -> {
			assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
			throw new StoppedByAdviceException();
		});

		assertThrows(StoppedByAdviceException.class, () -> Context.getService(ExampleModuleService.class).saveVisit(null));
	}

	@Test
	public void shouldNotRunAdviceOnAModuleServiceForACallTheUserIsNotAuthorizedToMake() {
		ServiceContext.getInstance().setService(ExampleModuleService.class, declareExampleModuleService());
		addAdvice(ExampleModuleService.class, (MethodInterceptor) invocation -> fail("The advice ran"));
		Visit visit = Context.getVisitService().getVisit(1);
		Context.logout();

		assertThrows(APIAuthenticationException.class,
		    () -> Context.getService(ExampleModuleService.class).saveVisit(visit));
	}

	@Test
	public void shouldNotRunAdviceOnAModuleServiceForAnObjectThatFailsValidation() {
		ServiceContext.getInstance().setService(ExampleModuleService.class, declareExampleModuleService());
		addAdvice(ExampleModuleService.class, (MethodInterceptor) invocation -> fail("The advice ran"));
		Visit visit = invalidVisit();

		assertThrows(ValidationException.class, () -> Context.getService(ExampleModuleService.class).saveVisit(visit));
	}

	@Test
	public void shouldPublishOneSaveEventWhenAModuleServiceSavesAnObject() {
		ServiceContext.getInstance().setService(ExampleModuleService.class, declareExampleModuleService());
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

		Context.getService(ExampleModuleService.class).saveVisit(visit);

		assertEquals(1, savedEntities.size());
		assertSame(visit, savedEntities.get(0));
	}

	/**
	 * Declares the same beans as a module's moduleApplicationContext.xml does, and removes them after
	 * the test.
	 */
	private Object declareExampleModuleService() {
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
		return beanFactory.getBean("exampleModuleService");
	}

	/**
	 * Returns the interface of each service bean that can be looked up with {@link Context#getService}.
	 */
	private Set<Class<?>> registeredServices() {
		Set<Class<?>> services = new TreeSet<>(Comparator.comparing(Class::getName));
		for (OpenmrsService bean : applicationContext.getBeansOfType(OpenmrsService.class).values()) {
			for (Class<?> type : ClassUtils.getAllInterfacesForClass(bean.getClass())) {
				if (OpenmrsService.class.isAssignableFrom(type) && isRegistered(type)) {
					services.add(type);
				}
			}
		}
		return services;
	}

	private static boolean isRegistered(Class<?> type) {
		try {
			Context.getService(type);
			return true;
		} catch (ServiceNotFoundException e) {
			return false;
		}
	}

	private static Optional<Method> methodThatBeginsATransaction(Class<?> service) {
		Class<?> implementation = AopProxyUtils.ultimateTargetClass(Context.getService(service));
		AnnotationTransactionAttributeSource attributes = new AnnotationTransactionAttributeSource();
		return Stream.of(service.getMethods()).filter(method -> {
			TransactionAttribute attribute = attributes.getTransactionAttribute(method, implementation);
			return attribute != null && attribute.getPropagationBehavior() == TransactionAttribute.PROPAGATION_REQUIRED;
		}).min(Comparator.comparing(Method::toString));
	}

	/** Returns zero or false for a primitive type and null for any other type. */
	private static Object emptyValue(Class<?> type) {
		return type.isPrimitive() ? Array.get(Array.newInstance(type, 1), 0) : null;
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldRollBackTheSaveWhenAdviceFailsAfterProceed() throws SQLException {
		openSession();
		try {
			addSaveVisitAdvice(invocation -> {
				invocation.proceed();
				throw new StoppedByAdviceException();
			});
			Visit visit = Context.getVisitService().getVisit(1);
			Date stopDatetime = visit.getStopDatetime();
			visit.setStopDatetime(new Date());

			assertThrows(StoppedByAdviceException.class, () -> Context.getVisitService().saveVisit(visit));
			// Clear the session so that getVisit reads the visit from the database, not the changed copy
			// in memory
			sessionFactory.getCurrentSession().clear();
			assertEquals(stopDatetime, Context.getVisitService().getVisit(1).getStopDatetime());
		} finally {
			restoreData();
		}
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldLetTheCallersTransactionCommitAfterARejectedSave() throws SQLException {
		openSession();
		try {
			addTransactionalAdvice();

			// If the advice ran before validation, the ValidationException would pass through its
			// transaction, which joins this one, and mark this one rollback-only, so it could not commit
			assertDoesNotThrow(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				Visit visit = invalidVisit();
				assertThrows(ValidationException.class, () -> Context.getVisitService().saveVisit(visit));
			}));
		} finally {
			restoreData();
		}
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	public void shouldNotClearTheCallersSessionAfterARejectedSave() {
		openSession();
		addTransactionalAdvice();
		Patient patient = Context.getPatientService().getPatient(2);
		Visit visit = invalidVisit();

		// If the advice ran before validation, the ValidationException would roll back the advice's
		// transaction, and that rollback clears the session
		assertThrows(ValidationException.class, () -> Context.getVisitService().saveVisit(visit));
		assertTrue(sessionFactory.getCurrentSession().contains(patient));
	}
}
