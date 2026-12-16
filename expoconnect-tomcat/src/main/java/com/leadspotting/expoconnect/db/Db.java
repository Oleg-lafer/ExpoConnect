package com.leadspotting.expoconnect.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import com.leadspotting.expoconnect.web.RequestTiming;
import com.leadspotting.expoconnect.web.RequestTiming.Phase;

/**
 * The database: transactions and plain SQL.
 * <p>
 * {@link #tx} runs work in one transaction (commit at the end, rollback on any exception). Inside it every query uses
 * the same connection, and objects read through the DAOs are kept in an identity map ({@link Loaded}), so the same
 * row is always the same Java object during the transaction. Calls outside a transaction run in a short one of their own.
 * <p>
 * Parameters: {@code ?} placeholders, bound in order. Instant values are stored as UTC. Collections in
 * {@code IN (?)} are expanded into individually bound parameters.
 */
public final class Db {

	private static final Logger log = Logger.getLogger(Db.class.getName());
	private static volatile DataSource dataSource;
	private static final ThreadLocal<Tx> CURRENT = new ThreadLocal<>();

	private Db() {
	}

	/** One transaction: its connection, identity map and the work to do after it commits. */
	static final class Tx {
		final Connection connection;
		final Loaded loaded = new Loaded();
		final List<Runnable> afterCommit = new ArrayList<>();

		Tx(Connection connection) {
			this.connection = connection;
		}
	}

	@FunctionalInterface
	public interface Work<T> {
		T run() throws Exception;
	}

	@FunctionalInterface
	public interface VoidWork {
		void run() throws Exception;
	}

	@FunctionalInterface
	public interface RowMapper<T> {
		T map(Rows row) throws SQLException;
	}

	/** Tests: a query while a loaded object has unsaved changes fails (it would read the old row). */
	private static volatile boolean strict;

	public static void init(DataSource ds) {
		dataSource = ds;
		strict = "fail".equals(com.leadspotting.expoconnect.web.Config.get("expo.unsaved-changes", "warn"));
	}

	public static DataSource dataSource() {
		DataSource ds = dataSource;
		if (ds == null) {
			throw new IllegalStateException("The database is not set up (AppListener has not run)");
		}
		return ds;
	}

	// ------------------------------------------------------------------ transactions

	/** Runs the work in a transaction; joins the current one when there is one. */
	public static <T> T tx(Work<T> work) {
		if (CURRENT.get() != null) {
			return call(work);
		}
		Connection c;
		try {
			long checkout = RequestTiming.start();
			try {
				c = dataSource().getConnection();
			} finally {
				RequestTiming.finish(Phase.CHECKOUT, checkout);
			}
			c.setAutoCommit(false);
		} catch (SQLException e) {
			throw new DbException("Can't connect to the database", e);
		}
		Tx tx = new Tx(c);
		CURRENT.set(tx);
		try {
			T result = call(work);
			checkUnsaved(tx);
			long commit = RequestTiming.start();
			try {
				c.commit();
			} finally {
				RequestTiming.finish(Phase.COMMIT, commit);
			}
			CURRENT.remove();
			for (Runnable r : tx.afterCommit) {
				try {
					r.run();
				} catch (RuntimeException e) {
					log.log(Level.WARNING, "After-commit task failed", e);
				}
			}
			return result;
		} catch (RuntimeException | Error e) {
			try {
				c.rollback();
			} catch (SQLException rollback) {
				e.addSuppressed(rollback);
			}
			throw e;
		} catch (SQLException e) {
			throw new DbException("Commit failed", e);
		} finally {
			CURRENT.remove();
			try {
				c.close();
			} catch (SQLException ignored) {
				// the pool takes it back anyway
			}
		}
	}

	/**
	 * Objects changed in memory but never saved: a forgotten dao.update(). Setting expo.unsaved-changes: "warn" (default)
	 * logs it, "fail" (the tests) rolls the transaction back, "off" skips the check.
	 */
	private static void checkUnsaved(Tx tx) {
		String mode = com.leadspotting.expoconnect.web.Config.get("expo.unsaved-changes", "warn");
		if ("off".equals(mode) || tx.loaded.snapshots().isEmpty()) {
			return;
		}
		List<String> unsaved = Dao.unsaved(tx.loaded.snapshots());
		if (unsaved.isEmpty()) {
			return;
		}
		if ("fail".equals(mode)) {
			throw new IllegalStateException("Changed but not saved: " + unsaved);
		}
		log.warning("Changed but not saved (a missing dao.update?): " + unsaved);
	}

	public static void tx(VoidWork work) {
		tx(() -> {
			work.run();
			return null;
		});
	}

	/**
	 * Runs one step of a bigger change (e.g. one row of an import) so that when it fails, only that step is undone: a
	 * savepoint is rolled back and the objects read so far are forgotten (later reads get the rows as they are now).
	 * The exception is rethrown for the caller to report.
	 */
	public static <T> T attempt(Work<T> work) {
		return tx(() -> {
			Tx tx = CURRENT.get();
			java.sql.Savepoint sp = tx.connection.setSavepoint();
			try {
				T result = call(work);
				tx.connection.releaseSavepoint(sp);
				return result;
			} catch (RuntimeException e) {
				tx.connection.rollback(sp);
				tx.loaded.clear();
				throw e;
			}
		});
	}

	public static boolean inTransaction() {
		return CURRENT.get() != null;
	}

	/** Runs after the current transaction commits (right away when there is none). Not run after a rollback. */
	public static void afterCommit(Runnable r) {
		Tx tx = CURRENT.get();
		if (tx == null) {
			r.run();
		} else {
			tx.afterCommit.add(r);
		}
	}

