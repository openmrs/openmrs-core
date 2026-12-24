/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Tests methods in {@link Allergy}.
 */
public class AllergyTest {

	/**
	 * @see Allergy#copy(Allergy)
	 */
	@Test
	public void copy_shouldCopyReactionsWithoutChangingTheSourceAllergy() {
		Concept concept = new Concept(3);
		Allergy source = new Allergy();
		AllergyReaction reaction = new AllergyReaction(source, concept, "some reaction");
		reaction.setAllergyReactionId(1);
		String uuid = reaction.getUuid();
		source.addReaction(reaction);

		Allergy copy = new Allergy();
		copy.copy(source);

		assertEquals(1, copy.getReactions().size());
		AllergyReaction copiedReaction = copy.getReactions().get(0);
		assertSame(copy, copiedReaction.getAllergy());
		assertSame(concept, copiedReaction.getReaction());
		assertEquals("some reaction", copiedReaction.getReactionNonCoded());
		assertNull(copiedReaction.getAllergyReactionId());
		assertNotEquals(uuid, copiedReaction.getUuid());

		assertEquals(1, source.getReactions().size());
		assertSame(reaction, source.getReactions().get(0));
		assertSame(source, reaction.getAllergy());
		assertEquals(1, reaction.getAllergyReactionId());
		assertEquals(uuid, reaction.getUuid());
	}
}
