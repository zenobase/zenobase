package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpArgs.optString;
import static com.zenobase.mcp.McpArgs.requireString;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.facets.TimelineFacet;
import io.helidon.extensions.mcp.server.McpParameters;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;

/** Time-bucketed counts (and optional sums) over a date range. */
public class TimelineTool extends FacetToolSupport {

	private static final String SCHEMA = ToolSchemas.bucketIdAnd(
		List.of(),
		Map.entry(
			"interval",
			ToolSchemas.stringPropertyWithEnum(
				"Time bucket size. Defaults to month.",
				"hour",
				"day",
				"week",
				"month",
				"quarter",
				"year"
			)
		)
	);

	@Inject
	public TimelineTool(EventRepository events, ConsentEnforcer enforcer) {
		super(events, enforcer);
	}

	@Override
	public String name() {
		return "timeline";
	}

	@Override
	public String description() {
		return "Counts events bucketed in time (by day/week/month/etc).";
	}

	@Override
	public String schema() {
		return SCHEMA;
	}

	@Override
	public McpToolResult tool(McpToolRequest request) {
		McpParameters args = request.arguments();
		String bucketId = requireString(args, "bucket_id");
		String interval = optString(args, "interval", "month");
		return runFacet(request, bucketId, TimelineFacet.TYPE, Map.of("interval", interval));
	}
}
