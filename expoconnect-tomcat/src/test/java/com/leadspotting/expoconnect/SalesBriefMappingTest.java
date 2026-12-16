package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.integration.HttpSalesBriefClientAccess;
import com.leadspotting.expoconnect.integration.SalesBriefModels.SalesBriefInfo;

/** Mapping of the real SalesBrief response shape (keys with typos / trailing spaces, placeholder values). */
class SalesBriefMappingTest {

	private static Map<String, Object> sample() {
		Map<String, Object> j = new LinkedHashMap<>();
		j.put("Prospect name", "Jane Doe");
		j.put("LinkednUrl", "https://www.linkedin.com/in/jane-doe/");
		j.put("Prospect geo", "Tel Aviv, Israel");
		j.put("Prospect summary", "Sales leader.");
		j.put("Education summary", "Educational background includes:  in  from Tel Aviv University;  in  from Some High School.");
		j.put("Prospect Email", "jane@example.com");
		j.put("Company", "Acme");
		j.put("Company desription", "");
		j.put("Founded year", "N/A");
		j.put("Role", "VP Sales");
		j.put("Role Pain posts", "[Long sales cycles., Hiring good reps, fast.]");
		j.put("How long in the company? ", "3 years");
		j.put("Past exerpeience", "Career highlights include: VP Sales at Acme (2022–present); Director at Beta (2018–2022).");
		j.put("Senriority", "No Seniority level detected");
		j.put("ice break ", "Ask about the new office.");
		j.put("Last Personal posts", List.of());
		j.put("Common grounds", "For VIP users only");
		return j;
	}

	@Test
	void mapsKeysAndDropsPlaceholders() {
		SalesBriefInfo info = HttpSalesBriefClientAccess.map(sample(), "https://www.linkedin.com/in/jane-doe/");
		assertThat(info.source()).isEqualTo("salesbrief");
		assertThat(info.person().name()).isEqualTo("Jane Doe");
		assertThat(info.person().tenure()).isEqualTo("3 years");
		assertThat(info.person().education()).isEqualTo("Tel Aviv University; Some High School.");
		assertThat(info.person().pastExperience()).startsWith("VP Sales at Acme");
		assertThat(info.person().seniority()).isNull();
		assertThat(info.company().description()).isNull();
		assertThat(info.company().founded()).isNull();
		assertThat(info.brief().painPoints()).containsExactly("Long sales cycles.", "Hiring good reps, fast.");
		assertThat(info.brief().iceBreaker()).isEqualTo("Ask about the new office.");
		assertThat(info.brief().commonGrounds()).isNull();
		assertThat(info.withoutEmail().person().email()).isNull();
	}

	@Test
	void unknownRolePlaceholder_givesNoPainPoints() {
		Map<String, Object> j = sample();
		j.put("Role Pain posts", "[Unknown role type – unable to determine common pain points., Consider refining the title "
				+ "(e.g., 'Sales Manager', 'Marketing Director', etc.)]");
		assertThat(HttpSalesBriefClientAccess.map(j, "u").brief().painPoints()).isEmpty();
	}

	@Test
	void emptyResponse_isNotFound() {
		assertThat(HttpSalesBriefClientAccess.map(Map.of("Prospect name", ""), "u").source()).isEqualTo("notFound");
	}
}
