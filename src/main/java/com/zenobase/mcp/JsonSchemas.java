package com.zenobase.mcp;

import com.zenobase.json.JsonSchema;
import com.zenobase.models.Bucket;
import com.zenobase.models.Event;
import com.zenobase.repositories.EventRepository;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import java.util.Map;

/**
 * Serializes {@link JsonSchema} to jakarta.json, omitting nulls like its {@code @JsonInclude(NON_NULL)}. Kept in this
 * package to confine jakarta.json to the MCP surface.
 */
public final class JsonSchemas {

	private JsonSchemas() {}

	/** The field schema of a bucket, including synthesized {@code timestamp.*} sub-fields. */
	public static JsonObject forBucket(EventRepository events, Bucket bucket) {
		return toJsonObject(JsonSchema.forFields(events.fields(bucket.getId()), Event.READ_ONLY_FIELDS));
	}

	public static JsonObject toJsonObject(JsonSchema schema) {
		JsonObjectBuilder builder = Json.createObjectBuilder();
		if (schema.type() != null) {
			builder.add("type", schema.type());
		}
		if (schema.format() != null) {
			builder.add("format", schema.format());
		}
		if (schema.properties() != null) {
			JsonObjectBuilder props = Json.createObjectBuilder();
			for (Map.Entry<String, JsonSchema> entry : schema.properties().entrySet()) {
				props.add(entry.getKey(), toJsonObject(entry.getValue()));
			}
			builder.add("properties", props);
		}
		if (schema.items() != null) {
			builder.add("items", toJsonObject(schema.items()));
		}
		if (schema.oneOf() != null) {
			JsonArrayBuilder array = Json.createArrayBuilder();
			for (JsonSchema alt : schema.oneOf()) {
				array.add(toJsonObject(alt));
			}
			builder.add("oneOf", array);
		}
		if (schema.readOnly() != null) {
			builder.add("readOnly", schema.readOnly());
		}
		return builder.build();
	}
}
