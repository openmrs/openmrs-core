/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.security;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests {@link OpenmrsDelegatingPasswordEncoder}. Most tests drive the encoder with mock delegates
 * so that the routing logic (which delegate is picked and what it is handed) can be asserted
 * directly, independent of any real hashing algorithm.
 */
public class OpenmrsDelegatingPasswordEncoderTest {

	private PasswordEncoder fallbackEncoder;

	private PasswordEncoder bcryptEncoder;

	private PasswordEncoder argon2Encoder;

	private Map<String, PasswordEncoder> idToPasswordEncoder;

	@BeforeEach
	public void setUp() {
		fallbackEncoder = mock(PasswordEncoder.class);
		bcryptEncoder = mock(PasswordEncoder.class);
		argon2Encoder = mock(PasswordEncoder.class);

		// deliberately a mutable map with no null-key restrictions, matching what Spring builds for
		// the <map/> element in applicationContext-service.xml
		idToPasswordEncoder = new HashMap<>();
		idToPasswordEncoder.put("bcrypt", bcryptEncoder);
	}

	@Test
	public void constructor_shouldRejectAnIdForEncodeThatIsNotConfigured() {
		IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
		    () -> new OpenmrsDelegatingPasswordEncoder("scrypt", idToPasswordEncoder, fallbackEncoder));

