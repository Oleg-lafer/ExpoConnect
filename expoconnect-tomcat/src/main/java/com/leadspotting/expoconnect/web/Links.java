package com.leadspotting.expoconnect.web;

/**
 * Addresses the API hands out in its answers (logos, venue maps, calendar feeds). The pages may be opened from
 * another site or from disk, so these are full addresses of ExpoConnect.jsp: from EXPO_API_URL when set (a server
 * behind a proxy), otherwise built from the request that came in.
 */
public final class Links {

	private Links() {
	}

	/** The API's own address, e.g. "http://localhost:8080/expoconnect/ExpoConnect.jsp". */
	public static String api() {
		String configured = Config.get("expo.api-url", null);
		if (configured != null) {
			return configured;
		}
		return Call.current().map(c -> {
			var r = c.request();
			String scheme = r.getScheme();
			int port = r.getServerPort();
			boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
			return scheme + "://" + r.getServerName() + (defaultPort ? "" : ":" + port) + r.getContextPath() + "/ExpoConnect.jsp";
		}).orElse("ExpoConnect.jsp");
	}

	/** A GET address of a public command, e.g. command("GetLogo", "Id", 5, "v", 3). */
	public static String command(String command, Object... params) {
		StringBuilder sb = new StringBuilder(api()).append("?Command=").append(command);
		for (int i = 0; i + 1 < params.length; i += 2) {
			sb.append('&').append(params[i]).append('=')
					.append(java.net.URLEncoder.encode(String.valueOf(params[i + 1]), java.nio.charset.StandardCharsets.UTF_8));
		}
		return sb.toString();
	}
}
