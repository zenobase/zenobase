package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpArgs.optInt;
import static com.zenobase.mcp.McpArgs.optString;
import static com.zenobase.mcp.McpArgs.requireString;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.facets.ListFacet;
import io.helidon.extensions.mcp.server.McpParameters;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;

/** Returns raw events from a bucket. Backed by the list facet, same code path as the REST API. */
public class EventsTool extends FacetToolSupport {

	private static final int MAX_LIMIT = 500;
	private static final String SCHEMA = ToolSchemas.bucketIdAnd(
		List.of(),
		Map.entry(
			"limit",
			ToolSchemas.integerProperty("Maximum events to return (1-" + MAX_LIMIT + "). Defaults to 50.", 1, MAX_LIMIT)
		),
		Map.entry("offset", ToolSchemas.integerProperty("Pagination offset. Defaults to 0.", 0, 10000)),
		Map.entry(
			"order",
			ToolSchemas.stringProperty(
				"Order expression, e.g. '-timestamp' (most recent first) or 'timestamp' (oldest first). " +
					"Defaults to '-timestamp'."
			)
		)
	);

	@Inject
	public EventsTool(EventRepository events, ConsentEnforcer enforcer) {
		super(events, enforcer);
	}

	@Override
	public String name() {
		return "events";
	}

	@Override
	public String description() {
		return "Lists raw events from a bucket, optionally filtered by constraints, with limit/offset/order.";
	}

	@Override
	public String schema() {
		return SCHEMA;
	}

	@Override
	public McpToolResult tool(McpToolRequest request) {
		McpParameters args = request.arguments();
		String bucketId = requireString(args, "bucket_id");
		int limit = Math.clamp(optInt(args, "limit", 50), 1, MAX_LIMIT);
		int offset = Math.max(0, optInt(args, "offset", 0));
		String order = optString(args, "order", "-timestamp");
		return runFacet(
			request,
			bucketId,
			ListFacet.TYPE,
			Map.of("offset", Integer.toString(offset), "limit", Integer.toString(limit), "order", order)
		);
	}
}
