/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.impl;

import java.util.List;

import org.openmrs.Order;
import org.openmrs.Patient;
import org.openmrs.api.APIException;
import org.openmrs.api.PatientMergeService;
import org.openmrs.api.context.Context;
import org.openmrs.patient.PatientMergeContext;
import org.openmrs.patient.PatientMergeParticipant;
import org.springframework.stereotype.Component;

/** Preserves the default order conflict check for both patient merge entry points. */
@Component
public class ActiveOrderMergeParticipant implements PatientMergeParticipant {

	@Override
	public void validateMerge(PatientMergeContext context) {
		Object override = context.getConfiguration().get(PatientMergeService.REQUIRE_NO_ACTIVE_ORDER_OF_SAME_TYPE);
		String property = "patientMergeConfig." + PatientMergeService.REQUIRE_NO_ACTIVE_ORDER_OF_SAME_TYPE;
		boolean required = override instanceof Boolean ? (Boolean) override
		        : !"false".equalsIgnoreCase(Context.getAdministrationService().getGlobalProperty(property, "true"));
		if (required) {
			requireNoActiveOrderOfSameType(context.getPreferred(), context.getNotPreferred());
		}
	}

	private void requireNoActiveOrderOfSameType(Patient patient1, Patient patient2) {
		String messageKey = "Patient.merge.cannotHaveSameTypeActiveOrders";
		List<Order> ordersByPatient1 = Context.getOrderService().getAllOrdersByPatient(patient1);
		List<Order> ordersByPatient2 = Context.getOrderService().getAllOrdersByPatient(patient2);
		ordersByPatient1.forEach((Order order1) -> ordersByPatient2.forEach((Order order2) -> {
			if (order1.isActive() && order2.isActive() && order1.getOrderType().equals(order2.getOrderType())) {
				Object[] parameters = { patient1.getPatientId(), patient2.getPatientId(), order1.getOrderType() };
				String message = Context.getMessageSourceService().getMessage(messageKey, parameters, Context.getLocale());
				throw new APIException(message);
			}
		}));
	}
}
