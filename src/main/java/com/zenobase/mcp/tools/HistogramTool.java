package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpArgs.requireString;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.facets.HistogramFacet;
import io.helidon.extensions.mcp.server.McpParameters;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;

/** Numeric histogram (bucket counts) for one numeric field in a bucket. */
public class HistogramTool extends FacetToolSupport {

	private static final String SCHEMA = ToolSchemas.bucketIdAnd(
		List.of("field", "interval"),
		Map.entry("field", ToolSchemas.stringProperty("Numeric field to bin on.")),
		Map.entry("interval", ToolSchemas.stringProperty("Bin width (as a number, e.g. \"10\")."))
	);

	@Inject
	public HistogramTool(EventRepository events, ConsentEnforcer enforcer) {
		super(events, enforcer);
	}

	@Override
	public String name() {
		return "histogram";
	}

	@Override
	public String description() {
		return "Counts of events binned by a numeric field, with a configurable interval.";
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
		String interval = requireString(args, "interval");
		return runFacet(request, bucketId, HistogramFacet.TYPE, Map.of("field", field, "interval", interval));
	}
}
