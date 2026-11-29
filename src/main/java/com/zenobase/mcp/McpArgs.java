package com.zenobase.mcp;

import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpParameters;
import io.helidon.jsonrpc.core.JsonRpcError;

/** Typed access to MCP request parameters; malformed or missing values become {@code INVALID_PARAMS}. */
public final class McpArgs {

	private McpArgs() {}

	public static String requireString(McpParameters params, String key) {
		String value = optString(params, key, "");
		if (value.isBlank()) {
			throw new McpException(JsonRpcError.INVALID_PARAMS, "Missing required parameter: " + key);
		}
		return value;
	}

	public static String optString(McpParameters params, String key, String defaultValue) {
		try {
			return params.get(key).asString().orElse(defaultValue);
		} catch (IllegalStateException e) {
			throw new McpException(JsonRpcError.INVALID_PARAMS, key + " must be a string");
		}
	}

	public static int optInt(McpParameters params, String key, int defaultValue) {
		McpParameters value = params.get(key);
		try {
			if (value.isNumber() && value.asDouble().orElseThrow() % 1 != 0) {
				throw new IllegalStateException();
			}
			return value.asInteger().orElse(defaultValue);
		} catch (IllegalStateException e) {
			throw new McpException(JsonRpcError.INVALID_PARAMS, key + " must be an integer");
		}
	}
}
