package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpTestRequests.parse;
import static com.zenobase.mcp.McpTestRequests.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.mcp.ConsentEnforcer;
import com.zenobase.mcp.ConsentRequiredException;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import com.zenobase.repositories.EventRepository;
import io.helidon.extensions.mcp.server.McpException;
import io.helidon.extensions.mcp.server.McpToolResult;
import jakarta.json.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

public class SchemaToolTest {

	private final Authorization auth = new Authorization(new Identity("user-1"), new Identity("client-1"), "external");

	private final EventRepository events = mock(EventRepository.class);
	private final ConsentEnforcer enforcer = mock(ConsentEnforcer.class);

	private final SchemaTool tool = new SchemaTool(events, enforcer);

	@Test
	public void testMetadata() {
		assertThat(tool.name()).isEqualTo("schema");
		assertThat(tool.description()).contains("timestamp.hour_of_day").contains("constraints");
		JsonObject schema = parse(tool.schema());
		assertThat(schema.getJsonObject("properties").keySet()).containsExactly("bucket_id");
		assertThat(schema.getJsonArray("required").getString(0)).isEqualTo("bucket_id");
	}

	@Test
	public void testReturnsSchemaPayload() {
		Bucket bucket = new Bucket("b1");
		bucket.setLabel("Weight");
		bucket.setDescription("kg measurements");
		when(enforcer.requireRead(auth, "b1")).thenReturn(bucket);
		when(events.fields("b1")).thenReturn(List.of());

		JsonObject result = call("b1");

		assertThat(result.getString("id")).isEqualTo("b1");
		assertThat(result.getString("label")).isEqualTo("Weight");
		assertThat(result.getString("description")).isEqualTo("kg measurements");
		assertThat(result.containsKey("archived")).isFalse();
		assertThat(result.containsKey("schema")).isTrue();
	}

	@Test
	public void testMarksArchivedBucket() {
		Bucket bucket = new Bucket("b1");
		bucket.setArchived(true);
		when(enforcer.requireRead(auth, "b1")).thenReturn(bucket);
		when(events.fields("b1")).thenReturn(List.of());

		assertThat(call("b1").getBoolean("archived")).isTrue();
	}

	@Test
	public void testConsentRequiredBecomesErrorResult() {
		when(enforcer.requireRead(auth, "b1")).thenThrow(new ConsentRequiredException("No access to b1", "https://x"));

		McpToolResult result = tool.tool(tool(auth, "{\"bucket_id\":\"b1\"}"));

		assertThat(result.error()).isTrue();
		assertThat(result.textContents().getFirst().text()).contains("b1");
	}

	@Test
	public void testRejectsMissingBucketId() {
		assertThatThrownBy(() -> tool.tool(tool(auth, "{}")))
			.isInstanceOf(McpException.class)
			.hasMessageContaining("bucket_id");
	}

	private JsonObject call(String bucketId) {
		McpToolResult result = tool.tool(tool(auth, "{\"bucket_id\":\"" + bucketId + "\"}"));
		assertThat(result.error()).isFalse();
		return parse(result.textContents().getFirst().text());
	}
}
