package com.leadspotting.expoconnect.db;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.leadspotting.expoconnect.security.Crypto;

/**
 * Base of the data access classes: one table, one model class. Subclasses write the SQL for their queries and list
 * their columns; this class does the rest:
 * <ul>
 * <li>one Java object per row within a transaction ({@link Loaded}), so code can follow references (a meeting's
 * requester's company) without reading the same rows again;</li>
 * <li>references to other tables filled in batches ({@link #link}: all events of a list of people in one query);</li>
 * <li>insert, and update of the columns that changed since the row was read (two changes to the same row at once, e.g.
 * a profile edit and an arrival marked at the desk, don't undo each other);</li>
 * <li>a check when the transaction ends: an object changed in memory but not saved is reported (setting
 * expo.unsaved-changes: "warn", the default, logs it; "fail", used by the tests, rolls the transaction back).</li>
 * </ul>
 *
 * @param <T> the model class (has a Long id)
 */
public abstract class Dao<T extends Entity> {

	private static final Map<Class<?>, Dao<?>> BY_TYPE = new ConcurrentHashMap<>();

	private final Class<T> type;
	private final String table;

	protected Dao(Class<T> type, String table) {
		this.type = type;
		this.table = table;
		BY_TYPE.put(type, this);
	}

	/** A row just read, with the ids of the rows it refers to (column → id), filled in by {@link #link}. */
	public record Fresh<T>(T object, Map<String, Long> refs) {

		public Long ref(String column) {
			return refs.get(column);
		}
	}

	/** The table's columns except id, in the order of {@link #values}. */
	protected abstract String[] columns();

	/** The values to store, in the order of {@link #columns}: plain values, ids for references, plain text for encrypted columns. */
	protected abstract Object[] values(T t);

	/** Columns stored encrypted (their values are encrypted when written; {@link #read} decrypts them). */
	protected Set<String> encrypted() {
		return Set.of();
	}

	/** Reads the plain columns of the current row; puts reference columns (e.g. "event_id") into {@code refs}. */
	protected abstract T read(Rows r, Map<String, Long> refs) throws SQLException;

	/** Fills in the references of freshly read objects (usually with other DAOs' {@link #byIds}). */
	protected void link(List<Fresh<T>> fresh) {
	}

	public String table() {
		return table;
	}

	// ------------------------------------------------------------------ reading

	public T find(Long id) {
		if (id == null) {
			return null;
		}
		T known = Db.loaded().get(type, id);
		if (known != null) {
			return known;
		}
		List<T> found = select("where id = ?", id);
		return found.isEmpty() ? null : found.get(0);
	}

	public Optional<T> get(Long id) {
		return Optional.ofNullable(find(id));
	}

	/** The rows with these ids (missing ids are skipped), keyed by id. */
	public Map<Long, T> byIds(Collection<Long> ids) {
		Map<Long, T> out = new LinkedHashMap<>();
		Set<Long> missing = new LinkedHashSet<>();
		Loaded loaded = Db.loaded();
		for (Long id : ids) {
			if (id == null) {
				continue;
			}
			T known = loaded.get(type, id);
			if (known != null) {
				out.put(id, known);
			} else {
				missing.add(id);
			}
		}
		if (!missing.isEmpty()) {
			for (T t : select("where id in (?)", new ArrayList<>(missing))) {
				out.put(t.getId(), t);
			}
		}
		return out;
	}

	/** All rows, by id. */
	public List<T> all() {
		return select("order by id");
	}

	/** {@code select * from <table> <tail>}, e.g. {@code select("where event_id = ? order by name_en", eventId)}. */
	protected List<T> select(String tail, Object... params) {
		return query("select * from " + table + " " + tail, params);
	}

	protected Optional<T> selectFirst(String tail, Object... params) {
		List<T> all = select(tail, params);
		return all.isEmpty() ? Optional.empty() : Optional.of(all.get(0));
	}

	/** Any select whose columns are this table's (e.g. {@code select p.* from participant p join … where …}). */
	protected List<T> query(String sql, Object... params) {
		return Db.tx(() -> {
			Loaded loaded = Db.loaded();
			List<T> out = new ArrayList<>();
			List<Fresh<T>> fresh = new ArrayList<>();
			Db.list(sql, r -> {
				Long id = r.lng("id");
				T known = loaded.get(type, id);
				if (known != null) {
					out.add(known); // already read in this transaction: keep that object (and its changes)
				} else {
					Map<String, Long> refs = new HashMap<>();
					T t = read(r, refs);
					t.setId(id);
					loaded.put(type, id, t);
					fresh.add(new Fresh<>(t, refs));
					out.add(t);
				}
				return null;
			}, params);
			if (!fresh.isEmpty()) {
				link(fresh);
				for (Fresh<T> f : fresh) {
					loaded.snapshot(f.object(), values(f.object()));
				}
			}
			return out;
		});
	}

