package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.MySqlSchema;

/**
 * The real MySQL schema uses the agreed identifiers, and every DAO can read its table.
 */
class SchemaTest {

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	/** Each DAO's columns exist with the expected types: every row of every table is read back into its object. */
	@Test
	void everyTableMapsToItsClass() throws IllegalAccessException {
		int checked = 0;
		for (Field f : Daos.class.getFields()) {
			if (Modifier.isStatic(f.getModifiers()) && Dao.class.isAssignableFrom(f.getType())) {
				Dao<?> dao = (Dao<?>) f.get(null);
				List<?> rows = Db.tx(() -> dao.all());
				long count = Db.tx(() -> Db.number("select count(*) from " + dao.table()));
				assertThat(rows).as(dao.table()).hasSize((int) count);
				checked++;
			}
		}
		assertThat(checked).isGreaterThan(20);
	}

	@Test
	void baselineCreatesAllExpoTablesAndTheirForeignKeys() throws IOException {
		String ddl = Files.readString(Path.of("src/main/resources/db/mysql/V1__expoconnect.sql"), StandardCharsets.UTF_8);
		var names = Pattern.compile("(?m)^create table `([^`]+)`").matcher(ddl)
				.results().map(match -> match.group(1)).toList();
		assertThat(names).hasSize(32).doesNotHaveDuplicates()
				.allMatch(name -> name.matches("expo_(MEETING|[A-Z]+_[a-z][a-z_]*)"));
		var actual = Db.list("""
				select table_name from information_schema.tables
				where table_schema = database() and table_type = 'BASE TABLE' and left(table_name, 5) = 'expo_'
				""", row -> row.str(1));
		assertThat(actual).hasSize(33).containsAll(names).contains(MySqlSchema.HISTORY_TABLE);
		assertThat(Db.list("select test_marker from leads", row -> row.lng(1))).containsExactly(42L);
		var references = Db.list("""
				select referenced_table_name from information_schema.key_column_usage
				where table_schema = database() and referenced_table_schema = database()
				""", row -> row.str(1));
		assertThat(references).hasSize((int) Pattern.compile("(?m)^    foreign key").matcher(ddl).results().count()).allMatch(names::contains);
		MySqlSchema.prepare(Db.dataSource(), false, null);
	}
}
