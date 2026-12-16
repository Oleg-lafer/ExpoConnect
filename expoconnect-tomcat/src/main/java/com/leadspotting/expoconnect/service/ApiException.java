package com.leadspotting.expoconnect.service;

import java.util.Map;

/**
 * Business error with a stable code. The code is translated to English/Hebrew by {@link Messages} when the API
 * answers: {"status":"error", "error":{"code":…, "message":…}} with the HTTP status.
 */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;
	private final Map<String, Object> params;

	public ApiException(HttpStatus status, String code) {
		this(status, code, Map.of());
	}

	public ApiException(HttpStatus status, String code, Map<String, Object> params) {
		super(code);
		this.status = status;
		this.code = code;
		this.params = params;
	}

	public static ApiException notFound(String what) {
		return new ApiException(HttpStatus.NOT_FOUND, "notFound", Map.of("what", what));
	}

	public static ApiException forbidden() {
		return new ApiException(HttpStatus.FORBIDDEN, "forbidden");
	}

	public static ApiException badRequest(String code) {
		return new ApiException(HttpStatus.BAD_REQUEST, code);
	}

	public HttpStatus getStatus() { return status; }
	public String getCode() { return code; }
	public Map<String, Object> getParams() { return params; }
}
