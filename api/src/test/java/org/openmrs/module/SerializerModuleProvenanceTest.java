/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.module;

import java.net.URL;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openmrs.GlobalProperty;
import org.openmrs.api.APIException;
import org.openmrs.api.context.Context;
import org.openmrs.test.jupiter.BaseContextSensitiveTest;
import org.openmrs.test.serialization.ProbeTarget;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Exercises the real class-ownership probe end to end through a genuine {@link ModuleClassLoader},
 * rather than a stubbed predicate as the other serializer tests do. A module whose class loader can
 * locate a class file outside its declared package may whitelist that class - both at save time and
 * when {@code getSerializerWhitelistTypes()} is built - while a class the loader cannot find is
 * refused. This is the test that would catch a broken {@code moduleProvidesClass} lookup.
 */
public class SerializerModuleProvenanceTest extends BaseContextSensitiveTest {

	private static final String MODULE_ID = "serializerprovtest";

	/**
	 * Shipped by the test module below - its class loader's URL actually contains this class file - but
	 * outside the module's declared {@code org.openmrs.module.serializerprovtest} package, so it can
	 * only be accepted through the provenance probe, never the declared-package fast path.
	 */
	private static final String SHIPPED_CLASS = "org.openmrs.test.serialization.ProbeTarget";

	private Module module;

	@AfterEach
	public void unloadModule() {
		if (module != null) {
			ModuleFactory.getModuleClassLoaderMap().remove(module);
			ModuleFactory.getLoadedModulesMap().remove(MODULE_ID);
		}
	}

	private void loadModuleWithRealClassLoader() {
		module = new Module("Serializer Prov Test", MODULE_ID, "org.openmrs.module." + MODULE_ID, "OpenMRS",
		        "module used by tests", "1.0", "1");
		module.setRequiredModulesMap(new HashMap<>());
		module.setAwareOfModulesMap(new HashMap<>());
		ModuleFactory.loadModule(module, true);

		// A real class loader whose URL actually carries ProbeTarget.class.
		URL shipped = ProbeTarget.class.getProtectionDomain().getCodeSource().getLocation();
		ModuleClassLoader classLoader = new ModuleClassLoader(module, List.of(shipped), ClassLoader.getSystemClassLoader(),
		        null);
		ModuleFactory.getModuleClassLoaderMap().put(module, classLoader);
	}

	@Test
	public void getSerializerWhitelistTypes_shouldAcceptAClassTheModuleShipsOutsideItsPackage() {
		loadModuleWithRealClassLoader();

		// Save path: the real probe locates the class, so the save is accepted.
		Context.getAdministrationService()
		        .saveGlobalProperty(new GlobalProperty(MODULE_ID + ".serializer.whitelist.types", SHIPPED_CLASS));

		// Read path: the entry is contributed to the whitelist.
		assertThat(Context.getAdministrationService().getSerializerWhitelistTypes(), hasItem(SHIPPED_CLASS));
	}

	@Test
	public void saveGlobalProperty_shouldRejectAClassTheModuleDoesNotShip() {
		loadModuleWithRealClassLoader();

		String notShipped = "org.openmrs.test.serialization.NotAShippedClass";
		assertThrows(APIException.class, () -> Context.getAdministrationService()
		        .saveGlobalProperty(new GlobalProperty(MODULE_ID + ".serializer.whitelist.types", notShipped)));
		assertThat(Context.getAdministrationService().getSerializerWhitelistTypes(), not(hasItem(notShipped)));
	}

}
