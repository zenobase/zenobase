package com.zenobase.mcp;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.oauth.Authorization;
import io.helidon.common.context.Context;
import io.helidon.extensions.mcp.server.McpParametersTestAccess;
import io.helidon.extensions.mcp.server.McpRequest;
import io.helidon.extensions.mcp.server.McpResourceRequest;
import io.helidon.extensions.mcp.server.McpToolRequest;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;

/** Builds MCP requests carrying an {@link Authorization}, as {@link McpAuthFilter} would leave them. */
public final class McpTestRequests {

	private McpTestRequests() {}

	public static McpToolRequest tool(Authorization auth, String argumentsJson) {
		return McpParametersTestAccess.toolRequest(request(auth, "{\"arguments\":" + argumentsJson + "}"));
	}

	public static McpResourceRequest resource(Authorization auth, String parametersJson) {
		return McpParametersTestAccess.resourceRequest(request(auth, parametersJson));
	}

	public static JsonObject parse(String json) {
		return Json.createReader(new StringReader(json)).readObject();
	}

	private static McpRequest request(Authorization auth, String paramsJson) {
		Context context = Context.create();
		context.register(auth);
		McpRequest request = mock(McpRequest.class);
		when(request.requestContext()).thenReturn(context);
		when(request.parameters()).thenReturn(McpParametersTestAccess.parse(paramsJson));
		return request;
	}
}
