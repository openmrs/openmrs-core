/**
 * This Source Code Form is subject to the terms of the Mozilla Public License,
 * v. 2.0. If a copy of the MPL was not distributed with this file, You can
 * obtain one at http://mozilla.org/MPL/2.0/. OpenMRS is also distributed under
 * the terms of the Healthcare Disclaimer located at http://openmrs.org/license.
 *
 * Copyright (C) OpenMRS Inc. OpenMRS is a registered trademark and the OpenMRS
 * graphic logo is a trademark of OpenMRS Inc.
 */
package org.openmrs.api.cache;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.openmrs.api.context.Context;

/**
 * Caches the result of {@link Context#getRegisteredComponents(Class)} for one type, so hot paths
 * don't scan the application and module contexts on every call. Every instance is cleared by
 * {@link #clearAll()}, which {@link RegisteredComponentsCacheInvalidator} calls whenever the
 * application context is refreshed, so owners need not clear it themselves.
 * <p>
 * A lookup that overlaps a {@link #clear()} is returned to its caller but not cached, so a list
 * read from a context that has since been refreshed is never served to later callers.
 *
 * @param <T> the component type
 * @since 2.8.11
 */
public final class RegisteredComponentsCache<T> {

	/**
	 * Weakly held so that a cache owned by an unloaded module's classes does not pin its classloader.
	 */
	private static final Set<RegisteredComponentsCache<?>> instances = Collections
	        .synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

	private final Class<T> type;

	/**
	 * A new slot is installed on every clear; lookups only cache into the slot they started from.
	 */
	private final AtomicReference<Slot<T>> slot = new AtomicReference<>(new Slot<>(null));

	public RegisteredComponentsCache(Class<T> type) {
		this.type = type;
		instances.add(this);
	}

	/**
	 * Clears every live cache, so the next {@link #get()} on each looks its components up again.
	 */
	public static void clearAll() {
		synchronized (instances) {
			instances.forEach(RegisteredComponentsCache::clear);
		}
	}

	/**
	 * @return an unmodifiable list of the registered components of this cache's type
	 */
	public List<T> get() {
		Slot<T> current = slot.get();
		if (current.components != null) {
			return current.components;
		}

		List<T> components = Collections.unmodifiableList(Context.getRegisteredComponents(type));
		slot.compareAndSet(current, new Slot<>(components));
		return components;
	}

	/**
	 * Discards the cached components so the next {@link #get()} looks them up again.
	 */
	public void clear() {
		slot.set(new Slot<>(null));
	}

	private static final class Slot<T> {

		private final List<T> components;

		private Slot(List<T> components) {
			this.components = components;
		}
	}
}
