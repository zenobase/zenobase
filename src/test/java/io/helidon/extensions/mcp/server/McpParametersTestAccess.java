package io.helidon.extensions.mcp.server;

import io.helidon.json.JsonParser;
import io.helidon.jsonrpc.core.JsonRpcParams;

/**
 * Test-only bridge to package-private constructors in Helidon MCP ({@link McpParameters} and the sealed request
 * implementations), so unit tests can build requests without standing up the transport.
 */
public final class McpParametersTestAccess {

	private McpParametersTestAccess() {}

	public static McpParameters parse(String json) {
		return new McpParameters(JsonRpcParams.create(JsonParser.create(json).readJsonValue()));
	}

	/** Wraps a request whose {@code parameters()} hold the JSON-RPC params, e.g. {@code {"arguments":{...}}}. */
	public static McpToolRequest toolRequest(McpRequest request) {
		return new McpToolRequestImpl(request);
	}

	public static McpResourceRequest resourceRequest(McpRequest request) {
		return new McpResourceRequestImpl(request);
	}
}
