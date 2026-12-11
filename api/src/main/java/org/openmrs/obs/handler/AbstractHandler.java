/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.obs.handler;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;

import org.apache.commons.io.IOUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.SystemUtils;
import org.openmrs.Obs;
import org.openmrs.api.APIException;
import org.openmrs.api.AdministrationService;
import org.openmrs.api.StorageService;
import org.openmrs.api.storage.ObjectMetadata;
import org.openmrs.obs.ComplexData;
import org.openmrs.util.OpenmrsConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Abstract handler for some convenience methods Files are stored in the location specified by the
 * global property: "obs.complex_obs_dir"
 *
 * @since 1.5
 */
public class AbstractHandler {

	private static final Logger log = LoggerFactory.getLogger(AbstractHandler.class);

	@Autowired
	StorageService storageService;

	@Autowired
	AdministrationService adminService;

	public AbstractHandler() {
	}

	public AbstractHandler(AdministrationService adminService, StorageService storageService) {
		this();
		this.adminService = adminService;
		this.storageService = storageService;
	}

	/**
	 * The directory used when {@code obs.complex_obs_dir} is blank, which is the global property's own
	 * default.
	 */
	private static final String DEFAULT_OBS_DIR = "complex_obs";

	/**
	 * @return obs dir, falling back to {@code complex_obs} when the setting is blank so that saving and
	 *         reading complex obs data always use the same directory
	 * @since 2.8.0
	 */
	public String getObsDir() {
		return StringUtils.defaultIfBlank(adminService.getGlobalProperty(OpenmrsConstants.GLOBAL_PROPERTY_COMPLEX_OBS_DIR),
		    DEFAULT_OBS_DIR);
	}

	/**
	 * @see org.openmrs.obs.ComplexObsHandler#getObs(Obs, String)
	 */
	public Obs getObs(Obs obs, String view) {
		String key = parseDataKey(obs);

		byte[] bytes;
		try (InputStream is = storageService.getData(key)) {
			bytes = IOUtils.toByteArray(is);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}

		ComplexData complexData = new ComplexData(parseDataTitle(obs), bytes);
		injectMissingMetadata(key, complexData);
		obs.setComplexData(complexData);
		return obs;
	}

	/**
	 * @see org.openmrs.obs.ComplexObsHandler#saveObs(Obs)
	 */
	public Obs saveObs(Obs obs) throws APIException {
		try {
			byte[] data = (byte[]) obs.getComplexData().getData();

			String key = storageService.saveData(outputStream -> {
				IOUtils.write(data, outputStream);
			}, ObjectMetadata.builder().setLength((long) data.length).build(), getObsDir());
			// Store the filename in the Obs
			obs.setValueComplex(StringUtils.defaultIfBlank(obs.getComplexData().getTitle(), key) + "|" + key);
			obs.setComplexData(null);
		} catch (Exception e) {
			throw new APIException("Obs.error.writing.binary.data.complex", null, e);
		}

		return obs;
	}

	/**
	 * @see org.openmrs.obs.ComplexObsHandler#purgeComplexData(org.openmrs.Obs)
	 */
	public boolean purgeComplexData(Obs obs) {
		String key;
		try {
			key = parseDataKey(obs);
		} catch (APIException e) {
			// a rejected key is never passed to storage, so the obs itself can still be purged
			log.warn("Not deleting complex data object for obsId={}: {}", obs.getObsId(), e.getMessage());
			return false;
		}

		try {
			storageService.purgeData(key);
			obs.setComplexData(null);
			return true;
		} catch (IOException e) {
			log.warn("Could not delete complex data object for obsId={} located at {}", obs.getObsId(), key);
			return false;
		}
	}

	/**
	 * @param obs complex obs
	 * @return key
	 * @since 2.8.0
	 */
	public String parseDataKey(Obs obs) {
		String[] names = obs.getValueComplex().split("\\|");
		String key = names.length < 2 ? names[0] : names[names.length - 1];
		key = StringUtils.trim(key);
		return confineToObsDir(key);
	}