		assertTrue(exception.getMessage().contains("scrypt"));
	}

	@Test
	public void encode_shouldPrefixTheEncodedPasswordWithTheIdForEncode() {
		when(bcryptEncoder.encode("password")).thenReturn("hashedPassword");
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("bcrypt", idToPasswordEncoder,
		        fallbackEncoder);

		assertEquals("{bcrypt}hashedPassword", encoder.encode("password"));
		verify(fallbackEncoder, never()).encode(any());
	}

	@Test
	public void encode_shouldNotPrefixTheEncodedPasswordWhenTheIdForEncodeIsNull() {
		when(fallbackEncoder.encode("password")).thenReturn("hashedPassword");
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder(null, idToPasswordEncoder,
		        fallbackEncoder);

		assertEquals("hashedPassword", encoder.encode("password"));
	}

	@Test
	public void encode_shouldNotPrefixTheEncodedPasswordWhenTheIdForEncodeIsEmpty() {
		when(fallbackEncoder.encode("password")).thenReturn("hashedPassword");
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertEquals("hashedPassword", encoder.encode("password"));
	}

	@Test
	public void matches_shouldRouteAPrefixedPasswordToTheNamedEncoderWithoutThePrefix() {
		when(bcryptEncoder.matches("password", "hashedPassword")).thenReturn(true);
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertTrue(encoder.matches("password", "{bcrypt}hashedPassword"));
		verify(fallbackEncoder, never()).matches(any(), anyString());
	}

	@Test
	public void matches_shouldUseTheDefaultEncoderForAnUnprefixedPassword() {
		when(fallbackEncoder.matches("password", "hashedPassword")).thenReturn(true);
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertTrue(encoder.matches("password", "hashedPassword"));
		verify(bcryptEncoder, never()).matches(any(), anyString());
	}

	@Test
	public void matches_shouldSendAnUnprefixedPasswordToTheFallbackEncoderEvenWhenAnIdForEncodeIsConfigured() {
		when(fallbackEncoder.matches("password", "hashedPassword")).thenReturn(true);
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("bcrypt", idToPasswordEncoder,
		        fallbackEncoder);

		// an unprefixed value is a legacy hash that only the fallback (legacy) encoder can parse;
		// routing it to the encoder named by the id would reject every pre-existing account after opt-in
		assertTrue(encoder.matches("password", "hashedPassword"));
		verify(bcryptEncoder, never()).matches(any(), anyString());
	}

	@Test
	public void matches_shouldFallBackToTheDefaultEncoderForAnUnrecognisedPrefix() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertFalse(encoder.matches("password", "{scrypt}hashedPassword"));
		// the prefix is still stripped before the default encoder sees the value
		verify(fallbackEncoder).matches("password", "hashedPassword");
	}

	@Test
	public void matches_shouldTreatABraceThatIsNotAtTheStartAsPartOfTheHash() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertFalse(encoder.matches("password", "hashed{bcrypt}Password"));
		verify(fallbackEncoder).matches("password", "hashed{bcrypt}Password");
	}

	@Test
	public void matches_shouldTreatAnUnclosedBraceAsPartOfTheHash() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertFalse(encoder.matches("password", "{bcrypt hashedPassword"));
		verify(fallbackEncoder).matches("password", "{bcrypt hashedPassword");
	}

	@Test
	public void matches_shouldReturnTrueWhenBothThePasswordAndTheHashAreNull() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertTrue(encoder.matches(null, null));
		verify(fallbackEncoder, never()).matches(any(), any());
	}

	@Test
	public void matches_shouldDelegateWhenOnlyOneOfThePasswordAndTheHashIsNull() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertFalse(encoder.matches("password", null));
		verify(fallbackEncoder).matches("password", null);

		assertFalse(encoder.matches(null, "hashedPassword"));
		verify(fallbackEncoder).matches(null, "hashedPassword");
	}

	@Test
	public void upgradeEncoding_shouldReturnTrueForAnUnprefixedPasswordWhenAnIdForEncodeIsConfigured() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("bcrypt", idToPasswordEncoder,
		        fallbackEncoder);

		assertTrue(encoder.upgradeEncoding("hashedPassword"));
	}

	@Test
	public void upgradeEncoding_shouldReturnFalseForAPrefixedPassword() {
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("bcrypt", idToPasswordEncoder,
		        fallbackEncoder);

		assertFalse(encoder.upgradeEncoding("{bcrypt}hashedPassword"));
		// even a prefix this instance cannot resolve counts as already-encoded
		assertFalse(encoder.upgradeEncoding("{scrypt}hashedPassword"));
	}

	@Test
	public void upgradeEncoding_shouldReturnFalseWhenNoIdForEncodeIsConfigured() {
		// the encoder for this prefix would ask for a re-encode, but it is not the one encode() writes with
		when(bcryptEncoder.upgradeEncoding("hashedPassword")).thenReturn(true);

		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", idToPasswordEncoder,
		        fallbackEncoder);

		assertFalse(encoder.upgradeEncoding("hashedPassword"));
		assertFalse(encoder.upgradeEncoding("{bcrypt}hashedPassword"));
	}

	/**
	 * A prefix naming a configured encoder has to reach that encoder's own upgradeEncoding, with the
	 * prefix stripped first. A bare mock answers false by default, so asserting only on the boolean
	 * would pass even if the delegation were dropped, which is what this pins.
	 */
	@Test
	public void upgradeEncoding_shouldDelegateToTheEncoderNamedByThePrefix() {
		when(argon2Encoder.upgradeEncoding("hashedPassword")).thenReturn(true);
		Map<String, PasswordEncoder> encoders = new HashMap<>();
		encoders.put("argon2", argon2Encoder);
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("argon2", encoders, fallbackEncoder);

		assertTrue(encoder.upgradeEncoding("{argon2}hashedPassword"));
		verify(argon2Encoder).upgradeEncoding("hashedPassword");
		verify(fallbackEncoder, never()).upgradeEncoding(anyString());
	}

	/**
	 * A prefixed value reaches the encoder named by the prefix, and a value that encoder cannot parse
	 * is not an error the caller should have to handle. Spring's Argon2 encoder reports a malformed
	 * hash from matches() by returning false but lets it out of upgradeEncoding, so a single corrupt
	 * row would break whichever caller asks whether it needs re-hashing.
	 */
	@Test
	public void upgradeEncoding_shouldReturnFalseForAMalformedArgon2Hash() {
		Argon2PasswordEncoder realArgon2 = new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
		Map<String, PasswordEncoder> encoders = new HashMap<>();
		encoders.put("argon2", realArgon2);
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("argon2", encoders, fallbackEncoder);

		assertFalse(encoder.upgradeEncoding("{argon2}notAnArgon2Hash"));
		// a well-formed hash for the configured work factors still delegates as before
		String encoded = encoder.encode("password");
		assertFalse(encoder.upgradeEncoding(encoded));
	}

	/**
	 * With no id to encode with, new hashes are written by the fallback encoder, so a re-encode would
	 * turn an argon2 hash into a legacy one. The argon2 encoder alone would ask for it when the hash
	 * was made with lower work factors, which is what this pins.
	 */
	@Test
	public void upgradeEncoding_shouldReturnFalseForAnArgon2HashBelowTheWorkFactorsWhenNoIdForEncodeIsConfigured() {
		Argon2PasswordEncoder configured = new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
		String weakHash = new Argon2PasswordEncoder(16, 32, 1, 8192, 2).encode("password");
		assertTrue(configured.upgradeEncoding(weakHash), "sanity: the argon2 encoder alone asks for a re-encode");
		Map<String, PasswordEncoder> encoders = new HashMap<>();
		encoders.put("argon2", configured);
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", encoders, fallbackEncoder);

		assertFalse(encoder.upgradeEncoding("{argon2}" + weakHash));
	}

	/**
	 * The guard only stops other encoders from asking: when argon2 is the encoder that writes new
	 * hashes, an argon2 hash below its work factors still has to be re-encoded.
	 */
	@Test
	public void upgradeEncoding_shouldReturnTrueForAnArgon2HashBelowTheWorkFactorsWhenArgon2IsTheIdForEncode() {
		String weakHash = new Argon2PasswordEncoder(16, 32, 1, 8192, 2).encode("password");

		assertTrue(buildArgon2OptInEncoder(new LegacyOpenmrsPasswordEncoder()).upgradeEncoding("{argon2}" + weakHash));
	}

	/**
	 * The shape wired up in applicationContext-service.xml: no id to encode with, an empty map of named
	 * encoders and the legacy encoder as the fallback. Existing rows must keep working and newly
	 * written values must stay unprefixed.
	 */
	@Test
	public void shouldRoundTripPasswordsWithTheConfigurationUsedByTheOpenmrsPasswordEncoderBean() {
		PasswordEncoder legacyEncoder = new LegacyOpenmrsPasswordEncoder();
		OpenmrsDelegatingPasswordEncoder encoder = new OpenmrsDelegatingPasswordEncoder("", new HashMap<>(), legacyEncoder);

		String encoded = encoder.encode("password");

		assertFalse(encoded.startsWith("{"));
		assertTrue(encoder.matches("password", encoded));
		assertFalse(encoder.matches("wrongPassword", encoded));
		assertFalse(encoder.upgradeEncoding(encoded));
	}

	/**
	 * A site that runs on the default (legacy) config, then opts in to argon2. A password already
	 * stored while on the default config is an unprefixed legacy hash; it must keep authenticating
	 * after the opt-in even though the encoder now writes argon2-prefixed values. Routing that
	 * unprefixed hash to the argon2 encoder would reject every pre-existing account.
	 */
	@Test
	public void shouldAuthenticateAPasswordStoredBeforeAnArgon2OptIn() {
		assertTrue(
		    buildArgon2OptInEncoder(new LegacyOpenmrsPasswordEncoder()).matches("password", legacyStoredHash("password")));
	}

	/**
	 * The same legacy row, checked from the other side: the opt-in must not turn a pre-existing account
	 * into one that accepts any password.
	 */
	@Test
	public void shouldNotAuthenticateAWrongPasswordAgainstAHashStoredBeforeAnArgon2OptIn() {
		assertFalse(buildArgon2OptInEncoder(new LegacyOpenmrsPasswordEncoder()).matches("wrongPassword",
		    legacyStoredHash("password")));
	}

	/**
	 * A hash written by the pre-opt-in encoder, which is a legacy hash with no prefix.
	 */
	private String legacyStoredHash(String rawPassword) {
		OpenmrsDelegatingPasswordEncoder preOptIn = new OpenmrsDelegatingPasswordEncoder("", new HashMap<>(),
		        new LegacyOpenmrsPasswordEncoder());
		String storedHash = preOptIn.encode(rawPassword);
		assertFalse(storedHash.startsWith("{"), "sanity: a pre-opt-in hash must be unprefixed");

		return storedHash;
	}

	/**
	 * After opting in to argon2, newly written passwords carry the argon2 prefix and the resulting hash
	 * round-trips through the same encoder.
	 */
	@Test
	public void encode_shouldWriteArgon2PrefixedHashesThatVerifyAfterAnOptIn() {
		OpenmrsDelegatingPasswordEncoder postOptIn = buildArgon2OptInEncoder(new LegacyOpenmrsPasswordEncoder());

		String newHash = postOptIn.encode("password");
		assertTrue(newHash.startsWith("{argon2}"));
		assertTrue(postOptIn.matches("password", newHash));
		assertFalse(postOptIn.upgradeEncoding(newHash));
	}

	/**
	 * An unprefixed hash written before the opt-in has to be re-encoded once the site is on argon2.
	 */
	@Test
	public void upgradeEncoding_shouldFlagAnUnprefixedHashStoredBeforeAnOptIn() {
		PasswordEncoder legacyEncoder = new LegacyOpenmrsPasswordEncoder();
		String storedHash = new OpenmrsDelegatingPasswordEncoder("", new HashMap<>(), legacyEncoder).encode("password");

		assertTrue(buildArgon2OptInEncoder(legacyEncoder).upgradeEncoding(storedHash));
	}

	private OpenmrsDelegatingPasswordEncoder buildArgon2OptInEncoder(PasswordEncoder legacyEncoder) {
		Map<String, PasswordEncoder> encoders = new HashMap<>();
		encoders.put("argon2", new Argon2PasswordEncoder(16, 32, 1, 19456, 2));
		return new OpenmrsDelegatingPasswordEncoder("argon2", encoders, legacyEncoder);
	}
}