	// ------------------------------------------------------------------ writing

	public T insert(T t) {
		String[] cols = columns();
		Object[] vals = stored(values(t));
		long id = Db.insert("insert into " + table + " (" + String.join(", ", cols) + ") values ("
				+ String.join(", ", java.util.Collections.nCopies(cols.length, "?")) + ")", vals);
		t.setId(id);
		Loaded loaded = Db.loaded();
		loaded.put(type, id, t);
		loaded.snapshot(t, values(t));
		return t;
	}

	/** Writes the columns that changed since the row was read or last saved in this transaction (all of them otherwise). */
	public T update(T t) {
		Object[] now = values(t);
		Object[] before = Db.loaded().snapshot(t);
		String[] cols = columns();
		Object[] stored = stored(now);
		List<String> sets = new ArrayList<>();
		List<Object> params = new ArrayList<>();
		for (int i = 0; i < cols.length; i++) {
			if (before == null || !Objects.deepEquals(before[i], now[i])) {
				sets.add(cols[i] + " = ?");
				params.add(stored[i]);
			}
		}
		if (!sets.isEmpty()) {
			writeUpdate(t, sets, params);
		}
		Db.loaded().snapshot(t, now);
		return t;
	}

	/** Runs the update statement; MeetingDao overrides it to add its version check. */
	protected void writeUpdate(T t, List<String> sets, List<Object> params) {
		params.add(t.getId());
		Db.update("update " + table + " set " + String.join(", ", sets) + " where id = ?", params.toArray());
	}

	/** Insert when new, otherwise update. */
	public T save(T t) {
		return t.getId() == null ? insert(t) : update(t);
	}

	public void delete(T t) {
		Db.update("delete from " + table + " where id = ?", t.getId());
		Loaded loaded = Db.loaded();
		loaded.remove(type, t.getId());
		loaded.forget(t);
	}

	public void deleteAll(Collection<T> all) {
		for (T t : List.copyOf(all)) {
			delete(t);
		}
	}

	public void saveAll(Collection<T> all) {
		for (T t : all) {
			save(t);
		}
	}

	public long count() {
		return Db.number("select count(*) from " + table);
	}

	/** The values as stored: encrypted columns encrypted. */
	private Object[] stored(Object[] vals) {
		Set<String> enc = encrypted();
		if (enc.isEmpty()) {
			return vals;
		}
		Object[] out = vals.clone();
		String[] cols = columns();
		for (int i = 0; i < cols.length; i++) {
			if (enc.contains(cols[i]) && out[i] != null) {
				out[i] = Crypto.encrypt((String) out[i]);
			}
		}
		return out;
	}

	// ------------------------------------------------------------------ the unsaved-change check

	/** Columns of this object that differ from the snapshot (empty when saved). */
	@SuppressWarnings("unchecked")
	private List<String> changed(Object object, Object[] snapshot) {
		Object[] now = values((T) object);
		String[] cols = columns();
		List<String> out = new ArrayList<>();
		for (int i = 0; i < cols.length; i++) {
			if (!Objects.deepEquals(snapshot[i], now[i])) {
				out.add(cols[i]);
			}
		}
		return out;
	}

	/** Descriptions of objects changed in this transaction but not saved, e.g. "meeting 12: status, updated_at". */
	static List<String> unsaved(Map<Object, Object[]> snapshots) {
		List<String> out = new ArrayList<>();
		for (Map.Entry<Object, Object[]> e : snapshots.entrySet()) {
			Dao<?> dao = BY_TYPE.get(e.getKey().getClass());
			if (dao == null) {
				continue;
			}
			List<String> cols = dao.changed(e.getKey(), e.getValue());
			if (!cols.isEmpty()) {
				out.add(dao.table + " " + ((Entity) e.getKey()).getId() + ": " + String.join(", ", cols));
			}
		}
		return out;
	}

	// ------------------------------------------------------------------ helpers for link()

	/** The distinct ids of one reference column of freshly read rows. */
	protected static <X> Set<Long> refIds(List<Fresh<X>> fresh, String column) {
		Set<Long> ids = new LinkedHashSet<>();
		for (Fresh<X> f : fresh) {
			Long id = f.ref(column);
			if (id != null) {
				ids.add(id);
			}
		}
		return ids;
	}

	protected static <X extends Entity> List<Long> ids(List<Fresh<X>> fresh) {
		List<Long> ids = new ArrayList<>();
		for (Fresh<X> f : fresh) {
			ids.add(f.object().getId());
		}
		return ids;
	}

	/** The id of a referenced object (null-safe), for {@link #values}. */
	protected static Long id(Entity e) {
		return e == null ? null : e.getId();
	}
}
