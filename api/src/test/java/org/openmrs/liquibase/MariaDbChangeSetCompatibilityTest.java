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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MariaDbChangeSetCompatibilityTest {

	private static final String CHANGELOG_2_0 =
	        "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.0.x.xml";

	private static final String CHANGELOG_2_1 =
	        "org/openmrs/liquibase/updates/liquibase-update-to-latest-2.1.x.xml";

	private static final String CHANGELOG_1_9_CORE_DATA =
	        "org/openmrs/liquibase/snapshots/core-data/liquibase-core-data-1.9.x.xml";

	/** Loaded once; used by the 2.1.x-specific attribute tests below. */
	private static Document document21x;

	/** Provides the three changelogs touched by this fix to parameterized tests. */
	static Stream<String> changedChangelogs() {
		return Stream.of(CHANGELOG_2_0, CHANGELOG_2_1, CHANGELOG_1_9_CORE_DATA);
	}

	@BeforeAll
	public static void loadChangelogs() throws Exception {
		document21x = parseDocument(CHANGELOG_2_1);
	}

	// -------------------------------------------------------------------------
	// Helpers
	// -------------------------------------------------------------------------

	/**
	 * Parses a changelog from the classpath into a DOM Document (non-validating).
	 * Fails with a clear message rather than an NPE when the path is wrong.
	 */
	private static Document parseDocument(String path) throws Exception {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(false);
		DocumentBuilder builder = factory.newDocumentBuilder();
		try (InputStream is = MariaDbChangeSetCompatibilityTest.class.getClassLoader().getResourceAsStream(path)) {
			assertNotNull(is, "Changelog not found on classpath: " + path);
			return builder.parse(is);
		}
	}

	// -------------------------------------------------------------------------
	// Parameterized tests — run against all three changed changelogs
	// -------------------------------------------------------------------------

	/**
	 * Validates each changelog against the Liquibase XSD bundled in liquibase-core.
	 * <p>
	 * The XSD URLs declared in {@code xsi:schemaLocation} take the form
	 * {@code http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-*.xsd}.
	 * Liquibase packages the matching schema files on the classpath at the same
	 * path with the leading {@code http://} stripped, e.g.
	 * {@code www.liquibase.org/xml/ns/dbchangelog/dbchangelog-3.6.xsd}.
	 * The entity resolver below maps every such HTTP URL to that classpath entry.
	 */
	@ParameterizedTest
	@MethodSource("changedChangelogs")
	public void changelog_shouldBeValidAccordingToLiquibaseXsd(String path) throws Exception {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setNamespaceAware(true);
		factory.setValidating(true);
		factory.setAttribute("http://java.sun.com/xml/jaxp/properties/schemaLanguage",
		    "http://www.w3.org/2001/XMLSchema");

		DocumentBuilder builder = factory.newDocumentBuilder();

		// Resolve http://www.liquibase.org/... → classpath www.liquibase.org/...
		builder.setEntityResolver((publicId, systemId) -> {
			if (systemId != null && systemId.startsWith("http://")) {
				String classpath = systemId.substring("http://".length());
				InputStream xsdStream = MariaDbChangeSetCompatibilityTest.class.getClassLoader()
				        .getResourceAsStream(classpath);
				if (xsdStream != null) {
					return new InputSource(xsdStream);
				}
			}
			return null;
		});

		List<String> errors = new ArrayList<>();
		builder.setErrorHandler(new ErrorHandler() {

			@Override
			public void warning(SAXParseException e) {}

			@Override
			public void error(SAXParseException e) {
				errors.add("line " + e.getLineNumber() + ": " + e.getMessage());
			}

			@Override
			public void fatalError(SAXParseException e) throws SAXException {
				errors.add("FATAL line " + e.getLineNumber() + ": " + e.getMessage());
				throw e;
			}
		});

		try (InputStream is = MariaDbChangeSetCompatibilityTest.class.getClassLoader().getResourceAsStream(path)) {
			assertNotNull(is, "Changelog not found on classpath: " + path);
			try {
				builder.parse(is);
			}
			catch (SAXException e) {
				if (errors.isEmpty()) {
					// Not from our ErrorHandler — rethrow as an unexpected failure.
					throw e;
				}
			}
		}

		assertTrue(errors.isEmpty(), "XSD validation errors in " + path + ":\n" + String.join("\n", errors));
	}

	/**
	 * Asserts that every {@code <changeSet dbms="...">} attribute containing
	 * {@code mysql} also contains {@code mariadb}.
	 */
	@ParameterizedTest
	@MethodSource("changedChangelogs")
	public void changelog_shouldHaveNoMysqlOnlyDbmsAttributes(String path) throws Exception {
		Document doc = parseDocument(path);
		XPath xpath = XPathFactory.newInstance().newXPath();
		NodeList changesets = (NodeList) xpath.evaluate("//changeSet[@dbms]", doc, XPathConstants.NODESET);

		List<String> violations = new ArrayList<>();
		for (int i = 0; i < changesets.getLength(); i++) {
			Node cs = changesets.item(i);
			String dbms = cs.getAttributes().getNamedItem("dbms").getNodeValue();
			if (dbms.contains("mysql") && !dbms.contains("mariadb")) {
				Node idAttr = cs.getAttributes().getNamedItem("id");
				String id = idAttr != null ? idAttr.getNodeValue() : "(unknown)";
				violations.add("id=" + id + "  dbms=" + dbms);
			}
		}

		assertTrue(violations.isEmpty(),
		    "mysql-only changesets found in " + path + ":\n" + String.join("\n", violations));
	}

	// -------------------------------------------------------------------------
	// 2.1.x-specific attribute tests
	// -------------------------------------------------------------------------

	@Test
	public void cohortMemberSchemaChangesets_shouldIncludeMariaDb() throws Exception {
		List<String> ids = Arrays.asList("201609171146-2.1", "201609171146-2.2", "201609171146-2.3");
		XPath xpath = XPathFactory.newInstance().newXPath();

		for (String id : ids) {
			String expression = String.format("//changeSet[@id='%s']/@dbms", id);
			String dbms = (String) xpath.evaluate(expression, document21x, XPathConstants.STRING);
			assertTrue(dbms.contains("mysql"), "Changeset " + id + " must still target mysql, got: " + dbms);
			assertTrue(dbms.contains("mariadb"), "Changeset " + id + " must also target mariadb, got: " + dbms);
		}
	}

	@Test
	public void uuidGenerationChangeset_preCondition_shouldIncludeMariaDb() throws Exception {
		XPath xpath = XPathFactory.newInstance().newXPath();

		String expression = "//changeSet[@id='201610042145-2.1']/preConditions/or/dbms/@type";
		NodeList dbmsTypes = (NodeList) xpath.evaluate(expression, document21x, XPathConstants.NODESET);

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
		String dbms = (String) xpath.evaluate(expression, document21x, XPathConstants.STRING);

		assertTrue(dbms.contains("mysql"), "modifySql for UUID() must target mysql, got: " + dbms);
		assertTrue(dbms.contains("mariadb"), "modifySql for UUID() must target mariadb, got: " + dbms);
	}
}