	/**
	 * Confines a storage key parsed from {@link Obs#getValueComplex()} to the complex obs directory.
	 * <p>
	 * {@code valueComplex} can be set directly by a caller (for example over the REST API), so the key
	 * must never be trusted to point wherever it likes.
	 * <p>
	 * The complex obs directory setting is trusted and used exactly as {@link #saveObs(Obs)} uses it
	 * when building keys, so keys saved with an absolute or relative setting resolve the same way on
	 * read. Only the part of the key after that directory, which comes from {@code valueComplex}, is
	 * checked: it must be relative and must not contain a {@code ..} segment. A key that does not start
	 * with the complex obs directory is treated as a legacy key and namespaced under it.
	 *
	 * @param key the raw key parsed from {@code valueComplex}
	 * @return the key confined to the complex obs directory
	 */
	private String confineToObsDir(String key) {
		String obsDir = StringUtils.defaultIfBlank(StringUtils.stripEnd(getObsDir(), "/"), DEFAULT_OBS_DIR);
		String prefix = obsDir + '/';
		String rawKey = StringUtils.defaultString(key);

		if (rawKey.startsWith(prefix)) {
			// keys saved while the setting had a trailing slash have "//" after the directory
			String relativePart = StringUtils.stripStart(rawKey.substring(prefix.length()), "/");
			assertConfined(relativePart, key);
			// returned unchanged so that S3, which compares keys literally, finds what was saved
			return rawKey;
		}

		// legacy keys were stored relative to the complex obs directory, so namespace them under it
		assertConfined(rawKey, key);
		return prefix + rawKey;
	}

	private static void assertConfined(String relativePart, String key) {
		if (!isConfinedRelativePath(relativePart)) {
			throw new APIException(
			        "Complex obs data key must not point outside the complex obs directory. Wrong key: " + key);
		}
	}

	/**
	 * @param path the caller-supplied part of a key
	 * @return true if the path is relative and has no {@code ..} segment, treating both {@code /} and
	 *         {@code \} as separators so the check holds on every operating system. A drive letter
	 *         followed by a separator is rejected everywhere; a bare {@code X:name} is rejected only on
	 *         Windows, since elsewhere a colon is a legal filename character and legacy files such as
	 *         {@code Q:notes_<uuid>.txt} must keep loading.
	 */
	private static boolean isConfinedRelativePath(String path) {
		String normalized = path.replace('\\', '/');
		boolean hasDrive = normalized.length() > 1 && normalized.charAt(1) == ':'
		        && Character.isLetter(normalized.charAt(0));
		boolean hasDriveRoot = hasDrive && normalized.length() > 2 && normalized.charAt(2) == '/';
		if (normalized.startsWith("/") || hasDriveRoot || (hasDrive && SystemUtils.IS_OS_WINDOWS)) {
			return false;
		}
		for (String segment : normalized.split("/")) {
			if ("..".equals(segment)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @param obs the obs
	 * @return file title
	 * @since 2.8.0
	 */
	public String parseDataTitle(Obs obs) {
		String[] names = obs.getValueComplex().split("\\|");
		return names[0];
	}

	protected void injectMissingMetadata(String key, ComplexData complexData) {
		try {
			ObjectMetadata metadata = storageService.getMetadata(key);

			if (complexData.getMimeType() == null) {
				complexData.setMimeType(metadata.getMimeType());
			}
			complexData.setLength(metadata.getLength());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	protected String parseFilename(Obs obs, String suffix) {
		String[] names = obs.getValueComplex().split("\\|");
		String filename = names[0];
		// to handle problem with downloading/saving files with blank spaces or commas in their names
		// also need to remove the suffix text appended to the end of the file name
		return filename.replaceAll(",", "").replaceAll(" ", "").replaceAll(suffix + "$", "");

	}

	/**
	 * @see org.openmrs.obs.ComplexObsHandler#getSupportedViews()
	 */
	public String[] getSupportedViews() {
		return new String[0];
	}

	/**
	 * @see org.openmrs.obs.ComplexObsHandler#supportsView(java.lang.String)
	 */
	public boolean supportsView(String view) {
		return Arrays.asList(getSupportedViews()).contains(view);
	}

}
