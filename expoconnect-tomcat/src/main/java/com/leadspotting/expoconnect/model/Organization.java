package com.leadspotting.expoconnect.model;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.leadspotting.expoconnect.db.Entity;

/** A company. Its sectors are in organization_category. */
public class Organization implements Entity {

	private Long id;
	private String name;
	private String country;
	private String city;
	private String website;
	private String description;
	private OrgType type;
	private String employeeRange;
	private String booth;
	/** Comma separated country names the company sells to. */
	private String targetMarkets;
	private String linkedinUrl;
	private String color;
	private Integer foundedYear;
	/** Version of the uploaded logo, used to refresh the browser cache after changes. */
	private Long logoVersion;
	/** Products and services, one per line. */
	private String products;
	/** The booth's position on the venue map, in percent (null = not placed). */
	private Double mapX;
	private Double mapY;
	private Set<Category> categories = new LinkedHashSet<>();

	public List<String> targetMarketList() {
		if (targetMarkets == null || targetMarkets.isBlank()) {
			return List.of();
		}
		return Arrays.stream(targetMarkets.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
	}

	public List<String> productList() {
		if (products == null || products.isBlank()) {
			return List.of();
		}
		return Arrays.stream(products.split("\\R")).map(String::trim).filter(s -> !s.isEmpty()).toList();
	}

	@Override
	public Long getId() { return id; }
	@Override
	public void setId(Long id) { this.id = id; }
	public String getName() { return name; }
	public void setName(String name) { this.name = name; }
	public String getCountry() { return country; }
	public void setCountry(String country) { this.country = country; }
	public String getCity() { return city; }
	public void setCity(String city) { this.city = city; }
	public String getWebsite() { return website; }
	public void setWebsite(String website) { this.website = website; }
	public String getDescription() { return description; }
	public void setDescription(String description) { this.description = description; }
	public OrgType getType() { return type; }
	public void setType(OrgType type) { this.type = type; }
	public String getEmployeeRange() { return employeeRange; }
	public void setEmployeeRange(String employeeRange) { this.employeeRange = employeeRange; }
	public String getBooth() { return booth; }
	public void setBooth(String booth) { this.booth = booth; }
	public String getTargetMarkets() { return targetMarkets; }
	public void setTargetMarkets(String targetMarkets) { this.targetMarkets = targetMarkets; }
	public String getLinkedinUrl() { return linkedinUrl; }
	public void setLinkedinUrl(String linkedinUrl) { this.linkedinUrl = linkedinUrl; }
	public String getColor() { return color; }
	public void setColor(String color) { this.color = color; }
	public Integer getFoundedYear() { return foundedYear; }
	public void setFoundedYear(Integer foundedYear) { this.foundedYear = foundedYear; }
	/** The company's sectors. After changing them, save with OrganizationDao.saveCategories. */
	public Set<Category> getCategories() { return categories; }
	public Long getLogoVersion() { return logoVersion; }
	public void setLogoVersion(Long logoVersion) { this.logoVersion = logoVersion; }
	public String getProducts() { return products; }
	public void setProducts(String products) { this.products = products; }
	public Double getMapX() { return mapX; }
	public void setMapX(Double mapX) { this.mapX = mapX; }
	public Double getMapY() { return mapY; }
	public void setMapY(Double mapY) { this.mapY = mapY; }
}
