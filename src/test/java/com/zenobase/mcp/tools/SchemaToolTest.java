package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpTestRequests.AUTH;
import static com.zenobase.mcp.McpTestRequests.parse;
import static com.zenobase.mcp.McpTestRequests.text;
import static com.zenobase.mcp.McpTestRequests.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.ConsentRequiredException;
import com.zenobase.mcp.McpErrors;
import com.zenobase.models.Bucket;
import com.zenobase.repositories.EventRepository;
import io.helidon.extensions.mcp.server.McpTool;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.json.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

public class SchemaToolTest {

	private final EventRepository events = mock(EventRepository.class);
	private final ConsentEnforcer enforcer = mock(ConsentEnforcer.class);

	private final McpTool tool = McpErrors.guarded(new SchemaTool(events, enforcer));

	@Test
	public void testInputSchema() {
		JsonObject schema = parse(tool.schema());
		assertThat(schema.getJsonObject("properties").keySet()).containsExactly("bucket_id");
		assertThat(schema.getJsonArray("required").getString(0)).isEqualTo("bucket_id");
	}

	@Test
	public void testReturnsSchemaPayload() {
		Bucket bucket = new Bucket("b1");
		bucket.setLabel("Weight");
		bucket.setDescription("kg measurements");
		Bucket archived = new Bucket("b2");
		archived.setArchived(true);
		when(enforcer.requireRead(AUTH, "b1")).thenReturn(bucket);
		when(enforcer.requireRead(AUTH, "b2")).thenReturn(archived);
		when(events.fields("b1")).thenReturn(List.of());
		when(events.fields("b2")).thenReturn(List.of());

		JsonObject result = call("b1");
		assertThat(result.getString("id")).isEqualTo("b1");
		assertThat(result.getString("label")).isEqualTo("Weight");
		assertThat(result.getString("description")).isEqualTo("kg measurements");
		assertThat(result.containsKey("archived")).isFalse();
		assertThat(result.containsKey("schema")).isTrue();
		assertThat(call("b2").getBoolean("archived")).isTrue();
	}

	@Test
	public void testConsentRequiredBecomesErrorResult() {
		when(enforcer.requireRead(AUTH, "b1")).thenThrow(new ConsentRequiredException("No access to b1"));

		McpToolResult result = tool.tool(tool(AUTH, "{\"bucket_id\":\"b1\"}"));

		assertThat(result.error()).isTrue();
		assertThat(text(result)).contains("b1");
	}

	private JsonObject call(String bucketId) {
		McpToolResult result = tool.tool(tool(AUTH, "{\"bucket_id\":\"" + bucketId + "\"}"));
		assertThat(result.error()).isFalse();
		return parse(text(result));
	}
}
