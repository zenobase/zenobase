package com.zenobase.mcp.tools;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import java.util.List;
import java.util.Map;

/**
 * Builds the JSON Schemas tools advertise via {@code tools/list}. Uses jakarta.json directly because Helidon's
 * {@code Schema} builder can't express {@code enum} or the untyped {@code constraints[].value}.
 */
final class ToolSchemas {

	private ToolSchemas() {}

	static JsonObject stringProperty(String description) {
		return Json.createObjectBuilder().add("type", "string").add("description", description).build();
	}

	static JsonObject stringPropertyWithEnum(String description, String... values) {
		return Json.createObjectBuilder()
			.add("type", "string")
			.add("description", description)
			.add("enum", Json.createArrayBuilder(List.of(values)))
			.build();
	}

	static JsonObject integerProperty(String description, int minimum, int maximum) {
		return Json.createObjectBuilder()
			.add("type", "integer")
			.add("description", description)
			.add("minimum", minimum)
			.add("maximum", maximum)
			.build();
	}

	/** Required {@code bucket_id}, then {@code extras}, then optional {@code constraints}. */
	@SafeVarargs
	static String bucketIdAnd(List<String> extraRequired, Map.Entry<String, JsonObject>... extras) {
		JsonObjectBuilder properties = Json.createObjectBuilder().add("bucket_id", bucketIdProperty());
		for (Map.Entry<String, JsonObject> extra : extras) {
			properties.add(extra.getKey(), extra.getValue());
		}
		properties.add("constraints", constraintsProperty());
		JsonArrayBuilder required = Json.createArrayBuilder().add("bucket_id");
		extraRequired.forEach(required::add);
		return object(properties, required);
	}

	/** Just the required {@code bucket_id} (no constraints). */
	static String bucketIdOnly() {
		return object(
			Json.createObjectBuilder().add("bucket_id", bucketIdProperty()),
			Json.createArrayBuilder().add("bucket_id")
		);
	}

	static String empty() {
		return Json.createObjectBuilder()
			.add("type", "object")
			.add("properties", Json.createObjectBuilder())
			.build()
			.toString();
	}

	private static String object(JsonObjectBuilder properties, JsonArrayBuilder required) {
		return Json.createObjectBuilder()
			.add("type", "object")
			.add("properties", properties)
			.add("required", required)
			.build()
			.toString();
	}

	private static JsonObject bucketIdProperty() {
		return stringProperty("ID of the bucket to query (the {id} from a zenobase://bucket/{id} URI).");
	}

	/** {@code value} is deliberately untyped (no {@code type}): scalars, or an array for {@code in}. */
	private static JsonObject constraintsProperty() {
		JsonObjectBuilder itemProps = Json.createObjectBuilder()
			.add("field", stringProperty("Field name from the bucket schema."))
			.add(
				"op",
				stringPropertyWithEnum("Comparison operator.", "eq", "ne", "gt", "gte", "lt", "lte", "in", "contains")
			)
			.add(
				"value",
				Json.createObjectBuilder()
					.add("description", "Scalar (string/number/bool) or, for 'in' op, an array.")
					.build()
			);
		JsonObject items = Json.createObjectBuilder()
			.add("type", "object")
			.add("properties", itemProps)
			.add("required", Json.createArrayBuilder().add("field").add("op").add("value"))
			.build();
		return Json.createObjectBuilder()
			.add("type", "array")
			.add(
				"description",
				"Optional list of AND-combined predicates. Each: {field, op, value}. " +
					"Ops: eq, ne, gt, gte, lt, lte, in (value=array), contains (substring). " +
					"Field names come from the bucket's schema (resource zenobase://bucket/{id})."
			)
			.add("items", items)
			.build();
	}
}
