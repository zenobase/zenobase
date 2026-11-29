package com.zenobase.mcp.tools;

import com.zenobase.mcp.GrantedBuckets;
import com.zenobase.mcp.McpAuth;
import com.zenobase.mcp.McpErrors;
import com.zenobase.models.Bucket;
import com.zenobase.oauth.Authorization;
import io.helidon.extensions.mcp.server.McpTool;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;

/**
 * Lists the buckets the calling external client has been granted access to, so the model can find a {@code bucket_id}
 * without knowing one up front ({@link com.zenobase.mcp.resources.BucketResourceProvider} only exposes a URI template).
 */
public class BucketsTool implements McpTool {

	private final GrantedBuckets granted;

	@Inject
	public BucketsTool(GrantedBuckets granted) {
		this.granted = granted;
	}

	@Override
	public String name() {
		return "buckets";
	}

	@Override
	public String description() {
		return (
			"Lists the Zenobase buckets the user has granted this client access to. Returns id, label, description, " +
			"and archived flag for each. Call this first when the user references Zenobase data without specifying a " +
			"particular bucket, so subsequent calls to events/histogram/stats/terms/timeline can pass the right bucket_id. " +
			"To see which fields each bucket has (including synthesized timestamp sub-fields usable in constraints), " +
			"call the `schema` tool with the bucket's id."
		);
	}

	@Override
	public String schema() {
		return ToolSchemas.empty();
	}

	@Override
	public McpToolResult tool(McpToolRequest request) {
		return McpErrors.guard(() -> list(request));
	}

	private McpToolResult list(McpToolRequest request) {
		Authorization auth = McpAuth.require(request);
		GrantedBuckets.Result result = granted.list(auth);
		JsonArrayBuilder array = Json.createArrayBuilder();
		for (Bucket bucket : result.buckets()) {
			array.add(toJson(bucket));
		}
		JsonObjectBuilder node = Json.createObjectBuilder().add("buckets", array);
		if (result.consentUrl() != null) {
			node.add("_meta", Json.createObjectBuilder().add("consent_url", result.consentUrl()));
		}
		return McpToolResult.create(node.build().toString());
	}

	private static JsonObject toJson(Bucket bucket) {
		JsonObjectBuilder node = Json.createObjectBuilder().add("id", bucket.getId());
		if (bucket.getLabel() != null) {
			node.add("label", bucket.getLabel());
		}
		if (bucket.getDescription() != null) {
			node.add("description", bucket.getDescription());
		}
		if (bucket.isArchived()) {
			node.add("archived", true);
		}
		return node.build();
	}
}
