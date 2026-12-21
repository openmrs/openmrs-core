/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.db;

import java.util.Collections;

import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.openmrs.Person;
import org.openmrs.PersonName;
import org.openmrs.User;
import org.openmrs.api.context.Context;
import org.openmrs.spring.OpenmrsDelegatingPasswordEncoder;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

abstract class PasswordMigrationTestSupport extends BaseContextSensitiveTest {

	protected static final String LEGACY_SALT = "c788c6ad82a157b712392ca695dfcf2eed193d7f";

	@Autowired
	protected ApplicationContext applicationContext;

	@Autowired
	protected SessionFactory sessionFactory;

	protected PasswordEncoder passwordEncoder;

	private PasswordEncoder originalEncoder;

	protected void useArgon2Encoder() {
		PasswordEncoder argon2 = applicationContext.getBean("argon2PasswordEncoder", PasswordEncoder.class);
		PasswordEncoder legacy = applicationContext.getBean("openmrsLegacyPasswordEncoder", PasswordEncoder.class);
		replacePasswordEncoder(new OpenmrsDelegatingPasswordEncoder("argon2", Collections.singletonMap("argon2", argon2),
				legacy));
	}

	protected void useLegacyEncoder() {
		replacePasswordEncoder(applicationContext.getBean("openmrsLegacyPasswordEncoder", PasswordEncoder.class));
	}

	private void replacePasswordEncoder(PasswordEncoder replacement) {
		DefaultListableBeanFactory factory = (DefaultListableBeanFactory) ((ConfigurableApplicationContext) applicationContext)
				.getBeanFactory();
		if (originalEncoder == null) {
			originalEncoder = applicationContext.getBean("openmrsPasswordEncoder", PasswordEncoder.class);
		}
		passwordEncoder = replacement;
		factory.destroySingleton("openmrsPasswordEncoder");
		factory.registerSingleton("openmrsPasswordEncoder", passwordEncoder);
	}

	@AfterEach
	public void restorePasswordEncoder() {
		if (originalEncoder != null) {
			DefaultListableBeanFactory factory = (DefaultListableBeanFactory) ((ConfigurableApplicationContext) applicationContext)
					.getBeanFactory();
			factory.destroySingleton("openmrsPasswordEncoder");
			factory.registerSingleton("openmrsPasswordEncoder", originalEncoder);
			originalEncoder = null;
		}
		passwordEncoder = null;
	}

	protected User createUser(String username, String password) {
		User user = new User();
		user.setPerson(new Person());
		user.addName(new PersonName("Migration", "Test", username));
		user.setUsername(username);
		user.getPerson().setGender("M");
		return Context.getUserService().createUser(user, password);
	}

	protected String storedPassword(Integer userId) {
		sessionFactory.getCurrentSession().flush();
		return (String) sessionFactory.getCurrentSession()
				.createNativeQuery("select password from users where user_id = ?1").setParameter(1, userId).uniqueResult();
	}

	protected String storedSalt(Integer userId) {
		sessionFactory.getCurrentSession().flush();
		return (String) sessionFactory.getCurrentSession().createNativeQuery("select salt from users where user_id = ?1")
				.setParameter(1, userId).uniqueResult();
	}
}
