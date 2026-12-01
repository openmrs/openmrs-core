/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.liquibase;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import static org.junit.jupiter.api.Assertions.assertTrue;


public class MariaDbChangeSetCompatibilityTest {

	private static final String CHANGELOG_PATH = "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.1.x.xml";

	private static Document document;

	@BeforeAll
	public static void loadChangelog() throws Exception {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(false);
		DocumentBuilder builder = factory.newDocumentBuilder();
		try (InputStream is = MariaDbChangeSetCompatibilityTest.class.getClassLoader().getResourceAsStream(CHANGELOG_PATH)) {
			document = builder.parse(is);
		}
	}

	
	@Test
	public void cohortMemberSchemaChangesets_shouldIncludeMariaDb() throws Exception {
		List<String> ids = Arrays.asList("201609171146-2.1", "201609171146-2.2", "201609171146-2.3");
		XPath xpath = XPathFactory.newInstance().newXPath();

		for (String id : ids) {
			String expression = String.format("//changeSet[@id='%s']/@dbms", id);
			String dbms = (String) xpath.evaluate(expression, document, XPathConstants.STRING);
			assertTrue(dbms.contains("mysql"), "Changeset " + id + " must still target mysql, got: " + dbms);
			assertTrue(dbms.contains("mariadb"), "Changeset " + id + " must also target mariadb, got: " + dbms);
		}
	}

	
	@Test
	public void uuidGenerationChangeset_preCondition_shouldIncludeMariaDb() throws Exception {
		XPath xpath = XPathFactory.newInstance().newXPath();

		String expression = "//changeSet[@id='201610042145-2.1']/preConditions/or/dbms/@type";
		NodeList dbmsTypes = (NodeList) xpath.evaluate(expression, document, XPathConstants.NODESET);

		boolean hasMysql = false;
		boolean hasMariadb = false;
		for (int i = 0; i < dbmsTypes.getLength(); i++) {
			String type = dbmsTypes.item(i).getNodeValue();
			if ("mysql".equals(type)) {
				hasMysql = true;
			}
			if ("mariadb".equals(type)) {
				hasMariadb = true;
			}
		}

		assertTrue(hasMysql, "Changeset 201610042145-2.1 preCondition must still include mysql");
		assertTrue(hasMariadb, "Changeset 201610042145-2.1 preCondition must include mariadb");
	}

	@Test
	public void uuidGenerationChangeset_modifySql_shouldIncludeMariaDb() throws Exception {
		XPath xpath = XPathFactory.newInstance().newXPath();

		String expression = "//changeSet[@id='201610042145-2.1']/modifySql[replace/@with='UUID()']/@dbms";
		String dbms = (String) xpath.evaluate(expression, document, XPathConstants.STRING);

		assertTrue(dbms.contains("mysql"), "modifySql for UUID() must target mysql, got: " + dbms);
		assertTrue(dbms.contains("mariadb"), "modifySql for UUID() must target mariadb, got: " + dbms);
	}
}
