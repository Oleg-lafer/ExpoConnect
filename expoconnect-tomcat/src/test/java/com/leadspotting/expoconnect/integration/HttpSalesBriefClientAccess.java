package com.leadspotting.expoconnect.integration;

import java.util.Map;

import com.leadspotting.expoconnect.integration.SalesBriefModels.SalesBriefInfo;

/** Lets tests reach the package-private response mapping of {@link HttpSalesBriefClient}. */
public final class HttpSalesBriefClientAccess {

	private HttpSalesBriefClientAccess() {
	}

	public static SalesBriefInfo map(Map<String, Object> raw, String linkedinUrl) {
		return HttpSalesBriefClient.map(raw, linkedinUrl);
	}
}
