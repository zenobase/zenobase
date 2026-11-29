package com.zenobase.mcp.tools;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.JsonSchemas;
import com.zenobase.mcp.McpArgs;
import com.zenobase.mcp.McpAuth;
import com.zenobase.models.Bucket;
import com.zenobase.repositories.EventRepository;
import io.helidon.extensions.mcp.server.McpTool;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;

/**
 * A bucket's field schema, including synthesized {@code timestamp.*} sub-fields. Same payload as the
 * {@code zenobase://bucket/{id}} resource; a tool because LLM clients don't fetch resources on their own.
 */
public class SchemaTool implements McpTool {

	private static final String SCHEMA = ToolSchemas.bucketIdOnly();

	private final EventRepository events;
	private final ConsentEnforcer enforcer;

	@Inject
	public SchemaTool(EventRepository events, ConsentEnforcer enforcer) {
		this.events = events;
		this.enforcer = enforcer;
	}

	@Override
	public String name() {
		return "schema";
	}

	@Override
	public String description() {
		return (
			"Returns the schema for one bucket: id, label, description, archived flag, and the JSON Schema of its " +
			"fields. Timestamp-typed fields expose synthesized sub-fields (e.g. timestamp.hour_of_day, " +
			"timestamp.day_of_week, timestamp.month_of_year) that can be used in constraints to filter by time of day, " +
			"day of week, etc. Call this when you need to know what fields are queryable on a specific bucket before " +
			"building constraints for events/histogram/stats/terms/timeline."
		);
	}

	@Override
	public String schema() {
		return SCHEMA;
	}

	@Override
	public McpToolResult tool(McpToolRequest request) {
		String bucketId = McpArgs.requireString(request.arguments(), "bucket_id");
		Bucket bucket = enforcer.requireRead(McpAuth.require(request), bucketId);
		JsonObject payload = BucketsTool.toJson(bucket).add("schema", JsonSchemas.forBucket(events, bucket)).build();
		return McpToolResult.create(payload.toString());
	}
}
