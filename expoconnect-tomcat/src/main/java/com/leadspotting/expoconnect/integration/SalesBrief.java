package com.leadspotting.expoconnect.integration;

import com.leadspotting.expoconnect.web.Config;

/**
 * Live SalesBrief lookups require SALESBRIEF_ENDPOINT and SALESBRIEF_USER_ID.
 * The sample client is used when these settings are absent or SALESBRIEF_ENABLED is false.
 */
public final class SalesBrief {

	private static volatile SalesBriefClient client;

	private SalesBrief() {
	}

	public static SalesBriefClient client() {
		SalesBriefClient c = client;
		if (c == null) {
			MockSalesBriefClient sample = new MockSalesBriefClient();
			String endpoint = Config.get("salesbrief.endpoint", null);
			String userId = Config.get("salesbrief.user-id", null);
			c = !Config.flag("salesbrief.enabled", true) || endpoint == null || userId == null ? sample
					: new HttpSalesBriefClient(endpoint, userId, sample);
			client = c;
		}
		return c;
	}

	/** Tests: use this client instead. */
	public static void setClient(SalesBriefClient c) {
		client = c;
	}
}
