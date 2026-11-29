package com.zenobase.mcp.resources;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.JsonSchemas;
import com.zenobase.mcp.McpArgs;
import com.zenobase.mcp.McpAuth;
import com.zenobase.models.Bucket;
import com.zenobase.repositories.EventRepository;
import io.helidon.common.media.type.MediaType;
import io.helidon.common.media.type.MediaTypes;
import io.helidon.extensions.mcp.server.McpResource;
import io.helidon.extensions.mcp.server.McpResourceRequest;
import io.helidon.extensions.mcp.server.McpResourceResult;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObjectBuilder;
import java.util.Optional;

/**
 * {@code zenobase://bucket/{bucket_id}}: bucket metadata and field schema. Not enumerated in {@code resources/list}
 * (the granted set needs the caller's Authorization); {@link com.zenobase.mcp.tools.BucketsTool} covers discovery.
 */
public class BucketResourceProvider implements McpResource {

	private static final String URI_TEMPLATE = "zenobase://bucket/{bucket_id}";

	private final EventRepository events;
	private final ConsentEnforcer enforcer;

	@Inject
	public BucketResourceProvider(EventRepository events, ConsentEnforcer enforcer) {
		this.events = events;
		this.enforcer = enforcer;
	}

	@Override
	public String uri() {
		return URI_TEMPLATE;
	}

	@Override
	public String name() {
		return "bucket";
	}

	@Override
	public String description() {
		return "A Zenobase bucket: id, label, description, archived flag, and the JSON Schema of its fields.";
	}

	@Override
	public Optional<String> title() {
		return Optional.of("Zenobase Bucket");
	}

	@Override
	public MediaType mediaType() {
		return MediaTypes.APPLICATION_JSON;
	}

	@Override
	public McpResourceResult resource(McpResourceRequest request) {
		String bucketId = McpArgs.requireString(request.parameters(), "bucket_id");
		Bucket bucket = enforcer.requireRead(McpAuth.require(request), bucketId);
		JsonObjectBuilder payload = Json.createObjectBuilder().add("@id", bucket.getId());
		if (bucket.getLabel() != null) {
			payload.add("label", bucket.getLabel());
		}
		if (bucket.getDescription() != null) {
			payload.add("description", bucket.getDescription());
		}
		payload.add("archived", bucket.isArchived()).add("schema", JsonSchemas.forBucket(events, bucket));
		return McpResourceResult.create(payload.build().toString());
	}
}
