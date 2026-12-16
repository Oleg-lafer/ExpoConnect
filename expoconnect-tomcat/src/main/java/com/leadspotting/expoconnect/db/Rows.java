package com.leadspotting.expoconnect.db;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;

/** The current row of a query, with typed getters that return null for SQL NULL. */
public final class Rows {

	private final ResultSet rs;

	Rows(ResultSet rs) {
		this.rs = rs;
	}

	public String str(String column) throws SQLException {
		return rs.getString(column);
	}

	public Long lng(String column) throws SQLException {
		long v = rs.getLong(column);
		return rs.wasNull() ? null : v;
	}

	/** By position (1 = first column); 0 for NULL. */
	public long lng(int column) throws SQLException {
		return rs.getLong(column);
	}

	public String str(int column) throws SQLException {
		return rs.getString(column);
	}

	public Integer integer(String column) throws SQLException {
		int v = rs.getInt(column);
		return rs.wasNull() ? null : v;
	}

	public int num(String column) throws SQLException {
		return rs.getInt(column);
	}

	public Double dbl(String column) throws SQLException {
		double v = rs.getDouble(column);
		return rs.wasNull() ? null : v;
	}

	/** Boolean column; null stays null. */
	public Boolean bool(String column) throws SQLException {
		boolean v = rs.getBoolean(column);
		return rs.wasNull() ? null : v;
	}

	/** Boolean column; null reads as false. */
	public boolean flag(String column) throws SQLException {
		return rs.getBoolean(column);
	}

	public Instant instant(String column) throws SQLException {
		LocalDateTime t = rs.getObject(column, LocalDateTime.class);
		return t == null ? null : t.toInstant(ZoneOffset.UTC);
	}

	public LocalDate date(String column) throws SQLException {
		return rs.getObject(column, LocalDate.class);
	}

	public LocalTime time(String column) throws SQLException {
		return rs.getObject(column, LocalTime.class);
	}

	public byte[] bytes(String column) throws SQLException {
		return rs.getBytes(column);
	}

	/** An enum stored as its name; unknown or empty values read as null. */
	public <E extends Enum<E>> E enumOf(Class<E> type, String column) throws SQLException {
		String v = rs.getString(column);
		if (v == null || v.isBlank()) {
			return null;
		}
		try {
			return Enum.valueOf(type, v.trim());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
