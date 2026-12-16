package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.leadspotting.expoconnect.commands.ViewMapper;
import com.leadspotting.expoconnect.model.Organization;

class ViewMapperTest {

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", " \t" })
	void unnamedOrganizationUsesFallbackInitials(String name) {
		Organization company = new Organization();
		company.setName(name);
		assertThat(ViewMapper.org(company, "en").initials()).isEqualTo("?");
	}
}