	/** The identity map of the current transaction (a fresh, throw-away one outside a transaction). */
	static Loaded loaded() {
		Tx tx = CURRENT.get();
		return tx == null ? new Loaded() : tx.loaded;
	}

	private static <T> T call(Work<T> work) {
		try {
			return work.run();
		} catch (RuntimeException e) {
			throw e;
		} catch (SQLException e) {
			throw new DbException(e.getMessage(), e);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	// ------------------------------------------------------------------ queries

	public static <T> List<T> list(String sql, RowMapper<T> mapper, Object... params) {
		return tx(() -> {
			Tx tx = CURRENT.get();
			if (strict && !tx.loaded.snapshots().isEmpty()) {
				// tests: reading while a change is still unsaved would read the old row (save first)
				List<String> unsaved = Dao.unsaved(tx.loaded.snapshots());
				if (!unsaved.isEmpty()) {
					throw new IllegalStateException("Query while changes are unsaved " + unsaved + ": " + sql);
				}
			}
			Connection c = tx.connection;
			long query = RequestTiming.start();
			try (PreparedStatement ps = prepare(c, sql, params, Statement.NO_GENERATED_KEYS)) {
				try (ResultSet rs = ps.executeQuery()) {
					List<T> out = new ArrayList<>();
					Rows row = new Rows(rs);
					while (rs.next()) {
						out.add(mapper.map(row));
					}
					return out;
				}
			} catch (SQLException e) {
				throw new DbException(e.getMessage() + " [" + sql + "]", e);
			} finally {
				RequestTiming.finish(Phase.SQL, query);
			}
		});
	}

	public static <T> Optional<T> first(String sql, RowMapper<T> mapper, Object... params) {
		List<T> all = list(sql, mapper, params);
		return all.isEmpty() ? Optional.empty() : Optional.ofNullable(all.get(0));
	}

	/** The first column of the first row as a number (0 when there is no row or it is null): counts and sums. */
	public static long number(String sql, Object... params) {
		return first(sql, r -> r.lng(1), params).orElse(0L);
	}

	/** insert / update / delete: the number of rows changed. */
	public static int update(String sql, Object... params) {
		return tx(() -> {
			Connection c = CURRENT.get().connection;
			long query = RequestTiming.start();
			try (PreparedStatement ps = prepare(c, sql, params, Statement.NO_GENERATED_KEYS)) {
				return ps.executeUpdate();
			} catch (SQLException e) {
				throw new DbException(e.getMessage() + " [" + sql + "]", e);
			} finally {
				RequestTiming.finish(Phase.SQL, query);
			}
		});
	}

	/** An insert into a table with an identity "id" column: returns the new id. */
	public static long insert(String sql, Object... params) {
		return tx(() -> {
			Connection c = CURRENT.get().connection;
			long query = RequestTiming.start();
			try (PreparedStatement ps = prepare(c, sql, params, Statement.RETURN_GENERATED_KEYS)) {
				ps.executeUpdate();
				try (ResultSet keys = ps.getGeneratedKeys()) {
					if (!keys.next()) {
						throw new SQLException("No id returned");
					}
					return keys.getLong(1);
				}
			} catch (SQLException e) {
				throw new DbException(e.getMessage() + " [" + sql + "]", e);
			} finally {
				RequestTiming.finish(Phase.SQL, query);
			}
		});
	}

	/** Runs SQL statements (separated by ";") as they are: schema scripts in tests. */
	public static void script(String sql) {
		tx(() -> {
			try (Statement st = CURRENT.get().connection.createStatement()) {
				st.execute(sql);
			}
		});
	}

	private static PreparedStatement prepare(Connection connection, String sql, Object[] params, int generatedKeys) throws SQLException {
		if (Arrays.stream(params).anyMatch(Collection.class::isInstance)) {
			StringBuilder expanded = new StringBuilder();
			List<Object> bound = new ArrayList<>();
			int start = 0;
			for (Object param : params) {
				int placeholder = sql.indexOf('?', start);
				if (placeholder < 0) {
					throw new SQLException("Too many parameters for SQL");
				}
				expanded.append(sql, start, placeholder);
				if (param instanceof Collection<?> values) {
					expanded.append(values.isEmpty() ? "NULL" : String.join(", ", java.util.Collections.nCopies(values.size(), "?")));
					bound.addAll(values);
				} else {
					expanded.append('?');
					bound.add(param);
				}
				start = placeholder + 1;
			}
			sql = expanded.append(sql, start, sql.length()).toString();
			params = bound.toArray();
		}
		PreparedStatement statement = connection.prepareStatement(sql, generatedKeys);
		try {
			bind(statement, params);
			return statement;
		} catch (SQLException | RuntimeException e) {
			try {
				statement.close();
			} catch (SQLException close) {
				e.addSuppressed(close);
			}
			throw e;
		}
	}

	private static void bind(PreparedStatement ps, Object[] params) throws SQLException {
		for (int i = 0; i < params.length; i++) {
			Object v = params[i];
			int n = i + 1;
			if (v == null) {
				ps.setNull(n, Types.NULL);
			} else if (v instanceof Instant instant) {
				ps.setObject(n, LocalDateTime.ofInstant(instant, ZoneOffset.UTC));
			} else if (v instanceof LocalDate || v instanceof LocalTime) {
				ps.setObject(n, v);
			} else if (v instanceof Enum<?> e) {
				ps.setString(n, e.name());
			} else if (v instanceof byte[] bytes) {
				ps.setBytes(n, bytes);
			} else {
				ps.setObject(n, v);
			}
		}
	}
}
