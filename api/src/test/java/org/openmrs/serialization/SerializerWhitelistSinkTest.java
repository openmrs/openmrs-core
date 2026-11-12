/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.serialization;

import org.junit.jupiter.api.Test;
import org.openmrs.GlobalProperty;
import org.openmrs.ImplementationId;
import org.openmrs.api.context.Context;
import org.openmrs.layout.address.AddressTemplate;
import org.openmrs.layout.name.NameTemplate;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.test.serialization.StaticInitRecorder;
import org.openmrs.util.OpenmrsConstants;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Checks that the whitelist governs the global-property values that are read back through the
 * default serializer - the {@code implementation_id} property and the {@code layout.address.format}
 * / {@code layout.name.template} layout templates. A type that is not on the whitelist is not
 * deserialized and its class is not resolved (its static initialiser does not run, read through
 * {@link StaticInitRecorder}), while a whitelisted type still deserializes.
 */
public class SerializerWhitelistSinkTest extends BaseContextSensitiveTest {

	/**
	 * Names a class outside every module package and outside the built-in defaults, so it is never on
	 * the whitelist.
	 */
	private static final String UNLISTED_TYPE_XML = "<org.openmrs.test.serialization.StaticInitProbe/>";

	@Test
	public void getImplementationId_shouldNotDeserializeOrResolveATypeOutsideTheWhitelist() {
		Context.getAdministrationService().saveGlobalProperty(
		    new GlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_IMPLEMENTATION_ID, UNLISTED_TYPE_XML));

		ImplementationId result = Context.getAdministrationService().getImplementationId();

		assertNull(result, "a type outside the whitelist must not deserialize");
		assertFalse(StaticInitRecorder.probeInitialised, "a type outside the whitelist must not be resolved");
	}

	@Test
	public void templateSinks_shouldNotDeserializeOrResolveATypeOutsideTheWhitelist() {
		OpenmrsSerializer serializer = Context.getSerializationService().getDefaultSerializer();

		// These are the exact calls the address and name layout reads make.
		assertThrows(SerializationException.class, () -> serializer.deserialize(UNLISTED_TYPE_XML, AddressTemplate.class));
		assertThrows(SerializationException.class, () -> serializer.deserialize(UNLISTED_TYPE_XML, NameTemplate.class));
		assertThrows(SerializationException.class, () -> serializer.deserialize(UNLISTED_TYPE_XML, ImplementationId.class));

		assertFalse(StaticInitRecorder.probeInitialised, "a type outside the whitelist must not be resolved");
	}

	@Test
	public void sinkSerializer_shouldStillDeserializeAWhitelistedTemplate() throws SerializationException {
		// AddressTemplate extends the default-whitelisted LayoutTemplate, so the serializer deserializes
		// it - confirming the checks above reflect the whitelist, not a serializer that rejects everything.
		AddressTemplate template = Context.getSerializationService().getDefaultSerializer()
		        .deserialize(OpenmrsConstants.DEFAULT_ADDRESS_TEMPLATE, AddressTemplate.class);

		assertNotNull(template, "a whitelisted layout template must still deserialize");
	}

}
