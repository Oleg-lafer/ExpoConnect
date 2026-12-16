package com.leadspotting.expoconnect.integration;

import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.integration.SalesBriefModels.SalesBriefInfo;

/** LinkedIn information about a participant and their company, from the LeadSpotting SalesBrief API. */
public interface SalesBriefClient {

	/** Full brief (including email); callers must apply privacy rules before showing it. */
	SalesBriefInfo lookup(Participant participant);
}
