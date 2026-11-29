package com.zenobase.mcp.tools;

import static com.zenobase.mcp.McpTestRequests.parse;
import static com.zenobase.mcp.McpTestRequests.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.zenobase.mcp.GrantedBuckets;
import com.zenobase.models.Bucket;
import com.zenobase.models.Identity;
import com.zenobase.oauth.Authorization;
import jakarta.json.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

public class BucketsToolTest {

	private final Authorization auth = new Authorization(new Identity("user-1"), new Identity("client-1"), "external");
	private final GrantedBuckets granted = mock(GrantedBuckets.class);
	private final BucketsTool tool = new BucketsTool(granted);

	@Test
	public void testMetadata() {
		assertThat(tool.name()).isEqualTo("buckets");
		assertThat(parse(tool.schema()).getString("type")).isEqualTo("object");
	}

	@Test
	public void testFormatsGrantedBuckets() {
		Bucket bucket = new Bucket("b1");
		bucket.setLabel("Weight");
		when(granted.list(auth)).thenReturn(new GrantedBuckets.Result(List.of(bucket), null));

		JsonObject result = call();

		assertThat(result.getJsonArray("buckets")).hasSize(1);
		assertThat(result.getJsonArray("buckets").getJsonObject(0).getString("id")).isEqualTo("b1");
		assertThat(result.getJsonArray("buckets").getJsonObject(0).getString("label")).isEqualTo("Weight");
		assertThat(result.containsKey("_meta")).isFalse();
	}

	@Test
	public void testEmitsConsentHint() {
		when(granted.list(auth)).thenReturn(new GrantedBuckets.Result(List.of(), "https://zenobase.test/#/settings"));

		JsonObject result = call();

		assertThat(result.getJsonArray("buckets")).isEmpty();
		assertThat(result.getJsonObject("_meta").getString("consent_url")).isEqualTo(
			"https://zenobase.test/#/settings"
		);
	}

	private JsonObject call() {
		return parse(tool.tool(tool(auth, "{}")).textContents().getFirst().text());
	}
}
