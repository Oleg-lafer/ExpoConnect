package com.leadspotting.expoconnect.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** JSON in and out (Jackson 3). Dates and times are ISO text ("2026-11-30", "2026-11-30T08:00:00Z"); nulls are kept. */
public final class Json {

	public static final JsonMapper MAPPER = JsonMapper.builder()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.build();

	private Json() {
	}

	public static String write(Object value) {
		return MAPPER.writeValueAsString(value);
	}

	/** Parses JSON text into the type (a record or class); throws {@link IllegalArgumentException} on bad JSON. */
	public static <T> T read(String json, Class<T> type) {
		try {
			return MAPPER.readValue(json, type);
		} catch (JacksonException e) {
			throw new IllegalArgumentException("Bad JSON: " + e.getOriginalMessage(), e);
		}
	}

	public static JsonNode tree(String json) {
		try {
			return MAPPER.readTree(json);
		} catch (JacksonException e) {
			throw new IllegalArgumentException("Bad JSON: " + e.getOriginalMessage(), e);
		}
	}
}
