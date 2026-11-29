package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpArgs.requireString;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.facets.StatsFacet;
import io.helidon.extensions.mcp.server.McpParameters;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;

/** Extended statistics (count, min, max, sum, avg, stdev) for one numeric field in a bucket. */
public class StatsTool extends FacetToolSupport {

	private static final String SCHEMA = ToolSchemas.bucketIdAnd(
		List.of("field"),
		Map.entry("field", ToolSchemas.stringProperty("Name of the numeric field to aggregate."))
	);

	@Inject
	public StatsTool(EventRepository events, ConsentEnforcer enforcer) {
		super(events, enforcer);
	}

	@Override
	public String name() {
		return "stats";
	}

	@Override
	public String description() {
		return "Aggregate statistics (count/min/max/sum/avg/stdev) for one numeric field in a bucket.";
	}

	@Override
	public String schema() {
		return SCHEMA;
	}

	@Override
	public McpToolResult tool(McpToolRequest request) {
		McpParameters args = request.arguments();
		String bucketId = requireString(args, "bucket_id");
		String field = requireString(args, "field");
		return runFacet(request, bucketId, StatsFacet.TYPE, Map.of("field", field));
	}
}
