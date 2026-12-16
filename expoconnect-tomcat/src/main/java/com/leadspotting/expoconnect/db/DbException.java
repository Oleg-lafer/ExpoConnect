package com.leadspotting.expoconnect.db;

import java.sql.SQLException;

/** A database error. {@link #isConstraintViolation()}: a unique key, foreign key or check refused the change. */
public class DbException extends RuntimeException {

	public DbException(String message, SQLException cause) {
		super(message, cause);
	}

	public String sqlState() {
		return getCause() instanceof SQLException s ? s.getSQLState() : null;
	}

	/** SQL state class 23: integrity constraint violation (e.g. the same request saved twice at once). */
	public boolean isConstraintViolation() {
		String state = sqlState();
		return state != null && state.startsWith("23");
	}
}
