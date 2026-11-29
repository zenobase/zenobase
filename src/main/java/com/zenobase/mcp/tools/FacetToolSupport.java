package com.zenobase.mcp.tools;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.McpAuth;
import com.zenobase.models.Bucket;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.EventSearchBuilder;
import com.zenobase.search.Search;
import com.zenobase.search.facets.FacetOptions;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpTool;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import io.helidon.jsonrpc.core.JsonRpcError;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Base for facet tools: parses constraints, checks consent, and runs one facet search on the bucket. */
abstract class FacetToolSupport implements McpTool {

	private final EventRepository events;
	private final ConsentEnforcer enforcer;

	protected FacetToolSupport(EventRepository events, ConsentEnforcer enforcer) {
		this.events = events;
		this.enforcer = enforcer;
	}

	/** Runs a facet of {@code type} named after the tool, with tool-specific {@code options}. */
	protected McpToolResult runFacet(
		McpToolRequest request,
		String bucketId,
		String type,
		Map<String, String> options
	) {
		List<String> constraints = ConstraintParser.parse(request.arguments().get("constraints"));
		Map<String, String> facet = new LinkedHashMap<>();
		facet.put("id", name());
		facet.put("type", type);
		facet.putAll(options);
		try {
			Bucket bucket = enforcer.requireRead(McpAuth.require(request), bucketId);
			Search search = new EventSearchBuilder()
				.addConstraints(constraints)
				.addFacet(new FacetOptions(facet))
				.buildSearch();
			return McpToolResult.create(events.find(bucket.getId(), search).toString());
		} catch (IllegalArgumentException e) {
			throw new McpException(JsonRpcError.INVALID_PARAMS, "Invalid query: " + e.getMessage());
		}
	}
}
