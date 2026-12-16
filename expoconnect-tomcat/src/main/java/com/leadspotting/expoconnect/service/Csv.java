package com.leadspotting.expoconnect.service;

import java.nio.charset.StandardCharsets;

/**
 * Small CSV builder for exports. UTF-8 with a byte-order mark so Excel opens Hebrew correctly;
 * values that look like formulas are prefixed with ' (CSV injection).
 */
public final class Csv {

	private final StringBuilder sb = new StringBuilder("﻿");

	public Csv row(Object... values) {
		for (int i = 0; i < values.length; i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append(cell(values[i]));
		}
		sb.append("\r\n");
		return this;
	}

	static String cell(Object value) {
		String s = value == null ? "" : String.valueOf(value);
		if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 && !s.matches("-?\\d+(\\.\\d+)?")) {
			s = "'" + s;
		}
		if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r") || s.contains("'")) {
			s = "\"" + s.replace("\"", "\"\"") + "\"";
		}
		return s;
	}

	/** The file to download (an API answer). */
	public com.leadspotting.expoconnect.web.FileResult download(String filename) {
		return new com.leadspotting.expoconnect.web.FileResult("text/csv; charset=UTF-8", filename, sb.toString().getBytes(StandardCharsets.UTF_8), 0);
	}

	@Override
	public String toString() {
		return sb.toString();
	}
}
