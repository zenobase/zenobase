package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpArgs.optInt;
import static com.zenobase.mcp.McpArgs.requireString;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.repositories.EventRepository;
import com.zenobase.search.facets.CountFacet;
import io.helidon.extensions.mcp.server.McpParameters;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.inject.Inject;
import java.util.List;
import java.util.Map;

/** Top values for a string/term field (count per distinct value). */
public class TermsTool extends FacetToolSupport {

	private static final int MAX_LIMIT = 500;
	private static final String SCHEMA = ToolSchemas.bucketIdAnd(
		List.of("field"),
		Map.entry("field", ToolSchemas.stringProperty("Field to group by.")),
		Map.entry(
			"limit",
			ToolSchemas.integerProperty(
				"Max distinct values to return (1-" + MAX_LIMIT + ", default 10).",
				1,
				MAX_LIMIT
			)
		)
	);

	@Inject
	public TermsTool(EventRepository events, ConsentEnforcer enforcer) {
		super(events, enforcer);
	}

	@Override
	public String name() {
		return "terms";
	}

	@Override
	public String description() {
		return "Top distinct values for a field, with counts. Use for tag/category-style analysis.";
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
		int limit = Math.clamp(optInt(args, "limit", 10), 1, MAX_LIMIT);
		return runFacet(request, bucketId, CountFacet.TYPE, Map.of("field", field, "limit", Integer.toString(limit)));
	}
}
