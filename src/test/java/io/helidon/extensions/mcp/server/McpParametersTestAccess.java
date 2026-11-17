package io.helidon.extensions.mcp.server;

import io.helidon.json.JsonParser;
import io.helidon.jsonrpc.core.JsonRpcParams;

/**
 * Test-only bridge to {@link McpParameters}'s package-private constructor, so unit tests can build a parameter tree
 * without standing up the Helidon MCP transport.
 */
public final class McpParametersTestAccess {

	private McpParametersTestAccess() {}

	public static McpParameters parse(String json) {
		return new McpParameters(JsonRpcParams.create(JsonParser.create(json).readJsonValue()));
	}
}
