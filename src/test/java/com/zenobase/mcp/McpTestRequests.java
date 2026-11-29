package com.zenobase.mcp;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.auth.auth0.Auth0TokenAuthorizer;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import io.helidon.common.context.Context;
import io.helidon.extensions.mcp.server.McpParametersTestAccess;
import io.helidon.extensions.mcp.server.McpRequest;
import io.helidon.extensions.mcp.server.McpResourceRequest;
import io.helidon.extensions.mcp.server.McpToolRequest;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;

/** Builds MCP requests carrying an {@link Authorization}, as {@link McpAuthFilter} would leave them. */
public final class McpTestRequests {

	/** An external-scope token for user-1 via client-1, as McpAuthFilter lets through. */
	public static final Authorization AUTH = new Authorization(
		new Identity("user-1"),
		new Identity("client-1"),
		Auth0TokenAuthorizer.EXTERNAL_SCOPE
	);

	private McpTestRequests() {}

	public static String text(McpToolResult result) {
		return result.textContents().getFirst().text();
	}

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
