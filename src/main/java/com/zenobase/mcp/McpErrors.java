package com.zenobase.mcp;

import io.helidon.common.media.type.MediaType;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpResource;
import io.helidon.extensions.mcp.server.McpResourceRequest;
import io.helidon.extensions.mcp.server.McpResourceResult;
import io.helidon.extensions.mcp.server.McpTool;
import io.helidon.extensions.mcp.server.McpToolAnnotations;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import io.helidon.jsonrpc.core.JsonRpcError;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Error mapping for MCP handlers, applied once per tool/resource at registration. Consent failures become an
 * {@code isError} tool result (or error {@code -32002} for resources); other unexpected exceptions are logged and
 * replaced with a generic error, since Helidon MCP would otherwise send their message to the client.
 */
public final class McpErrors {

	/** Application-defined "access not granted"; INVALID_PARAMS would send clients reformatting the URI. */
	static final int ACCESS_NOT_GRANTED = -32002;

	private static final Logger logger = LoggerFactory.getLogger(McpErrors.class);

	private McpErrors() {}

	public static McpTool guarded(McpTool tool) {
		return new McpTool() {
			@Override
			public String name() {
				return tool.name();
			}

			@Override
			public String description() {
				return tool.description();
			}

			@Override
			public String schema() {
				return tool.schema();
			}

			@Override
			public Optional<String> title() {
				return tool.title();
			}

			@Override
			public Optional<McpToolAnnotations> annotations() {
				return tool.annotations();
			}

			@Override
			public Optional<String> outputSchema() {
				return tool.outputSchema();
			}

			@Override
			public McpToolResult tool(McpToolRequest request) {
				try {
					return tool.tool(request);
				} catch (ConsentRequiredException e) {
					return McpToolResult.builder().error(true).addTextContent(e.getMessage()).build();
				} catch (RuntimeException e) {
					throw internal(e);
				}
			}
		};
	}

	public static McpResource guarded(McpResource resource) {
		return new McpResource() {
			@Override
			public String uri() {
				return resource.uri();
			}

			@Override
			public String name() {
				return resource.name();
			}

			@Override
			public String description() {
				return resource.description();
			}

			@Override
			public MediaType mediaType() {
				return resource.mediaType();
			}

			@Override
			public Optional<String> title() {
				return resource.title();
			}

			@Override
			public McpResourceResult resource(McpResourceRequest request) {
				try {
					return resource.resource(request);
				} catch (ConsentRequiredException e) {
					throw new McpException(ACCESS_NOT_GRANTED, e.getMessage());
				} catch (RuntimeException e) {
					throw internal(e);
				}
			}
		};
	}

	private static McpException internal(RuntimeException e) {
		if (e instanceof McpException mcp) {
			return mcp;
		}
		logger.error("Unhandled exception in MCP handler", e);
		return new McpException(JsonRpcError.INTERNAL_ERROR, "Internal error");
	}
}
