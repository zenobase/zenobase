package com.zenobase.mcp;

import io.helidon.extensions.mcp.server.McpException;
import io.helidon.jsonrpc.core.JsonRpcError;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps internal exception messages away from MCP clients. Helidon MCP returns {@code getMessage()} of any uncaught
 * exception in the JSON-RPC error, so unexpected failures are logged here and replaced with a generic error.
 */
public final class McpErrors {

	private static final Logger logger = LoggerFactory.getLogger(McpErrors.class);

	private McpErrors() {}

	public static <T> T guard(Supplier<T> body) {
		try {
			return body.get();
		} catch (McpException e) {
			throw e;
		} catch (RuntimeException e) {
			logger.error("Unhandled exception in MCP handler", e);
			throw new McpException(JsonRpcError.INTERNAL_ERROR, "Internal error");
		}
	}
}
