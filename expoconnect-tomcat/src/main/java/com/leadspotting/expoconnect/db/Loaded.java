package com.leadspotting.expoconnect.db;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * The objects read in one transaction, by type and id, and their column values as read (snapshots). A row that was
 * already read returns the same object (with any changes made to it in the meantime), like a JPA persistence context:
 * code can follow references without reading the same rows again, and two references to one person are one object.
 */
final class Loaded {

	private final Map<Class<?>, Map<Long, Object>> byType = new HashMap<>();
	private final Map<Object, Object[]> snapshots = new IdentityHashMap<>();

	<T> T get(Class<T> type, Long id) {
		Map<Long, Object> m = byType.get(type);
		return m == null ? null : type.cast(m.get(id));
	}

	void put(Class<?> type, Long id, Object value) {
		byType.computeIfAbsent(type, k -> new HashMap<>()).put(id, value);
	}

	void remove(Class<?> type, Long id) {
		Map<Long, Object> m = byType.get(type);
		if (m != null) {
			m.remove(id);
		}
	}

	void snapshot(Object o, Object[] values) {
		snapshots.put(o, values);
	}

	Object[] snapshot(Object o) {
		return snapshots.get(o);
	}

	void forget(Object o) {
		snapshots.remove(o);
	}

	Map<Object, Object[]> snapshots() {
		return snapshots;
	}

	/** Forget everything (after a rolled-back step: the rows may differ from the objects now). */
	void clear() {
		byType.clear();
		snapshots.clear();
	}
}
