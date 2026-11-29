package com.zenobase.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.zenobase.json.JsonSchema;
import jakarta.json.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Null fields omitted (mirrors {@code @JsonInclude(NON_NULL)}); nested schemas recurse. */
public class JsonSchemasTest {

	@Test
	public void testNullFieldsOmitted() {
		assertThat(JsonSchemas.toJsonObject(JsonSchema.string()).keySet()).containsExactly("type");
	}

	@Test
	public void testFormatAndReadOnly() {
		JsonObject result = JsonSchemas.toJsonObject(JsonSchema.string("date-time").asReadOnly());
		assertThat(result.getString("format")).isEqualTo("date-time");
		assertThat(result.getBoolean("readOnly")).isTrue();
	}

	@Test
	public void testObjectWithProperties() {
		Map<String, JsonSchema> props = new LinkedHashMap<>();
		props.put("name", JsonSchema.string());
		props.put("age", JsonSchema.integer());
		JsonObject properties = JsonSchemas.toJsonObject(JsonSchema.object(props)).getJsonObject("properties");
		assertThat(properties.getJsonObject("name").getString("type")).isEqualTo("string");
		assertThat(properties.getJsonObject("age").getString("type")).isEqualTo("integer");
	}

	@Test
	public void testOneOfAndArrayRecurse() {
		// forFields' default shape: oneOf(scalar, array(scalar))
		JsonObject result = JsonSchemas.toJsonObject(
			JsonSchema.oneOf(JsonSchema.string("date-time"), JsonSchema.array(JsonSchema.string("date-time")))
		);
		assertThat(result.containsKey("type")).isFalse();
		assertThat(result.getJsonArray("oneOf").getJsonObject(0).getString("format")).isEqualTo("date-time");
		JsonObject array = result.getJsonArray("oneOf").getJsonObject(1);
		assertThat(array.getString("type")).isEqualTo("array");
		assertThat(array.getJsonObject("items").getString("format")).isEqualTo("date-time");
	}
}
