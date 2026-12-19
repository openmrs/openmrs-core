/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Date;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openmrs.GlobalProperty;
import org.openmrs.Visit;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveNonTransactionalTest;
import org.openmrs.util.OpenmrsConstants;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Tests that ending a visit through {@link VisitService} is committed when the caller ends the
 * visit loaded in the session, as REST does.
 * <p>
 * These tests are not transactional, so that they run like a web request: as in
 * {@link org.openmrs.api.db.hibernate.HibernateContextDAOTransactionTest}, the session is bound
 * before any transaction starts, the data really commits, and each test checks it over JDBC, which
 * bypasses the Hibernate session and sees only committed rows.
 * <p>
 * The patient of the dataset has visit D, active from 17:00, and visit E, 18:00-18:30, which
 * overlaps D like the legacy data described in TRUNK-6278.
 */
public class VisitServiceIT extends BaseContextSensitiveNonTransactionalTest {

	private static final String DATASET = "org/openmrs/api/include/VisitServiceIT.xml";

	private static final String VISIT_D_UUID = "a1b2c3d4-0004-4a5b-8c6d-000000000104";

	@Autowired
	private VisitService visitService;

	@Autowired
	private AdministrationService administrationService;

	@BeforeEach
	public void loadVisits() throws SQLException {
		executeDataSet(DATASET);
		getConnection().commit();
		administrationService
		        .saveGlobalProperty(new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_ALLOW_OVERLAPPING_VISITS, "false"));
		Context.clearSession();
	}

	@AfterEach
	public void deleteCommittedData() {
		deleteAllData();
	}

	@Test
	public void endVisit_shouldStoreTheEndingOfAnActiveVisitThatOverlapsAnother() throws SQLException {
		Visit visit = visitService.getVisitByUuid(VISIT_D_UUID);
		assertNull(storedStopDatetime(VISIT_D_UUID));

		visitService.endVisit(visit, at(19, 0));

		Context.clearSession();
		assertEquals(at(19, 0), storedStopDatetime(VISIT_D_UUID));
	}

	/**
	 * @return the given time on the day of the visits in the dataset
	 */
	private Date at(int hour, int minute) {
		return new Date(Timestamp.valueOf(String.format("2020-03-02 %02d:%02d:00", hour, minute)).getTime());
	}

	/**
	 * Reads the stop date straight from the database, so only committed data is seen.
	 *
	 * @return the date stopped of the visit with the given uuid, or null if absent
	 */
	private Date storedStopDatetime(String uuid) throws SQLException {
		try (PreparedStatement ps = getConnection().prepareStatement("select date_stopped from visit where uuid = ?")) {
			ps.setString(1, uuid);
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				Timestamp stopped = rs.getTimestamp(1);
				return stopped == null ? null : new Date(stopped.getTime());
			}
		}
	}
}
